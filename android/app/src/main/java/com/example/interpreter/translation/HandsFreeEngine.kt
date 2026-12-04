package com.example.interpreter.translation

import com.example.interpreter.audio.AudioLogger
import com.microsoft.cognitiveservices.speech.CancellationReason
import com.microsoft.cognitiveservices.speech.PropertyId
import com.microsoft.cognitiveservices.speech.ResultReason
import com.microsoft.cognitiveservices.speech.SpeechConfig
import com.microsoft.cognitiveservices.speech.SpeechSynthesisOutputFormat
import com.microsoft.cognitiveservices.speech.SpeechSynthesizer
import com.microsoft.cognitiveservices.speech.audio.AudioConfig
import com.microsoft.cognitiveservices.speech.audio.AudioInputStream
import com.microsoft.cognitiveservices.speech.audio.AudioStreamFormat
import com.microsoft.cognitiveservices.speech.audio.PushAudioInputStream
import com.microsoft.cognitiveservices.speech.translation.SpeechTranslationConfig
import com.microsoft.cognitiveservices.speech.translation.TranslationRecognizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

interface HandsFreeCallbacks {
    fun onTokenStatus(ok: Boolean, message: String)
    fun onRecognizerStatus(status: RecognizerStatus, errorDetail: String? = null)
    fun onHandsFreeDecision(
        decision: ArbiterDecision,
        synthLatencyMs: Long?,
        direction: TranslationDirection?,
    )
    fun onHandsFreeGermanAudio(pcm16: ByteArray, winner: UtteranceCandidate, synthLatencyMs: Long)
    fun onUsageUpdated(usedSeconds: Long, remainingSeconds: Long, warningReached: Boolean, limitReached: Boolean)
    fun onNetworkDisconnected()
}

/**
 * Phase 5b Hands-Free Two-Way Engine:
 * Runs text-only Recognizer A (de-DE -> en) and Recognizer B (en-US -> de) on the same PCM stream,
 * arbitrates per utterance, and synthesizes only the winner via SpeechSynthesizer.
 */
