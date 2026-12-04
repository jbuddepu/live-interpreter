package com.example.interpreter.translation

import kotlin.math.ceil

data class LatencySample(
    val segmentId: Long,
    val speechEndMs: Long,
    val firstSynthMs: Long,
    val firstAudioMs: Long,
    val lastSpeechVadMs: Long = speechEndMs,
    val segmentationSilenceMs: Int = 350,
    val sampleIndexN: Int = 1,
    val sessionId: String = "",
    val germanText: String = "",
    val englishText: String = "",
    val vadThreshold: Float = 0.025f,
    val direction: String = "de_to_en",
) {
    val synthDelayMs: Long get() = (firstSynthMs - speechEndMs).coerceAtLeast(0L)
    val totalDelayMs: Long get() = (firstAudioMs - speechEndMs).coerceAtLeast(0L)
    val trueEndToEndMs: Long get() = (firstAudioMs - lastSpeechVadMs).coerceAtLeast(0L)
}

data class LatencySummary(
    val lastTen: List<LatencySample>,
    val medianTotalMs: Long?,
    val p95TotalMs: Long?,
    val medianTrueEndToEndMs: Long? = null,
    val p95TrueEndToEndMs: Long? = null,
    val count: Int = 0,
)

object LatencyStats {
    fun summarize(samples: List<LatencySample>): LatencySummary {
        if (samples.isEmpty()) {
            return LatencySummary(
                lastTen = emptyList(),
                medianTotalMs = null,
                p95TotalMs = null,
                medianTrueEndToEndMs = null,
                p95TrueEndToEndMs = null,
                count = 0,
            )
        }
        val sortedRec = samples.map { it.totalDelayMs }.sorted()
        val sortedE2e = samples.map { it.trueEndToEndMs }.sorted()
        return LatencySummary(
            lastTen = samples.takeLast(10),
            medianTotalMs = median(sortedRec),
            p95TotalMs = percentile(sortedRec, 95.0),
            medianTrueEndToEndMs = median(sortedE2e),
            p95TrueEndToEndMs = percentile(sortedE2e, 95.0),
            count = samples.size,
        )
    }

    /** Standard median: averages the two middle values when size is even. */
    fun median(sortedAsc: List<Long>): Long {
        require(sortedAsc.isNotEmpty())
        val size = sortedAsc.size
        val mid = size / 2
        return if (size % 2 == 1) {
            sortedAsc[mid]
        } else {
            (sortedAsc[mid - 1] + sortedAsc[mid]) / 2L
        }
    }

    fun percentile(sortedAsc: List<Long>, p: Double): Long {
        require(sortedAsc.isNotEmpty())
        if (sortedAsc.size == 1) return sortedAsc[0]
        val rank = ceil((p / 100.0) * sortedAsc.size).toInt().coerceIn(1, sortedAsc.size)
        return sortedAsc[rank - 1]
    }
}
