package com.example.interpreter.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.LoudnessEnhancer
import kotlin.math.abs
import kotlin.math.roundToInt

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
     * Peak-normalizes and boosts 16-bit little-endian mono PCM for clear phone speaker playback
     * across a table without affecting Bluetooth earphone volume.
     */
    fun boostPcm16ForSpeaker(
        pcm: ByteArray,
        targetPeakRatio: Double = 0.92,
        maxGain: Double = 3.2,
    ): ByteArray {
        if (pcm.size < 2) return pcm
        val sampleCount = pcm.size / 2
        var peak = 0
        for (i in 0 until sampleCount) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            val absVal = abs(sample)
            if (absVal > peak) peak = absVal
        }
        if (peak == 0) return pcm

        val desiredPeak = (Short.MAX_VALUE * targetPeakRatio)
        val gain = minOf(maxGain, desiredPeak / peak.toDouble())
        if (gain <= 1.02) return pcm

        val out = pcm.copyOf()
        for (i in 0 until sampleCount) {
            val lo = out[i * 2].toInt() and 0xFF
            val hi = out[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            val scaled = (sample * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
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
                    .setUsage(AudioAttributes.USAGE_MEDIA)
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
            enhancer = runCatching {
                LoudnessEnhancer(track.audioSessionId).apply {
                    setTargetGain(1000) // +10 dB speaker clarity boost for German TTS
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

            // Route is verified as TYPE_BUILTIN_SPEAKER: temporarily set speaker volume to 100%
            // for this utterance and restore previous level afterwards.
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (curVol < maxVol) {
                previousMusicVolume = curVol
                runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0) }
            }

            val boostedPcm = boostPcm16ForSpeaker(pcm)
            onBeforePlay(System.currentTimeMillis())
            track.write(boostedPcm, 0, boostedPcm.size, AudioTrack.WRITE_BLOCKING)
            return true
        } catch (e: Exception) {
            AudioLogger.e("Speaker playback error", e)
            onRouteError("German route error")
            return false
        } finally {
            previousMusicVolume?.let { prev ->
                runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, prev, 0) }
            }
            runCatching { enhancer?.release() }
            runCatching {
                track.pause()
                track.flush()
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
