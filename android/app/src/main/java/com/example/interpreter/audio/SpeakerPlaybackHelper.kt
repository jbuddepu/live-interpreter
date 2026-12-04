package com.example.interpreter.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.LoudnessEnhancer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Shared speaker-only playback helper reused by Phase 5a (Speak) and Phase 5b (Hands-free EN->DE).
 * Verifies getRoutedDevice() == TYPE_BUILTIN_SPEAKER (retrying up to 1 s) before playing.
 */
object SpeakerPlaybackHelper {
    private const val SAMPLE_RATE = 16_000
    private const val CHUNK_BYTES = 640
    private const val ROUTED_RETRY_TIMEOUT_NS = 1_000_000_000L
    private const val ROUTED_POLL_INTERVAL_MS = 50L

    fun verifySpeakerRoute(routedDevice: AudioDeviceDescriptor?): Boolean {
        return DeviceSelector.isSpeakerOutput(routedDevice)
    }

    /**
     * RMS-normalizes and soft-limits 16-bit little-endian mono PCM for loud, clear phone speaker
     * playback across a table without clipping or affecting Bluetooth earphone volume.
     */
    fun boostPcm16ForSpeaker(
        pcm: ByteArray,
        targetRmsRatio: Double = 0.28,
        maxGain: Double = 5.0,
    ): ByteArray {
        if (pcm.size < 2) return pcm
        val sampleCount = pcm.size / 2
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toDouble()
            sumSq += sample * sample
        }
        val rms = sqrt(sumSq / sampleCount)
        if (rms < 1.0) return pcm

        val desiredRms = Short.MAX_VALUE * targetRmsRatio
        val gain = minOf(maxGain, desiredRms / rms).coerceAtLeast(1.0)
        if (gain <= 1.02) return pcm

        val knee = Short.MAX_VALUE * 0.85
        val headroom = Short.MAX_VALUE - knee
        val out = pcm.copyOf()
        for (i in 0 until sampleCount) {
            val lo = out[i * 2].toInt() and 0xFF
            val hi = out[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toDouble()
            val amplified = sample * gain
            val limited = if (abs(amplified) <= knee) {
                amplified
            } else {
                val sign = if (amplified >= 0) 1.0 else -1.0
                sign * (knee + headroom * tanh((abs(amplified) - knee) / headroom))
            }
            val scaled = limited.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (scaled and 0xFF).toByte()
            out[i * 2 + 1] = ((scaled ushr 8) and 0xFF).toByte()
        }
        return out
    }

    fun playGermanOnSpeaker(
        audioManager: AudioManager,
        pcm: ByteArray,
        onBeforePlay: (firstAudioMs: Long) -> Unit,
        onRouteError: (String) -> Unit,
    ): Boolean {
        if (pcm.isEmpty()) return false

        val rawOutputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val speakerDesc = DeviceSelector.selectSpeaker(
            rawOutputs.map { AudioDeviceDescriptor(it.type, it.id, it.productName?.toString().orEmpty()) }
        )
        val speakerDevice = speakerDesc?.let { sd -> rawOutputs.firstOrNull { it.id == sd.id } }
        if (speakerDevice == null) {
            val msg = "German route error: built-in speaker not found"
            AudioLogger.e(msg)
            onRouteError(msg)
            return false
        }

        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, CHUNK_BYTES * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        var enhancer: LoudnessEnhancer? = null
        var previousMusicVolume: Int? = null
        try {
            track.setPreferredDevice(speakerDevice)
            track.setVolume(AudioTrack.getMaxVolume())
            enhancer = runCatching {
                LoudnessEnhancer(track.audioSessionId).apply {
                    setTargetGain(1500) // +15 dB speaker boost for German TTS
                    enabled = true
                }
            }.getOrNull()
            track.play()

            val routed = waitForRoutedDevice(track)
            val routedDesc = routed?.let {
                AudioDeviceDescriptor(it.type, it.id, it.productName?.toString().orEmpty())
            }
            if (!verifySpeakerRoute(routedDesc)) {
                val devLabel = DeviceSelector.formatDevice(routedDesc)
                AudioLogger.e("German route error: routed to $devLabel instead of TYPE_BUILTIN_SPEAKER")
                onRouteError("German route error")
                return false
            }

            // Route is verified as TYPE_BUILTIN_SPEAKER using USAGE_ALARM (independent of A2DP
            // STREAM_MUSIC volume, which stays locked to Bluetooth when earbuds are connected).
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val curVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            if (curVol < maxVol) {
                previousMusicVolume = curVol
                runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0) }
            }

            val boostedPcm = boostPcm16ForSpeaker(pcm)
            val playStartMs = System.currentTimeMillis()
            onBeforePlay(playStartMs)
            track.write(boostedPcm, 0, boostedPcm.size, AudioTrack.WRITE_BLOCKING)
            runCatching { track.stop() }
            // Keep 100% volume and LoudnessEnhancer active until the kernel audio buffer finishes draining.
            val totalDurationMs = (boostedPcm.size.toLong() * 1000L) / (SAMPLE_RATE * 2L)
            val elapsedMs = System.currentTimeMillis() - playStartMs
            val remainingMs = (totalDurationMs - elapsedMs + 120L).coerceAtLeast(0L)
            if (remainingMs > 0L) {
                runCatching { Thread.sleep(remainingMs) }
            }
            return true
        } catch (e: Exception) {
            AudioLogger.e("Speaker playback error", e)
            onRouteError("German route error")
            return false
        } finally {
            previousMusicVolume?.let { prev ->
                runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0) }
            }
            runCatching { enhancer?.release() }
            runCatching {
                track.release()
            }
        }
    }

    private fun waitForRoutedDevice(track: AudioTrack): AudioDeviceInfo? {
        val deadlineNs = System.nanoTime() + ROUTED_RETRY_TIMEOUT_NS
        var routed: AudioDeviceInfo? = track.routedDevice
        while (routed == null && System.nanoTime() < deadlineNs) {
            try {
                Thread.sleep(ROUTED_POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                break
            }
            routed = track.routedDevice
        }
        return routed
    }
}
