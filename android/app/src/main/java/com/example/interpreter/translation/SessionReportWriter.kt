package com.example.interpreter.translation

import android.content.Context
import com.example.interpreter.audio.AudioLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SessionReport(
    val sessionId: String,
    val durationSec: Long,
    val segments: Int,
    val recMedianMs: Long?,
    val recP95Ms: Long?,
    val e2eMedianMs: Long?,
    val e2eP95Ms: Long?,
    val reconnectCount: Int,
    val proactiveRestarts: Int,
    val voiceSwapRebuilds: Int,
    val droppedAudioMs: Long,
    val maxBacklogMs: Long,
)

class SessionReportWriter(context: Context) {
    private val csvFile = File(context.filesDir, CSV_FILENAME)
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)

    init {
        ensureHeader()
    }

    fun append(report: SessionReport) {
        try {
            val ts = isoFormat.format(Date())
            val row = "$ts,${report.sessionId},${report.durationSec},${report.segments}," +
                "${report.recMedianMs ?: -1},${report.recP95Ms ?: -1}," +
                "${report.e2eMedianMs ?: -1},${report.e2eP95Ms ?: -1}," +
                "${report.reconnectCount},${report.proactiveRestarts},${report.voiceSwapRebuilds}," +
                "${report.droppedAudioMs},${report.maxBacklogMs}\n"
            csvFile.appendText(row)
            AudioLogger.i("Session report appended to ${csvFile.name} (session=${report.sessionId}, segments=${report.segments})")
        } catch (e: Exception) {
            AudioLogger.w("Failed to append session report: ${e.message}")
        }
    }

    fun csvAbsolutePath(): String = csvFile.absolutePath

    private fun ensureHeader() {
        try {
            if (!csvFile.exists()) {
                csvFile.writeText("$CSV_HEADER\n")
            } else {
                val first = csvFile.bufferedReader().use { it.readLine() }
                if (first != CSV_HEADER) {
                    csvFile.writeText("$CSV_HEADER\n")
                }
            }
        } catch (e: Exception) {
            AudioLogger.w("Failed to initialize session_reports.csv: ${e.message}")
        }
    }

    companion object {
        const val CSV_FILENAME = "session_reports.csv"
        private const val CSV_HEADER =
            "timestamp,session_id,duration_sec,segments,rec_median_ms,rec_p95_ms,e2e_median_ms,e2e_p95_ms,reconnect_count,proactive_restarts,voice_swap_rebuilds,dropped_audio_ms,max_backlog_ms"
    }
}
