package com.example.interpreter.translation

data class RmsBucket100ms(
    val bucketStartMs: Long,
    val maxRms: Float,
    val effThresh: Float,
)

data class VadRmsTraceSummary(
    val frameCount: Int,
    val minRms: Float,
    val avgRms: Float,
    val maxRms: Float,
    val noiseFloorRms: Float,
    val effectiveThreshold: Float,
    val speechFrames: Int,
    val lastSpeechVadMs: Long,
    val outlierBuckets100ms: List<RmsBucket100ms> = emptyList(),
)

/**
 * Adaptive energy VAD with noise-floor estimation, margin, and ~100 ms hangover.
 * Tracks per-segment RMS statistics and 100 ms RMS buckets for vadGap > 2000 ms diagnostics.
 */
class EnergyVad(
    private val minThreshold: Float = 0.025f,
    private val noiseMarginMultiplier: Float = 2.2f,
    private val hangoverMs: Long = 100L,
) {
    private val lock = Any()
    private var noiseFloorRms: Float = 0.012f
    private var lastAboveThresholdMs: Long = 0L
    private var lastSpeechVadMs: Long = 0L
    private var consecutiveAbove: Int = 0

    // Per-segment RMS trace accumulators
    private var frameCount: Int = 0
    private var speechFrames: Int = 0
    private var minRms: Float = Float.MAX_VALUE
    private var maxRms: Float = 0f
    private var sumRms: Double = 0.0

    // Rolling 100 ms RMS buckets (last 15 seconds = 150 buckets)
    private val buckets = ArrayDeque<RmsBucket100ms>(150)

    fun onFrame(
        rms: Float,
        configuredMinThreshold: Float = minThreshold,
        timestampMs: Long = System.currentTimeMillis(),
    ): Boolean {
        synchronized(lock) {
            frameCount++
            if (rms < minRms) minRms = rms
            if (rms > maxRms) maxRms = rms
            sumRms += rms

            val threshold = maxOf(configuredMinThreshold, noiseFloorRms * noiseMarginMultiplier)
                .coerceIn(0.005f, 0.35f)

            recordBucketLocked(timestampMs, rms, threshold)

            val isAbove = rms >= threshold
            if (isAbove) {
                consecutiveAbove++
                lastAboveThresholdMs = timestampMs
                if (consecutiveAbove >= 2) {
                    lastSpeechVadMs = timestampMs
                    speechFrames++
                }
                return true
            } else {
                consecutiveAbove = 0
                noiseFloorRms = (0.97f * noiseFloorRms + 0.03f * rms).coerceIn(0.003f, 0.10f)
                return (timestampMs - lastAboveThresholdMs) <= hangoverMs
            }
        }
    }

    private fun recordBucketLocked(timestampMs: Long, rms: Float, effThresh: Float) {
        val bucketStart = (timestampMs / 100L) * 100L
        val last = buckets.lastOrNull()
        if (last != null && last.bucketStartMs == bucketStart) {
            if (rms > last.maxRms) {
                buckets[buckets.lastIndex] = last.copy(maxRms = rms, effThresh = effThresh)
            }
        } else {
            if (buckets.size >= 150) {
                buckets.removeFirst()
            }
            buckets.addLast(RmsBucket100ms(bucketStart, rms, effThresh))
        }
    }

    fun snapshotAndResetSegmentTrace(
        configuredMinThreshold: Float = minThreshold,
        fallbackMs: Long = System.currentTimeMillis(),
    ): VadRmsTraceSummary {
        synchronized(lock) {
            val eff = maxOf(configuredMinThreshold, noiseFloorRms * noiseMarginMultiplier)
                .coerceIn(0.005f, 0.35f)
            val vadMs = lastSpeechVadMs.takeIf { it in 1L..fallbackMs } ?: fallbackMs
            val vadGapMs = (fallbackMs - vadMs).coerceAtLeast(0L)
            val outlierBuckets = if (vadGapMs > 2_000L) {
                val windowStart = (vadMs / 100L) * 100L
                buckets.filter { it.bucketStartMs in windowStart..fallbackMs }
            } else {
                emptyList()
            }

            val summary = VadRmsTraceSummary(
                frameCount = frameCount,
                minRms = if (frameCount > 0) minRms else 0f,
                avgRms = if (frameCount > 0) (sumRms / frameCount).toFloat() else 0f,
                maxRms = maxRms,
                noiseFloorRms = noiseFloorRms,
                effectiveThreshold = eff,
                speechFrames = speechFrames,
                lastSpeechVadMs = vadMs,
                outlierBuckets100ms = outlierBuckets,
            )
            frameCount = 0
            speechFrames = 0
            minRms = Float.MAX_VALUE
            maxRms = 0f
            sumRms = 0.0
            return summary
        }
    }

    fun resetAll() {
        synchronized(lock) {
            noiseFloorRms = 0.012f
            lastAboveThresholdMs = 0L
            lastSpeechVadMs = 0L
            consecutiveAbove = 0
            frameCount = 0
            speechFrames = 0
            minRms = Float.MAX_VALUE
            maxRms = 0f
            sumRms = 0.0
            buckets.clear()
        }
    }
}
