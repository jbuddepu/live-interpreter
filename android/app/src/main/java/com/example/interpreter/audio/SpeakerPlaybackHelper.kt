package com.example.interpreter.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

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

        try {
            track.setPreferredDevice(speakerDevice)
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

            onBeforePlay(System.currentTimeMillis())
            track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            return true
        } catch (e: Exception) {
            AudioLogger.e("Speaker playback error", e)
            onRouteError("German route error")
            return false
        } finally {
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
