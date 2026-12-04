package com.example.interpreter.translation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.example.interpreter.audio.AudioDeviceDescriptor
import com.example.interpreter.audio.AudioLogger
import com.example.interpreter.audio.DeviceSelector
import com.example.interpreter.audio.OutputSelection
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Synthesizes a fixed English preview sentence using Azure TTS via the backend-issued token
 * and plays it exclusively over Bluetooth A2DP / LE Audio (never speaker fallback).
 */
object VoicePreviewPlayer {
    private const val SAMPLE_RATE = 16_000
    const val NO_BLUETOOTH_MESSAGE = "Connect Bluetooth earphones to preview"

    fun selectPreviewOutput(outputs: List<AudioDeviceDescriptor>): OutputSelection? {
        return DeviceSelector.selectBluetoothOutput(outputs)
    }

    fun preview(
        context: Context,
        baseUrl: String,
        voice: VoiceGender,
        speed: Float,
        onError: (String) -> Unit,
    ) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btSel = selectPreviewOutput(
            outputs.map { AudioDeviceDescriptor(it.type, it.id, it.productName?.toString().orEmpty()) }
        )
        if (btSel == null) {
            AudioLogger.w("Voice preview blocked: $NO_BLUETOOTH_MESSAGE")
            Handler(Looper.getMainLooper()).post { onError(NO_BLUETOOTH_MESSAGE) }
            return
        }

        thread(isDaemon = true, name = "VoicePreviewThread") {
            val tokenRes = TokenClient.fetchToken(baseUrl)
            if (tokenRes.isFailure) {
                val msg = "Voice preview token failed: ${tokenRes.exceptionOrNull()?.message}"
                AudioLogger.w(msg)
                Handler(Looper.getMainLooper()).post { onError(msg) }
                return@thread
            }
            val token = tokenRes.getOrThrow()
            val ttsUrl = URL("https://${token.region}.tts.speech.microsoft.com/cognitiveservices/v1")
            val ratePct = ((speed - 1.0f) * 100f).roundToInt()
            val rateStr = if (ratePct >= 0) "+${ratePct}%" else "${ratePct}%"
            val ssml = """
                <speak version='1.0' xml:lang='en-US'>
                  <voice name='${voice.azureVoiceName}'>
                    <prosody rate='$rateStr'>Hello, this is a preview of the selected English voice.</prosody>
                  </voice>
                </speak>
            """.trimIndent()

            val pcm = try {
                val conn = (ttsUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 6_000
                    readTimeout = 6_000
                    setRequestProperty("Authorization", "Bearer ${token.token}")
                    setRequestProperty("Content-Type", "application/ssml+xml")
                    setRequestProperty("X-Microsoft-OutputFormat", "raw-16khz-16bit-mono-pcm")
                    setRequestProperty("User-Agent", "InterpreterAndroid")
                }
                try {
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(ssml) }
                    if (conn.responseCode !in 200..299) {
                        val err = "Azure TTS preview HTTP ${conn.responseCode}"
                        AudioLogger.w(err)
                        Handler(Looper.getMainLooper()).post { onError(err) }
                        return@thread
                    }
                    conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                val err = "Azure TTS preview failed: ${e.message}"
                AudioLogger.w(err)
                Handler(Looper.getMainLooper()).post { onError(err) }
                return@thread
            }

            if (pcm.isEmpty()) return@thread
            playPcmBluetoothOnly(context, pcm, onError)
        }
    }

    private fun playPcmBluetoothOnly(
        context: Context,
        pcm: ByteArray,
        onError: (String) -> Unit,
    ) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btSel = selectPreviewOutput(
            outputs.map { AudioDeviceDescriptor(it.type, it.id, it.productName?.toString().orEmpty()) }
        )
        val btDevice = btSel?.let { sel -> outputs.firstOrNull { it.id == sel.device.id } }
        if (btDevice == null) {
            AudioLogger.w("Voice preview aborted before playback: $NO_BLUETOOTH_MESSAGE")
            Handler(Looper.getMainLooper()).post { onError(NO_BLUETOOTH_MESSAGE) }
            return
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
            .setBufferSizeInBytes(maxOf(minBuf, 3200))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        try {
            track.setPreferredDevice(btDevice)
            track.play()
            track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
        } catch (e: Exception) {
            AudioLogger.w("Voice preview playback error: ${e.message}")
        } finally {
            runCatching {
                track.stop()
                track.release()
            }
        }
    }
}
