package com.example.interpreter.translation

import com.example.interpreter.audio.AudioLogger
import com.microsoft.cognitiveservices.speech.CancellationReason
import com.microsoft.cognitiveservices.speech.PropertyId
import com.microsoft.cognitiveservices.speech.ResultReason
import com.microsoft.cognitiveservices.speech.audio.AudioConfig
import com.microsoft.cognitiveservices.speech.audio.AudioInputStream
import com.microsoft.cognitiveservices.speech.audio.AudioStreamFormat
import com.microsoft.cognitiveservices.speech.audio.PushAudioInputStream
import com.microsoft.cognitiveservices.speech.translation.SpeechTranslationConfig
import com.microsoft.cognitiveservices.speech.translation.TranslationRecognizer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class RecognizerStatus(val label: String) {
    IDLE("Idle"),
    CONNECTING("Connecting"),
    LISTENING("Listening"),
    RECONNECTING("Reconnecting"),
    ERROR("Error"),
}

interface TranslationCallbacks {
    fun onTokenStatus(ok: Boolean, message: String)
    fun onRecognizerStatus(status: RecognizerStatus, errorDetail: String? = null)
    fun onPartialSubtitle(german: String, english: String)
    fun onFinalSubtitle(german: String, english: String)
    fun onBacklogWarning(message: String?)
    fun onUsageUpdated(usedSeconds: Long, remainingSeconds: Long, warningReached: Boolean, limitReached: Boolean)
    fun onNetworkDisconnected()
    fun onReliabilityMetrics(reconnectCount: Int, proactiveRestarts: Int, voiceSwapRebuilds: Int, lastRecoveryMs: Long?)
}

