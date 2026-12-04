package com.example.interpreter.translation

import android.content.Context
import com.example.interpreter.audio.AudioLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LatencyTracker(context: Context) {
    private val csvFile = File(context.filesDir, CSV_FILENAME)
    private val lock = Any()
    private val samples = mutableListOf<LatencySample>()
    private val pendingBySegment = mutableMapOf<Long, PendingSegmentTiming>()
    private val recognizingEvents = mutableListOf<Pair<Long, Int>>() // (timestampMs, textLength)
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
    private val sessionFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    private val vad = EnergyVad()

    @Volatile
    private var currentSessionId: String = sessionFormat.format(Date())

    @Volatile
    private var currentSegmentationSilenceMs: Int = 350

    @Volatile
    private var configuredVadThreshold: Float = 0.025f

    private data class PendingSegmentTiming(
        val sessionId: String,
        val speechEndMs: Long,
        val lastSpeechVadMs: Long,
        val segmentationSilenceMs: Int,
        val vadThreshold: Float,
        val germanText: String,
        val englishText: String,
        var firstSynthMs: Long? = null,
    )

    init {
        ensureHeader()
    }

    fun startNewSession(
        segmentationSilenceMs: Int,
        vadThreshold: Float,
        customSessionId: String? = null,
    ): String {
        val sid = customSessionId?.takeIf { it.isNotBlank() } ?: sessionFormat.format(Date())
        currentSessionId = sid
        currentSegmentationSilenceMs = segmentationSilenceMs
        configuredVadThreshold = vadThreshold
        synchronized(lock) { recognizingEvents.clear() }
        vad.resetAll()
        return sid
    }

    fun currentSessionId(): String = currentSessionId

    fun currentSessionSummary(): LatencySummary {
        synchronized(lock) {
            val sessionSamples = samples.filter { it.sessionId == currentSessionId }
            return LatencyStats.summarize(sessionSamples)
        }
    }

    fun recordRecognizing(textLength: Int, timestampMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            if (recognizingEvents.size >= 200) {
                recognizingEvents.removeAt(0)
            }
            recognizingEvents.add(timestampMs to textLength)
        }
    }

    fun recordSpeechActivity(
        rmsLevel: Float,
        vadThreshold: Float = configuredVadThreshold,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        configuredVadThreshold = vadThreshold
        vad.onFrame(rmsLevel, vadThreshold, timestampMs)
    }

    fun recordSpeechEnd(
        segmentId: Long,
        germanText: String = "",
        englishText: String = "",
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val trace = vad.snapshotAndResetSegmentTrace(configuredVadThreshold, timestampMs)
        val vadGapMs = (timestampMs - trace.lastSpeechVadMs).coerceAtLeast(0L)
        AudioLogger.i(
            String.format(
                Locale.US,
                "RMS trace seg=%d: frames=%d speech=%d min=%.4f avg=%.4f max=%.4f floor=%.4f effThresh=%.4f vadGap=%dms",
                segmentId,
                trace.frameCount,
                trace.speechFrames,
                trace.minRms,
                trace.avgRms,
                trace.maxRms,
                trace.noiseFloorRms,
                trace.effectiveThreshold,
                vadGapMs,
            )
        )
        if (vadGapMs > 2_000L) {
            val bucketStr = trace.outlierBuckets100ms.joinToString(" ") { b ->
                val rel = b.bucketStartMs - trace.lastSpeechVadMs
                String.format(Locale.US, "+%dms:%.4f", rel, b.maxRms)
            }
            val recWindow: List<Pair<Long, Int>>
            synchronized(lock) {
                recWindow = recognizingEvents.filter { it.first in trace.lastSpeechVadMs..timestampMs }
            }
            val recStr = recWindow.joinToString(" ") { (ts, len) ->
                "+${ts - trace.lastSpeechVadMs}ms(len=$len)"
            }
            AudioLogger.i(
                "Outlier vadGap=${vadGapMs}ms seg=$segmentId effThresh=${String.format(Locale.US, "%.4f", trace.effectiveThreshold)} | " +
                    "100ms_rms=[$bucketStr] | recognizing=[$recStr]"
            )
        }
        synchronized(lock) {
            recognizingEvents.clear()
            pendingBySegment[segmentId] = PendingSegmentTiming(
                sessionId = currentSessionId,
                speechEndMs = timestampMs,
                lastSpeechVadMs = trace.lastSpeechVadMs,
                segmentationSilenceMs = currentSegmentationSilenceMs,
                vadThreshold = trace.effectiveThreshold,
                germanText = germanText,
                englishText = englishText,
            )
        }
    }

    fun recordFirstSynth(segmentId: Long, timestampMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val pending = pendingBySegment[segmentId] ?: return
            if (pending.firstSynthMs == null) {
                pending.firstSynthMs = timestampMs
            }
        }
    }

    fun recordFirstAudioWrite(segmentId: Long, timestampMs: Long = System.currentTimeMillis()): LatencySummary? {
        val sample: LatencySample
        val summary: LatencySummary
        synchronized(lock) {
            val pending = pendingBySegment.remove(segmentId) ?: return null
            val firstSynth = pending.firstSynthMs ?: timestampMs
            val n = samples.size + 1
            sample = LatencySample(
                segmentId = segmentId,
                speechEndMs = pending.speechEndMs,
                firstSynthMs = firstSynth,
                firstAudioMs = timestampMs,
                lastSpeechVadMs = pending.lastSpeechVadMs,
                segmentationSilenceMs = pending.segmentationSilenceMs,
                sampleIndexN = n,
                sessionId = pending.sessionId,
                germanText = pending.germanText,
                englishText = pending.englishText,
                vadThreshold = pending.vadThreshold,
            )
            samples.add(sample)
            summary = LatencyStats.summarize(samples)
        }
        appendCsvRow(sample)
        return summary
    }

    fun recordEnToDeLatency(
        buttonReleaseMs: Long,
        firstAudioMs: Long,
        englishText: String,
        germanText: String,
    ) {
        val sample = LatencySample(
            segmentId = -1L,
            speechEndMs = buttonReleaseMs,
            firstSynthMs = firstAudioMs,
            firstAudioMs = firstAudioMs,
            lastSpeechVadMs = buttonReleaseMs,
            segmentationSilenceMs = currentSegmentationSilenceMs,
            sampleIndexN = synchronized(lock) { samples.size + 1 },
            sessionId = currentSessionId,
            germanText = germanText,
            englishText = englishText,
            vadThreshold = configuredVadThreshold,
            direction = "en_to_de",
        )
        synchronized(lock) {
            samples.add(sample)
        }
        appendCsvRow(sample)
    }

    /** Clears in-memory stats only; CSV file remains append-only per session_id. */
    fun clearStats(): LatencySummary {
        synchronized(lock) {
            samples.clear()
            pendingBySegment.clear()
            return LatencyStats.summarize(emptyList())
        }
    }

    fun csvAbsolutePath(): String = csvFile.absolutePath

    private fun ensureHeader() {
        try {
            if (!csvFile.exists()) {
                csvFile.writeText("$CSV_HEADER\n")
            } else {
                val firstLine = csvFile.bufferedReader().use { it.readLine() }
                if (firstLine != CSV_HEADER) {
                    csvFile.writeText("$CSV_HEADER\n")
                }
            }
        } catch (e: Exception) {
            AudioLogger.w("Failed to initialize latency CSV: ${e.message}")
        }
    }

    private fun appendCsvRow(sample: LatencySample) {
        try {
            val ts = isoFormat.format(Date(sample.firstAudioMs))
            val threshStr = String.format(Locale.US, "%.4f", sample.vadThreshold)
            val row = "$ts,${escapeCsv(sample.sessionId)},${escapeCsv(sample.direction)},${sample.sampleIndexN},${sample.segmentId}," +
                "${sample.segmentationSilenceMs},$threshStr,${sample.lastSpeechVadMs},${sample.speechEndMs}," +
                "${sample.firstSynthMs},${sample.firstAudioMs},${sample.synthDelayMs}," +
                "${sample.totalDelayMs},${sample.trueEndToEndMs}," +
                "${escapeCsv(sample.germanText)},${escapeCsv(sample.englishText)}\n"
            csvFile.appendText(row)
        } catch (e: Exception) {
            AudioLogger.w("Failed to append latency CSV: ${e.message}")
        }
    }

    private fun escapeCsv(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ")
        return if (clean.contains(',') || clean.contains('"')) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else {
            clean
        }
    }

    companion object {
        const val CSV_FILENAME = "latency_log.csv"
        private const val CSV_HEADER =
            "timestamp,session_id,direction,n,segment_id,segmentation_silence_ms,vad_threshold,last_speech_vad_ms,speech_end_ms,first_synth_ms,first_audio_ms,synth_delay_ms,recognized_to_audio_ms,true_end_to_end_ms,german_text,english_text"
    }
}
