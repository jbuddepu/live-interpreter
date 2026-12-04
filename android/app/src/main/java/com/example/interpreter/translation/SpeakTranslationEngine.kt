package com.example.interpreter.translation

import com.example.interpreter.audio.AudioLogger
import com.microsoft.cognitiveservices.speech.CancellationReason
import com.microsoft.cognitiveservices.speech.Connection
import com.microsoft.cognitiveservices.speech.PropertyId
import com.microsoft.cognitiveservices.speech.ResultReason
import com.microsoft.cognitiveservices.speech.audio.AudioConfig
import com.microsoft.cognitiveservices.speech.audio.AudioInputStream
import com.microsoft.cognitiveservices.speech.audio.AudioStreamFormat
import com.microsoft.cognitiveservices.speech.audio.PushAudioInputStream
import com.microsoft.cognitiveservices.speech.translation.SpeechTranslationConfig
import com.microsoft.cognitiveservices.speech.translation.TranslationRecognizer
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

interface SpeakCallbacks {
    fun onSpeakSubtitle(english: String, german: String)
    fun onSpeakNoSpeech()
    fun onSpeakError(message: String)
    fun onSpeakAudioReady(germanPcm16: ByteArray, englishText: String, germanText: String)
}

/**
 * Push-to-talk EN -> DE TranslationRecognizer (Katja/Conrad), pre-warmed via Connection.openConnection(true).
 */