class AzureTranslationEngine(
    private val jitterQueue: AudioJitterQueue,
    private val latencyTracker: LatencyTracker,
    private val usageTracker: UsageTracker,
    private val callbacks: TranslationCallbacks,
) {
    private val isRunning = AtomicBoolean(false)
    private val loggedSynthFormat = AtomicBoolean(false)
    private val ringBuffer = PcmRingBuffer()
    private val reconnectSm = ReconnectStateMachine()

    private val nextSegmentId = AtomicLong(1L)
    private val currentSynthSegmentId = AtomicLong(-1L)
    private val proactiveRestarts = AtomicInteger(0)
    private val voiceSwapRebuilds = AtomicInteger(0)

    @Volatile
    private var settings: TranslationSettings = TranslationSettings()

    @Volatile
    private var currentToken: SpeechTokenResponse? = null

    @Volatile
    private var pushStream: PushAudioInputStream? = null

    @Volatile
    private var recognizer: TranslationRecognizer? = null

    @Volatile
    private var latestFinalGerman: String? = null

    @Volatile
    private var lastFinalGermanBeforeRestart: String? = null

    @Volatile
    private var isRestarting = false

    @Volatile
    private var pendingVoiceSwap: VoiceGender? = null

    private var scheduler: ScheduledExecutorService? = null
    private val engineLock = Any()

    fun start(initialSettings: TranslationSettings, customSessionId: String? = null): Boolean {
        if (isRunning.get()) return true
        settings = initialSettings
        latencyTracker.startNewSession(
            segmentationSilenceMs = settings.segmentationSilenceMs,
            vadThreshold = settings.vadRmsThreshold,
            customSessionId = customSessionId,
        )

        if (usageTracker.isLimitReached()) {
            val used = usageTracker.getUsedSeconds()
            callbacks.onUsageUpdated(
                usedSeconds = used,
                remainingSeconds = 0L,
                warningReached = true,
                limitReached = true,
            )
            callbacks.onRecognizerStatus(
                RecognizerStatus.ERROR,
                "Monthly usage limit reached (${used / 60} min / 270 min). Hard stopped."
            )
            return false
        }

        loggedSynthFormat.set(false)
        reconnectSm.resetSessionCounters()
        proactiveRestarts.set(0)
        voiceSwapRebuilds.set(0)
        pendingVoiceSwap = null
        ringBuffer.clear()
        isRunning.set(true)
        callbacks.onReliabilityMetrics(0, 0, 0, null)

        val sched = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "AzureTranslationScheduler").apply { isDaemon = true }
        }
        scheduler = sched

        sched.execute {
            connectAndStart(replayRingBuffer = false)
        }
        sched.scheduleAtFixedRate(
            { refreshTokenJob() },
            TOKEN_REFRESH_MINUTES,
            TOKEN_REFRESH_MINUTES,
            TimeUnit.MINUTES
        )
        sched.scheduleAtFixedRate(
            { proactiveRestartJob() },
            PROACTIVE_RESTART_MINUTES,
            PROACTIVE_RESTART_MINUTES,
            TimeUnit.MINUTES
        )
        return true
    }

    fun pushMicAudio(pcm16Samples: ShortArray, sampleCount: Int) {
        if (!isRunning.get() || sampleCount <= 0) return

        val totalUsed = usageTracker.addAudioSamples(sampleCount, SAMPLE_RATE)
        val remaining = usageTracker.getRemainingSeconds()
        val warning = usageTracker.isWarningReached()
        val limitReached = totalUsed >= UsageTracker.HARD_LIMIT_SECONDS
        callbacks.onUsageUpdated(totalUsed, remaining, warning, limitReached)

        if (limitReached) {
            AudioLogger.e("Monthly Azure usage limit (4.5h) reached; stopping translation.")
            callbacks.onRecognizerStatus(
                RecognizerStatus.ERROR,
                "Monthly usage hard limit reached (4.5h / 270 min)."
            )
            stop()
            return
        }

        val bytes = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val s = pcm16Samples[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }

        ringBuffer.write(bytes, bytes.size)
        try {
            pushStream?.write(bytes)
        } catch (e: Exception) {
            AudioLogger.w("PushAudioInputStream write error: ${e.message}")
        }
    }

    fun stop() {
        isRunning.set(false)
        scheduler?.shutdownNow()
        scheduler = null
        ringBuffer.clear()
        jitterQueue.flush()
        reconnectSm.onStopped()
        synchronized(engineLock) {
            closeRecognizerLocked()
        }
        callbacks.onRecognizerStatus(RecognizerStatus.IDLE, null)
    }

    fun currentReconnectCount(): Int = reconnectSm.snapshot().reconnectCount
    fun currentProactiveRestarts(): Int = proactiveRestarts.get()
    fun currentVoiceSwapRebuilds(): Int = voiceSwapRebuilds.get()

    fun updateVoiceMidSession(newVoice: VoiceGender) {
        if (settings.voiceGender == newVoice) return
        if (isRunning.get()) {
            pendingVoiceSwap = newVoice
            AudioLogger.i("Voice swap queued for next segment boundary -> ${newVoice.azureVoiceName}")
        } else {
            settings = settings.copy(voiceGender = newVoice)
        }
    }

    private fun connectAndStart(replayRingBuffer: Boolean) {
        if (!isRunning.get()) return
        val connMetrics = reconnectSm.onConnecting()
        callbacks.onRecognizerStatus(
            if (connMetrics.state == ConnectionState.RECONNECTING) RecognizerStatus.RECONNECTING else RecognizerStatus.CONNECTING,
            null
        )

        val tokenResult = TokenClient.fetchToken(settings.backendBaseUrl)
        if (tokenResult.isFailure) {
            val err = tokenResult.exceptionOrNull()?.message ?: "Token fetch failed"
            AudioLogger.e("Token fetch failed: $err")
            callbacks.onTokenStatus(false, "Token error: $err")
            scheduleReconnect("Token error: $err")
            return
        }

        val tokenResp = tokenResult.getOrThrow()
        currentToken = tokenResp
        callbacks.onTokenStatus(true, "Token OK (${tokenResp.region})")

        try {
            val newRec = createRecognizer(tokenResp)
            synchronized(engineLock) {
                closeRecognizerLocked()
                pushStream = newRec.first
                recognizer = newRec.second
            }

            // Discard stale queued English audio on resume so old audio never replays.
            if (replayRingBuffer) {
                jitterQueue.flush()
                val snapshot = ringBuffer.snapshot()
                if (snapshot.isNotEmpty()) {
                    AudioLogger.i("Replaying ${snapshot.size} bytes of ring buffer after reconnect/restart")
                    newRec.first.write(snapshot)
                }
            }

            newRec.second.startContinuousRecognitionAsync().get()
            AudioLogger.i("TranslationRecognizer started (de-DE -> en, voice=${settings.voiceGender.azureVoiceName})")
        } catch (e: Exception) {
            val msg = e.message ?: "Recognizer start failed"
            AudioLogger.e("Failed to start TranslationRecognizer", e)
            scheduleReconnect("Start failed: $msg")
        }
    }

    private fun createRecognizer(tokenResp: SpeechTokenResponse): Pair<PushAudioInputStream, TranslationRecognizer> {
        val config = SpeechTranslationConfig.fromAuthorizationToken(tokenResp.token, tokenResp.region).apply {
            speechRecognitionLanguage = "de-DE"
            addTargetLanguage("en")
            voiceName = settings.voiceGender.azureVoiceName
            setProperty(
                PropertyId.Speech_SegmentationSilenceTimeoutMs,
                settings.segmentationSilenceMs.toString()
            )
            setProperty(
                PropertyId.SpeechServiceConnection_InitialSilenceTimeoutMs,
                settings.initialSilenceMs.toString()
            )
        }

        val format = AudioStreamFormat.getWaveFormatPCM(SAMPLE_RATE.toLong(), 16.toShort(), 1.toShort())
        val stream = AudioInputStream.createPushStream(format)
        val audioConfig = AudioConfig.fromStreamInput(stream)
        val rec = TranslationRecognizer(config, audioConfig)

        rec.sessionStarted.addEventListener { _, _ ->
            callbacks.onRecognizerStatus(RecognizerStatus.LISTENING, null)
            scheduler?.schedule({
                if (isRunning.get() && recognizer === rec) {
                    markConnectionHealthy()
                }
            }, 3, TimeUnit.SECONDS)
        }

        rec.recognizing.addEventListener { _, e ->
            markConnectionHealthy()
            val de = e.result.text.orEmpty()
            val en = e.result.translations["en"].orEmpty()
            if (de.isNotBlank() || en.isNotBlank()) {
                latencyTracker.recordRecognizing(de.length)
                callbacks.onPartialSubtitle(de, en)
            }
        }

        rec.recognized.addEventListener { _, e ->
            val reason = e.result.reason
            if (reason == ResultReason.TranslatedSpeech || reason == ResultReason.RecognizedSpeech) {
                val de = e.result.text.orEmpty().trim()
                val en = e.result.translations["en"].orEmpty().trim()
                if (de.isBlank() && en.isBlank()) return@addEventListener

                val prev = lastFinalGermanBeforeRestart
                if (prev != null) {
                    lastFinalGermanBeforeRestart = null
                    if (de.equals(prev, ignoreCase = true)) {
                        AudioLogger.i("Skipped duplicate segment after restart: '$de'")
                        return@addEventListener
                    }
                }

                latestFinalGerman = de
                val segId = nextSegmentId.getAndIncrement()
                currentSynthSegmentId.set(segId)
                latencyTracker.recordSpeechEnd(segId, germanText = de, englishText = en)
                callbacks.onFinalSubtitle(de, en)

                val queuedVoice = pendingVoiceSwap
                if (queuedVoice != null) {
                    pendingVoiceSwap = null
                    settings = settings.copy(voiceGender = queuedVoice)
                    AudioLogger.i("Deferred voice swap applied at segment boundary -> ${queuedVoice.azureVoiceName}")
                    scheduler?.execute { restartRecognizer(isVoiceSwap = true) }
                }
            }
        }

        rec.synthesizing.addEventListener { _, e ->
            val rawAudio = e.result.audio ?: return@addEventListener
            if (rawAudio.isEmpty()) return@addEventListener

            val parsed = WavHeaderParser.parseAndStrip(rawAudio)
            if (loggedSynthFormat.compareAndSet(false, true)) {
                AudioLogger.i(
                    "Synthesized audio format: RIFF=${parsed.hasRiffHeader}, " +
                        "rate=${parsed.sampleRateHz ?: 16_000}Hz, " +
                        "channels=${parsed.channels ?: 1}, " +
                        "bits=${parsed.bitsPerSample ?: 16}"
                )
            }

            if (parsed.pcmPayload.isNotEmpty()) {
                val segId = currentSynthSegmentId.get()
                if (segId > 0L) {
                    latencyTracker.recordFirstSynth(segId)
                }
                val res = jitterQueue.enqueue(parsed.pcmPayload, segId)
                if (res.droppedOverflow) {
                    val warn = "TTS backlog >10s safety cap: dropped ${res.droppedMs}ms older audio"
                    AudioLogger.w(warn)
                    callbacks.onBacklogWarning(warn)
                } else {
                    callbacks.onBacklogWarning(null)
                }
            }
        }

        rec.canceled.addEventListener { _, e ->
            if (e.reason == CancellationReason.Error) {
                val exact = "ErrorCode=${e.errorCode} | Details=${e.errorDetails}"
                AudioLogger.e("TranslationRecognizer canceled: $exact")
                callbacks.onNetworkDisconnected()
                jitterQueue.flush()
                scheduleReconnect(exact)
            } else {
                AudioLogger.i("TranslationRecognizer canceled: reason=${e.reason}")
            }
        }

        return stream to rec
    }

    private fun markConnectionHealthy() {
        val prevState = reconnectSm.snapshot().state
        if (prevState == ConnectionState.CONNECTED) return
        val recovered = reconnectSm.onConnected()
        if (recovered.lastRecoveryMs != null && recovered.reconnectCount > 0) {
            AudioLogger.i(
                "Network/recognizer recovered in ${recovered.lastRecoveryMs}ms " +
                    "(reconnectCount=${recovered.reconnectCount})"
            )
        }
        callbacks.onReliabilityMetrics(recovered.reconnectCount, proactiveRestarts.get(), voiceSwapRebuilds.get(), recovered.lastRecoveryMs)
        callbacks.onRecognizerStatus(RecognizerStatus.LISTENING, null)
    }

    private fun refreshTokenJob() {
        if (!isRunning.get()) return
        val res = TokenClient.fetchToken(settings.backendBaseUrl)
        if (res.isSuccess) {
            val tokenResp = res.getOrThrow()
            currentToken = tokenResp
            synchronized(engineLock) {
                try {
                    recognizer?.setAuthorizationToken(tokenResp.token)
                    callbacks.onTokenStatus(true, "Token refreshed (${tokenResp.region})")
                } catch (e: Exception) {
                    AudioLogger.w("setAuthorizationToken failed: ${e.message}")
                    callbacks.onTokenStatus(false, "Token refresh error: ${e.message}")
                }
            }
        } else {
            val err = res.exceptionOrNull()?.message ?: "Refresh failed"
            AudioLogger.w("Token refresh failed: $err")
            callbacks.onTokenStatus(false, "Token refresh failed: $err")
        }
    }

    private fun proactiveRestartJob() {
        restartRecognizer(isVoiceSwap = false)
    }

    private fun restartRecognizer(isVoiceSwap: Boolean) {
        if (!isRunning.get() || isRestarting) return
        val tokenResp = currentToken ?: return
        isRestarting = true
        try {
            val kind = if (isVoiceSwap) "Voice swap rebuild" else "Proactive 10-min recognizer restart"
            AudioLogger.i("$kind starting")
            lastFinalGermanBeforeRestart = latestFinalGerman
            val newRec = createRecognizer(tokenResp)
            val snapshot = ringBuffer.snapshot()
            if (snapshot.isNotEmpty()) {
                newRec.first.write(snapshot)
            }
            newRec.second.startContinuousRecognitionAsync().get()

            val oldStream: PushAudioInputStream?
            val oldRecognizer: TranslationRecognizer?
            synchronized(engineLock) {
                oldStream = pushStream
                oldRecognizer = recognizer
                pushStream = newRec.first
                recognizer = newRec.second
            }

            try {
                oldStream?.close()
                oldRecognizer?.stopContinuousRecognitionAsync()?.get()
                oldRecognizer?.close()
            } catch (e: Exception) {
                AudioLogger.w("Error closing previous recognizer during restart: ${e.message}")
            }
            val pCount = if (isVoiceSwap) proactiveRestarts.get() else proactiveRestarts.incrementAndGet()
            val vCount = if (isVoiceSwap) voiceSwapRebuilds.incrementAndGet() else voiceSwapRebuilds.get()
            val snap = reconnectSm.snapshot()
            callbacks.onReliabilityMetrics(snap.reconnectCount, pCount, vCount, snap.lastRecoveryMs)
            AudioLogger.i("$kind complete (proactiveRestarts=$pCount, voiceSwapRebuilds=$vCount)")
        } catch (e: Exception) {
            AudioLogger.e("Recognizer restart failed", e)
            scheduleReconnect("Restart failed: ${e.message}")
        } finally {
            isRestarting = false
        }
    }

    private fun scheduleReconnect(reason: String) {
        if (!isRunning.get()) return
        val (delayMs, metrics) = reconnectSm.onConnectionLost()
        AudioLogger.w("Scheduling reconnect in ${delayMs}ms ($reason)")
        callbacks.onNetworkDisconnected()
        callbacks.onReliabilityMetrics(metrics.reconnectCount, proactiveRestarts.get(), voiceSwapRebuilds.get(), metrics.lastRecoveryMs)
        callbacks.onRecognizerStatus(RecognizerStatus.RECONNECTING, "$reason (retry in ${delayMs / 1000}s)")
        jitterQueue.flush()
        scheduler?.schedule(
            { connectAndStart(replayRingBuffer = true) },
            delayMs,
            TimeUnit.MILLISECONDS
        )
    }

    private fun closeRecognizerLocked() {
        try {
            pushStream?.close()
        } catch (_: Exception) {
        } finally {
            pushStream = null
        }
        try {
            recognizer?.stopContinuousRecognitionAsync()?.get()
            recognizer?.close()
        } catch (_: Exception) {
        } finally {
            recognizer = null
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val TOKEN_REFRESH_MINUTES = 8L
        private const val PROACTIVE_RESTART_MINUTES = 10L
    }
}