class HandsFreeEngine(
    private val jitterQueue: AudioJitterQueue,
    private val latencyTracker: LatencyTracker,
    private val usageTracker: UsageTracker,
    private val callbacks: HandsFreeCallbacks,
) {
    private val isRunning = AtomicBoolean(false)
    private val engineLock = Any()
    private val pairLock = Any()
    private val nextSegmentId = AtomicLong(1L)

    @Volatile
    private var settings: TranslationSettings = TranslationSettings()

    @Volatile
    private var currentToken: SpeechTokenResponse? = null

    private var streamDe: PushAudioInputStream? = null
    private var recDe: TranslationRecognizer? = null
    private var streamEn: PushAudioInputStream? = null
    private var recEn: TranslationRecognizer? = null
    private var synthesizer: SpeechSynthesizer? = null

    private var scheduler: ScheduledExecutorService? = null
    private var pendingDe: UtteranceCandidate? = null
    private var pendingEn: UtteranceCandidate? = null
    private var pairTimer: ScheduledFuture<*>? = null

    fun start(initialSettings: TranslationSettings, customSessionId: String? = null): Boolean {
        if (isRunning.get()) return true
        settings = initialSettings
        latencyTracker.startNewSession(
            segmentationSilenceMs = settings.segmentationSilenceMs,
            vadThreshold = settings.vadRmsThreshold,
            customSessionId = customSessionId,
        )

        if (usageTracker.isLimitReached(handsFreeMode = true)) {
            callbacks.onUsageUpdated(
                usedSeconds = usageTracker.getUsedSeconds(),
                remainingSeconds = 0L,
                warningReached = true,
                limitReached = true,
            )
            callbacks.onRecognizerStatus(RecognizerStatus.ERROR, "Hands-free 4h effective monthly limit reached.")
            return false
        }

        isRunning.set(true)
        val sched = Executors.newScheduledThreadPool(2) { r ->
            Thread(r, "HandsFreeEngineThread").apply { isDaemon = true }
        }
        scheduler = sched
        sched.execute { connectAndStart() }
        sched.scheduleAtFixedRate({ refreshTokenJob() }, 8L, 8L, TimeUnit.MINUTES)
        return true
    }

    fun pushMicAudio(pcm16Samples: ShortArray, sampleCount: Int) {
        if (!isRunning.get() || sampleCount <= 0) return

        // Count audio for BOTH recognizers (2x multiplier)
        val used = usageTracker.addAudioSamples(sampleCount, SAMPLE_RATE, multiplier = 2)
        val rem = usageTracker.getRemainingSeconds(handsFreeMode = true)
        val warn = usageTracker.isWarningReached(handsFreeMode = true)
        val limit = usageTracker.isLimitReached(handsFreeMode = true)
        callbacks.onUsageUpdated(used, rem, warn, limit)
        if (limit) {
            AudioLogger.e("Hands-free 4h effective limit reached; stopping.")
            callbacks.onRecognizerStatus(RecognizerStatus.ERROR, "Hands-free 4h effective monthly limit reached.")
            stop()
            return
        }

        val bytes = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val s = pcm16Samples[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        try {
            streamDe?.write(bytes)
            streamEn?.write(bytes)
        } catch (e: Exception) {
            AudioLogger.w("HandsFree pushAudio error: ${e.message}")
        }
    }

    fun stop() {
        isRunning.set(false)
        pairTimer?.cancel(false)
        pairTimer = null
        synchronized(pairLock) {
            pendingDe = null
            pendingEn = null
        }
        scheduler?.shutdownNow()
        scheduler = null
        jitterQueue.flush()
        synchronized(engineLock) {
            closeAllLocked()
        }
        callbacks.onRecognizerStatus(RecognizerStatus.IDLE, null)
    }

    private fun connectAndStart() {
        if (!isRunning.get()) return
        callbacks.onRecognizerStatus(RecognizerStatus.CONNECTING, null)

        val tokenRes = TokenClient.fetchToken(settings.backendBaseUrl)
        if (tokenRes.isFailure) {
            val err = tokenRes.exceptionOrNull()?.message ?: "Token failed"
            callbacks.onTokenStatus(false, "Token error: $err")
            callbacks.onRecognizerStatus(RecognizerStatus.RECONNECTING, err)
            scheduler?.schedule({ connectAndStart() }, 2L, TimeUnit.SECONDS)
            return
        }

        val token = tokenRes.getOrThrow()
        currentToken = token
        callbacks.onTokenStatus(true, "Token OK (${token.region})")

        try {
            val (sDe, rDe) = createRecognizer(token, TranslationDirection.DE_TO_EN)
            val (sEn, rEn) = createRecognizer(token, TranslationDirection.EN_TO_DE)
            val synthCfg = SpeechConfig.fromAuthorizationToken(token.token, token.region).apply {
                setSpeechSynthesisOutputFormat(SpeechSynthesisOutputFormat.Raw16Khz16BitMonoPcm)
            }
            val synth = SpeechSynthesizer(synthCfg, null)

            synchronized(engineLock) {
                closeAllLocked()
                streamDe = sDe
                recDe = rDe
                streamEn = sEn
                recEn = rEn
                synthesizer = synth
            }

            rDe.startContinuousRecognitionAsync().get()
            rEn.startContinuousRecognitionAsync().get()
            callbacks.onRecognizerStatus(RecognizerStatus.LISTENING, null)
            AudioLogger.i("HandsFree dual recognizers started (de-DE<->en-US)")
        } catch (e: Exception) {
            AudioLogger.e("HandsFree start failed", e)
            callbacks.onNetworkDisconnected()
            callbacks.onRecognizerStatus(RecognizerStatus.RECONNECTING, e.message)
            scheduler?.schedule({ connectAndStart() }, 2L, TimeUnit.SECONDS)
        }
    }

    private fun createRecognizer(
        token: SpeechTokenResponse,
        direction: TranslationDirection,
    ): Pair<PushAudioInputStream, TranslationRecognizer> {
        val srcLang = if (direction == TranslationDirection.DE_TO_EN) "de-DE" else "en-US"
        val tgtLang = if (direction == TranslationDirection.DE_TO_EN) "en" else "de"
        val lidList = if (direction == TranslationDirection.DE_TO_EN) "de-DE,en-US" else "en-US,de-DE"

        val config = SpeechTranslationConfig.fromAuthorizationToken(token.token, token.region).apply {
            speechRecognitionLanguage = srcLang
            addTargetLanguage(tgtLang)
            setProperty(PropertyId.Speech_SegmentationSilenceTimeoutMs, settings.segmentationSilenceMs.toString())
            setProperty(PropertyId.SpeechServiceResponse_OutputFormatOption, "detailed")
            setProperty(PropertyId.SpeechServiceConnection_AutoDetectSourceLanguages, lidList)
            setProperty(PropertyId.SpeechServiceConnection_LanguageIdMode, "AtStart")
        }

        val format = AudioStreamFormat.getWaveFormatPCM(SAMPLE_RATE.toLong(), 16.toShort(), 1.toShort())
        val stream = AudioInputStream.createPushStream(format)
        val audioConfig = AudioConfig.fromStreamInput(stream)
        val rec = TranslationRecognizer(config, audioConfig)

        rec.recognized.addEventListener { _, e ->
            if (e.result.reason == ResultReason.TranslatedSpeech || e.result.reason == ResultReason.RecognizedSpeech) {
                val srcText = e.result.text.orEmpty().trim()
                val tgtText = e.result.translations[tgtLang].orEmpty().trim()
                if (srcText.isBlank() && tgtText.isBlank()) return@addEventListener

                val json = e.result.properties.getProperty(PropertyId.SpeechServiceResponse_JsonResult)
                val confidence = HandsFreeArbiter.parseConfidenceFromJson(json)
                val detected = e.result.properties
                    .getProperty(PropertyId.SpeechServiceConnection_AutoDetectSourceLanguageResult)
                    ?.takeIf { it.isNotBlank() }

                val candidate = UtteranceCandidate(
                    direction = direction,
                    sourceText = srcText,
                    translatedText = tgtText.ifBlank { srcText },
                    confidence = confidence,
                    detectedLang = detected,
                )
                onCandidateReceived(candidate)
            }
        }

        rec.canceled.addEventListener { _, e ->
            if (e.reason == CancellationReason.Error && isRunning.get()) {
                val msg = "ErrorCode=${e.errorCode} | Details=${e.errorDetails}"
                AudioLogger.e("HandsFree ${direction.label} canceled: $msg")
                callbacks.onNetworkDisconnected()
                callbacks.onRecognizerStatus(RecognizerStatus.RECONNECTING, msg)
                scheduler?.schedule({ connectAndStart() }, 2L, TimeUnit.SECONDS)
            }
        }

        return stream to rec
    }

    private fun onCandidateReceived(candidate: UtteranceCandidate) {
        synchronized(pairLock) {
            if (candidate.direction == TranslationDirection.DE_TO_EN) {
                pendingDe = candidate
            } else {
                pendingEn = candidate
            }

            if (pendingDe != null && pendingEn != null) {
                pairTimer?.cancel(false)
                pairTimer = null
                val de = pendingDe
                val en = pendingEn
                pendingDe = null
                pendingEn = null
                scheduler?.execute { resolveAndSynthesize(de, en) }
            } else if (pairTimer == null) {
                pairTimer = scheduler?.schedule({
                    val de: UtteranceCandidate?
                    val en: UtteranceCandidate?
                    synchronized(pairLock) {
                        de = pendingDe
                        en = pendingEn
                        pendingDe = null
                        pendingEn = null
                        pairTimer = null
                    }
                    resolveAndSynthesize(de, en)
                }, PAIR_WINDOW_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun resolveAndSynthesize(de: UtteranceCandidate?, en: UtteranceCandidate?) {
        if (!isRunning.get()) return
        val decision = HandsFreeArbiter.arbitrate(de, en)

        if (decision.isUnclear || decision.winner == null) {
            AudioLogger.i(
                String.format(
                    Locale.US,
                    "Arbiter: UNCLEAR (%s, scoreDe=%.2f, scoreEn=%.2f, dropped='%s')",
                    decision.reason,
                    decision.scoreDe,
                    decision.scoreEn,
                    decision.droppedText.orEmpty(),
                )
            )
            callbacks.onHandsFreeDecision(decision, synthLatencyMs = null, direction = null)
            return
        }

        val winner = decision.winner
        val segId = nextSegmentId.getAndIncrement()
        val synthStartMs = System.currentTimeMillis()
        val voiceName = if (winner.direction == TranslationDirection.DE_TO_EN) {
            settings.voiceGender.azureVoiceName
        } else {
            settings.germanVoice.azureVoiceName
        }

        val pcm = synthesizeText(winner.translatedText, voiceName)
        val synthLatencyMs = (System.currentTimeMillis() - synthStartMs).coerceAtLeast(0L)

        AudioLogger.i(
            String.format(
                Locale.US,
                "Arbiter: %s (%s, scoreDe=%.2f, scoreEn=%.2f, synth=%dms) | src='%s' | tr='%s' | dropped='%s'",
                winner.direction.label,
                decision.reason,
                decision.scoreDe,
                decision.scoreEn,
                synthLatencyMs,
                winner.sourceText,
                winner.translatedText,
                decision.droppedText.orEmpty(),
            )
        )

        callbacks.onHandsFreeDecision(decision, synthLatencyMs = synthLatencyMs, direction = winner.direction)

        if (pcm.isEmpty()) return

        if (winner.direction == TranslationDirection.DE_TO_EN) {
            latencyTracker.recordSpeechEnd(segId, germanText = winner.sourceText, englishText = winner.translatedText, timestampMs = synthStartMs)
            latencyTracker.recordFirstSynth(segId, timestampMs = synthStartMs + synthLatencyMs)
            jitterQueue.enqueue(pcm, segId)
        } else {
            callbacks.onHandsFreeGermanAudio(pcm, winner, synthLatencyMs)
        }
    }

    private fun synthesizeText(text: String, voiceName: String): ByteArray {
        val synth = synthesizer ?: return ByteArray(0)
        return try {
            val ssml = """
                <speak version='1.0' xml:lang='en-US'>
                  <voice name='$voiceName'>$text</voice>
                </speak>
            """.trimIndent()
            val result = synth.SpeakSsmlAsync(ssml).get()
            val audio = result.audioData ?: ByteArray(0)
            WavHeaderParser.parseAndStrip(audio).pcmPayload
        } catch (e: Exception) {
            AudioLogger.w("HandsFree synthesis error: ${e.message}")
            ByteArray(0)
        }
    }

    private fun refreshTokenJob() {
        if (!isRunning.get()) return
        val res = TokenClient.fetchToken(settings.backendBaseUrl)
        if (res.isSuccess) {
            val token = res.getOrThrow()
            currentToken = token
            synchronized(engineLock) {
                runCatching { recDe?.setAuthorizationToken(token.token) }
                runCatching { recEn?.setAuthorizationToken(token.token) }
            }
            callbacks.onTokenStatus(true, "Token refreshed (${token.region})")
        }
    }

    private fun closeAllLocked() {
        runCatching { streamDe?.close() }; streamDe = null
        runCatching { recDe?.stopContinuousRecognitionAsync()?.get() }
        runCatching { recDe?.close() }; recDe = null

        runCatching { streamEn?.close() }; streamEn = null
        runCatching { recEn?.stopContinuousRecognitionAsync()?.get() }
        runCatching { recEn?.close() }; recEn = null

        runCatching { synthesizer?.close() }; synthesizer = null
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val PAIR_WINDOW_MS = 450L
    }
}