class SpeakTranslationEngine(
    private val usageTracker: UsageTracker,
    private val callbacks: SpeakCallbacks,
) {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SpeakTranslationThread").apply { isDaemon = true }
    }
    private val lock = Any()
    private val isCapturing = AtomicBoolean(false)

    private var settings: TranslationSettings = TranslationSettings()
    private var pushStream: PushAudioInputStream? = null
    private var recognizer: TranslationRecognizer? = null
    private var connection: Connection? = null

    private val synthBuffer = ByteArrayOutputStream()
    private var lastEnglish: String = ""
    private var lastGerman: String = ""
    private var receivedSpeech = false

    @Volatile
    private var recognizedLatch: CountDownLatch? = null

    @Volatile
    private var synthesisDoneLatch: CountDownLatch? = null

    fun preWarm(initialSettings: TranslationSettings) {
        settings = initialSettings
        executor.execute {
            prepareRecognizer(openConnectionNow = true)
        }
    }

    fun updateSettings(updated: TranslationSettings) {
        val voiceChanged = settings.germanVoice != updated.germanVoice
        settings = updated
        if (voiceChanged && !isCapturing.get()) {
            executor.execute {
                closeLocked()
                prepareRecognizer(openConnectionNow = true)
            }
        }
    }

    fun startCapture(currentSettings: TranslationSettings) {
        settings = currentSettings
        synchronized(lock) {
            synthBuffer.reset()
            lastEnglish = ""
            lastGerman = ""
            receivedSpeech = false
            recognizedLatch = CountDownLatch(1)
            synthesisDoneLatch = CountDownLatch(1)
        }
        isCapturing.set(true)
        executor.execute {
            if (recognizer == null || pushStream == null) {
                if (!prepareRecognizer(openConnectionNow = true)) {
                    isCapturing.set(false)
                    recognizedLatch?.countDown()
                    synthesisDoneLatch?.countDown()
                    return@execute
                }
            }
            try {
                recognizer?.startContinuousRecognitionAsync()?.get()
                AudioLogger.i("Speak recognizer capturing (en-US -> de, voice=${settings.germanVoice.azureVoiceName})")
            } catch (e: Exception) {
                AudioLogger.e("Speak startContinuousRecognitionAsync failed", e)
                isCapturing.set(false)
                recognizedLatch?.countDown()
                synthesisDoneLatch?.countDown()
                callbacks.onSpeakError("Speak start failed: ${e.message}")
            }
        }
    }

    fun pushAudio(pcm16Samples: ShortArray, sampleCount: Int) {
        if (!isCapturing.get() || sampleCount <= 0) return
        usageTracker.addAudioSamples(sampleCount, SAMPLE_RATE)

        val bytes = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val s = pcm16Samples[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        try {
            pushStream?.write(bytes)
        } catch (e: Exception) {
            AudioLogger.w("Speak pushStream write error: ${e.message}")
        }
    }

    fun finishCaptureAndSynthesize() {
        isCapturing.set(false)
        executor.execute {
            val recLatch = recognizedLatch
            val synthLatch = synthesisDoneLatch
            try {
                pushStream?.close()
            } catch (e: Exception) {
                AudioLogger.w("Speak pushStream close error: ${e.message}")
            }

            // Wait for final recognized event, then end-of-synthesis signal, capped at 6 s total.
            val deadlineNs = System.nanoTime() + FINALIZE_TIMEOUT_NS
            var timedOut = false
            if (recLatch != null) {
                val remMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
                if (!recLatch.await(remMs, TimeUnit.MILLISECONDS)) {
                    timedOut = true
                }
            }
            if (!timedOut && synthLatch != null) {
                val remMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
                if (!synthLatch.await(remMs, TimeUnit.MILLISECONDS)) {
                    timedOut = true
                }
            }
            if (timedOut) {
                AudioLogger.w("speak_finalize_timeout")
            }

            runCatching { recognizer?.stopContinuousRecognitionAsync()?.get() }

            val pcm: ByteArray
            val en: String
            val de: String
            val gotSpeech: Boolean
            synchronized(lock) {
                pcm = synthBuffer.toByteArray()
                en = lastEnglish
                de = lastGerman
                gotSpeech = receivedSpeech
                synthBuffer.reset()
            }

            // Rebuild fresh stream & pre-warm for next press
            closeLocked()
            prepareRecognizer(openConnectionNow = true)

            if (!gotSpeech || (en.isBlank() && de.isBlank())) {
                callbacks.onSpeakNoSpeech()
            } else {
                callbacks.onSpeakSubtitle(en, de)
                callbacks.onSpeakAudioReady(pcm, en, de)
            }
        }
    }

    fun shutdown() {
        isCapturing.set(false)
        recognizedLatch?.countDown()
        synthesisDoneLatch?.countDown()
        executor.execute { closeLocked() }
    }

    private fun prepareRecognizer(openConnectionNow: Boolean): Boolean {
        val tokenRes = TokenClient.fetchToken(settings.backendBaseUrl)
        if (tokenRes.isFailure) {
            val err = tokenRes.exceptionOrNull()?.message ?: "Token failed"
            AudioLogger.w("Speak pre-warm token failed: $err")
            if (isCapturing.get()) {
                callbacks.onSpeakError("Network/token error: $err")
            }
            return false
        }
        val token = tokenRes.getOrThrow()
        return synchronized(lock) {
            closeLocked()
            val config = SpeechTranslationConfig.fromAuthorizationToken(token.token, token.region).apply {
                speechRecognitionLanguage = "en-US"
                addTargetLanguage("de")
                voiceName = settings.germanVoice.azureVoiceName
                setProperty(PropertyId.Speech_SegmentationSilenceTimeoutMs, "400")
            }
            val format = AudioStreamFormat.getWaveFormatPCM(SAMPLE_RATE.toLong(), 16.toShort(), 1.toShort())
            val stream = AudioInputStream.createPushStream(format)
            val audioConfig = AudioConfig.fromStreamInput(stream)
            val rec = TranslationRecognizer(config, audioConfig)

            rec.recognized.addEventListener { _, e ->
                if (e.result.reason == ResultReason.TranslatedSpeech || e.result.reason == ResultReason.RecognizedSpeech) {
                    val en = e.result.text.orEmpty().trim()
                    val de = e.result.translations["de"].orEmpty().trim()
                    if (en.isNotBlank() || de.isNotBlank()) {
                        synchronized(lock) {
                            receivedSpeech = true
                            lastEnglish = if (lastEnglish.isBlank()) en else "$lastEnglish $en"
                            lastGerman = if (lastGerman.isBlank()) de else "$lastGerman $de"
                        }
                    }
                    recognizedLatch?.countDown()
                } else if (e.result.reason == ResultReason.NoMatch) {
                    recognizedLatch?.countDown()
                    synthesisDoneLatch?.countDown()
                }
            }

            rec.synthesizing.addEventListener { _, e ->
                val raw = e.result.audio
                if (raw == null || raw.isEmpty()) {
                    // Empty audio chunk signals end-of-synthesis.
                    synthesisDoneLatch?.countDown()
                    return@addEventListener
                }
                val parsed = WavHeaderParser.parseAndStrip(raw)
                if (parsed.pcmPayload.isNotEmpty()) {
                    synchronized(lock) {
                        synthBuffer.write(parsed.pcmPayload)
                    }
                }
            }

            rec.canceled.addEventListener { _, e ->
                recognizedLatch?.countDown()
                synthesisDoneLatch?.countDown()
                if (e.reason == CancellationReason.Error && isCapturing.get()) {
                    val msg = "ErrorCode=${e.errorCode} | Details=${e.errorDetails}"
                    AudioLogger.e("Speak recognizer canceled: $msg")
                    callbacks.onSpeakError(msg)
                }
            }

            rec.sessionStopped.addEventListener { _, _ ->
                recognizedLatch?.countDown()
                synthesisDoneLatch?.countDown()
            }

            pushStream = stream
            recognizer = rec
            if (openConnectionNow) {
                runCatching {
                    val conn = Connection.fromRecognizer(rec)
                    conn.openConnection(true)
                    connection = conn
                    AudioLogger.i("Speak recognizer pre-warmed (${settings.germanVoice.azureVoiceName})")
                }
            }
            true
        }
    }

    private fun closeLocked() {
        runCatching { connection?.close() }
        connection = null
        runCatching { pushStream?.close() }
        pushStream = null
        runCatching { recognizer?.stopContinuousRecognitionAsync()?.get() }
        runCatching { recognizer?.close() }
        recognizer = null
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FINALIZE_TIMEOUT_NS = 6_000_000_000L // 6 s cap
    }
}
