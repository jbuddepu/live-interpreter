package com.example.interpreter.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.PlaybackParams
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.interpreter.BuildConfig
import com.example.interpreter.translation.ArbiterDecision
import com.example.interpreter.translation.AudioJitterQueue
import com.example.interpreter.translation.AzureTranslationEngine
import com.example.interpreter.translation.ConversationMode
import com.example.interpreter.translation.ConversationModeStateMachine
import com.example.interpreter.translation.HandsFreeCallbacks
import com.example.interpreter.translation.HandsFreeEngine
import com.example.interpreter.translation.LatencyTracker
import com.example.interpreter.translation.PlaybackSpeedController
import com.example.interpreter.translation.RecognizerStatus
import com.example.interpreter.translation.SessionReport
import com.example.interpreter.translation.SessionReportWriter
import com.example.interpreter.translation.SimplifyClient
import com.example.interpreter.translation.SpeakCallbacks
import com.example.interpreter.translation.SpeakTranslationEngine
import com.example.interpreter.translation.SubtitleBuffer
import com.example.interpreter.translation.TranslationCallbacks
import com.example.interpreter.translation.TranslationDirection
import com.example.interpreter.translation.TranslationSettings
import com.example.interpreter.translation.UsageTracker
import com.example.interpreter.translation.UtteranceCandidate
import com.example.interpreter.translation.WavFileFeeder
import com.example.interpreter.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.sqrt

class AudioLoopbackService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): AudioLoopbackService = this@AudioLoopbackService
    }

    private val binder = LocalBinder()
    private lateinit var audioManager: AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var jitterQueue: AudioJitterQueue
    private lateinit var latencyTracker: LatencyTracker
    private lateinit var usageTracker: UsageTracker
    private lateinit var sessionReportWriter: SessionReportWriter
    private lateinit var translationEngine: AzureTranslationEngine
    private lateinit var speakEngine: SpeakTranslationEngine
    private lateinit var handsFreeEngine: HandsFreeEngine
    private val conversationSm = ConversationModeStateMachine()
    private val speedController = PlaybackSpeedController()
    private val subtitleBuffer = SubtitleBuffer(maxLines = 6)
    private val simplifyExecutor = Executors.newCachedThreadPool()

    @Volatile
    private var activeSettings: TranslationSettings = TranslationSettings()

    @Volatile
    private var speakReleaseMs: Long = 0L

    private val _state = MutableStateFlow(AudioLoopbackState())
    val state: StateFlow<AudioLoopbackState> = _state.asStateFlow()

    @Volatile
    private var captureThread: Thread? = null

    @Volatile
    private var playbackThread: Thread? = null

    @Volatile
    private var keepRunning = false

    @Volatile
    private var isPausedByBluetooth = false

    @Volatile
    private var isPausedByFocus = false

    private val audioLock = Any()
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    private var totalFramesWritten: Long = 0L

    @Volatile
    private var lastLatencyRecordedSegmentId: Long = -1L

    @Volatile
    private var vadRmsThreshold: Float = 0.025f

    @Volatile
    private var sessionStartMs: Long = 0L

    @Volatile
    private var activeTestWavFile: File? = null

    @Volatile
    private var activeTestLoops: Int = 1

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            AudioLogger.i("Audio devices added (${addedDevices.size})")
            refreshAndLogDevices("devices_added")
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            AudioLogger.i("Audio devices removed (${removedDevices.size})")
            refreshAndLogDevices("devices_removed")
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                AudioLogger.w("Audio focus lost ($focusChange); pausing translation audio")
                isPausedByFocus = true
                pauseAudioHardware()
                updatePausedStatus()
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                AudioLogger.i("Audio focus gained")
                isPausedByFocus = false
                if (keepRunning && !isPausedByBluetooth) {
                    resumeAudioHardware()
                } else {
                    updatePausedStatus()
                }
            }
        }
    }

    private val translationCallbacks = object : TranslationCallbacks {
        override fun onTokenStatus(ok: Boolean, message: String) {
            _state.update { it.copy(tokenOk = ok, tokenStatusText = message) }
        }

        override fun onRecognizerStatus(status: RecognizerStatus, errorDetail: String?) {
            if (status == RecognizerStatus.LISTENING) {
                synchronized(audioLock) {
                    if (keepRunning && !isPausedByBluetooth && !isPausedByFocus &&
                        audioTrack?.playState != AudioTrack.PLAYSTATE_PLAYING
                    ) {
                        try {
                            audioTrack?.play()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            _state.update {
                it.copy(
                    recognizerStatus = status,
                    recognizerErrorDetail = errorDetail,
                )
            }
        }

        override fun onPartialSubtitle(german: String, english: String) {
            _state.update {
                it.copy(
                    germanPartial = german,
                    englishPartial = english,
                    isTranslating = german.isNotBlank() || english.isNotBlank(),
                )
            }
        }

        override fun onFinalSubtitle(german: String, english: String) {
            val entry = if (german.isNotBlank() || english.isNotBlank()) {
                subtitleBuffer.addFinal(german, english)
            } else {
                null
            }
            _state.update { current ->
                current.copy(
                    germanFinals = (current.germanFinals + german).filter { s -> s.isNotBlank() }.takeLast(30),
                    englishFinals = (current.englishFinals + english).filter { s -> s.isNotBlank() }.takeLast(30),
                    subtitleEntries = subtitleBuffer.snapshot(),
                    germanPartial = "",
                    englishPartial = "",
                    isTranslating = false,
                )
            }
            val cfg = activeSettings
            if (entry != null && cfg.simpleEnglishEnabled && english.isNotBlank()) {
                simplifyExecutor.execute {
                    val res = SimplifyClient.simplify(cfg.backendBaseUrl, english)
                    if (res.succeeded && !res.simpleText.isNullOrBlank()) {
                        val updated = subtitleBuffer.setSimplifiedEnglish(entry.id, res.simpleText)
                        _state.update { it.copy(subtitleEntries = updated) }
                    }
                }
            }
        }

        override fun onBacklogWarning(message: String?) {
            _state.update {
                it.copy(
                    backlogWarning = message,
                    queueDepthMs = jitterQueue.bufferedMs(),
                )
            }
        }

        override fun onUsageUpdated(
            usedSeconds: Long,
            remainingSeconds: Long,
            warningReached: Boolean,
            limitReached: Boolean,
        ) {
            _state.update {
                it.copy(
                    monthlyUsedSeconds = usedSeconds,
                    monthlyRemainingSeconds = remainingSeconds,
                    monthlyWarningReached = warningReached,
                    monthlyLimitReached = limitReached,
                )
            }
        }

        override fun onNetworkDisconnected() {
            // Stop playback immediately on network loss so stale audio never lingers.
            jitterQueue.flush()
            synchronized(audioLock) {
                try {
                    audioTrack?.pause()
                    audioTrack?.flush()
                } catch (_: Exception) {
                }
            }
            _state.update { it.copy(queueDepthMs = 0L) }
        }

        override fun onReliabilityMetrics(
            reconnectCount: Int,
            proactiveRestarts: Int,
            voiceSwapRebuilds: Int,
            lastRecoveryMs: Long?,
        ) {
            _state.update {
                it.copy(
                    reconnectCount = reconnectCount,
                    proactiveRestarts = proactiveRestarts,
                    voiceSwapRebuilds = voiceSwapRebuilds,
                    lastRecoveryMs = lastRecoveryMs,
                )
            }
        }
    }

    private val speakCallbacks = object : SpeakCallbacks {
        override fun onSpeakSubtitle(english: String, german: String) {
            val entry = subtitleBuffer.addFinal(german = german, english = english, isUserEnglish = true)
            _state.update {
                it.copy(
                    subtitleEntries = subtitleBuffer.snapshot(),
                    speakStatusMessage = null,
                )
            }
        }

        override fun onSpeakNoSpeech() {
            conversationSm.onSpeakErrorOrNoSpeech()
            _state.update {
                it.copy(
                    conversationMode = ConversationMode.LISTEN,
                    isPlayingGermanOnSpeaker = false,
                    speakStatusMessage = "No speech recognized",
                )
            }
        }

        override fun onSpeakError(message: String) {
            conversationSm.onSpeakErrorOrNoSpeech()
            _state.update {
                it.copy(
                    conversationMode = ConversationMode.LISTEN,
                    isPlayingGermanOnSpeaker = false,
                    speakStatusMessage = "Speak error: $message",
                )
            }
        }

        override fun onSpeakAudioReady(germanPcm16: ByteArray, englishText: String, germanText: String) {
            playGermanOnSpeaker(germanPcm16, englishText, germanText)
        }
    }

    private val handsFreeCallbacks = object : HandsFreeCallbacks {
        override fun onTokenStatus(ok: Boolean, message: String) {
            _state.update { it.copy(tokenOk = ok, tokenStatusText = message) }
        }

        override fun onRecognizerStatus(status: RecognizerStatus, errorDetail: String?) {
            _state.update { it.copy(recognizerStatus = status, recognizerErrorDetail = errorDetail) }
        }

        override fun onHandsFreeDecision(
            decision: ArbiterDecision,
            synthLatencyMs: Long?,
            direction: TranslationDirection?,
        ) {
            val debugText = if (decision.isUnclear || decision.winner == null) {
                "unclear (${decision.reason}, DE=${"%.2f".format(decision.scoreDe)}, EN=${"%.2f".format(decision.scoreEn)})"
            } else {
                "${decision.winner.direction.label} (${decision.reason}, DE=${"%.2f".format(decision.scoreDe)}, EN=${"%.2f".format(decision.scoreEn)}, synth=${synthLatencyMs ?: 0}ms)"
            }
            if (decision.isUnclear || decision.winner == null) {
                subtitleBuffer.addFinal(german = "", english = "unclear", directionLabel = "unclear")
            } else if (direction == TranslationDirection.DE_TO_EN) {
                subtitleBuffer.addFinal(
                    german = decision.winner.sourceText,
                    english = decision.winner.translatedText,
                    isUserEnglish = false,
                    directionLabel = "DE->EN",
                )
            } else {
                subtitleBuffer.addFinal(
                    german = decision.winner.translatedText,
                    english = decision.winner.sourceText,
                    isUserEnglish = true,
                    directionLabel = "EN->DE",
                )
            }
            _state.update {
                it.copy(
                    subtitleEntries = subtitleBuffer.snapshot(),
                    lastArbiterDebug = debugText,
                )
            }
        }

        override fun onHandsFreeGermanAudio(pcm16: ByteArray, winner: UtteranceCandidate, synthLatencyMs: Long) {
            // Reuse 5a half-duplex gate + speaker route guard: flush English queue, gate mic + 300ms tail.
            jitterQueue.flush()
            synchronized(audioLock) {
                try {
                    audioTrack?.pause()
                    audioTrack?.flush()
                } catch (_: Exception) {
                }
            }
            conversationSm.onSpeakPressed()
            conversationSm.onSpeakReleased(System.currentTimeMillis() + 500L)
            _state.update {
                it.copy(
                    conversationMode = ConversationMode.SPEAK_PLAYBACK,
                    isPlayingGermanOnSpeaker = true,
                    queueDepthMs = 0L,
                )
            }

            SpeakerPlaybackHelper.playGermanOnSpeaker(
                audioManager = audioManager,
                pcm = pcm16,
                onBeforePlay = { firstAudioMs ->
                    latencyTracker.recordEnToDeLatency(
                        buttonReleaseMs = winner.timestampMs,
                        firstAudioMs = firstAudioMs,
                        englishText = winner.sourceText,
                        germanText = winner.translatedText,
                    )
                },
                onRouteError = { err ->
                    _state.update { it.copy(speakStatusMessage = err) }
                },
            )

            conversationSm.onPlaybackFinished()
            synchronized(audioLock) {
                if (keepRunning && !isPausedByBluetooth && !isPausedByFocus) {
                    runCatching { audioTrack?.play() }
                }
            }
            _state.update {
                it.copy(
                    conversationMode = ConversationMode.LISTEN,
                    isPlayingGermanOnSpeaker = false,
                )
            }
        }

        override fun onUsageUpdated(
            usedSeconds: Long,
            remainingSeconds: Long,
            warningReached: Boolean,
            limitReached: Boolean,
        ) {
            _state.update {
                it.copy(
                    monthlyUsedSeconds = usedSeconds,
                    monthlyRemainingSeconds = remainingSeconds,
                    monthlyWarningReached = warningReached,
                    monthlyLimitReached = limitReached,
                )
            }
        }

        override fun onNetworkDisconnected() {
            jitterQueue.flush()
            synchronized(audioLock) {
                runCatching {
                    audioTrack?.pause()
                    audioTrack?.flush()
                }
            }
            _state.update { it.copy(queueDepthMs = 0L) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        jitterQueue = AudioJitterQueue()
        latencyTracker = LatencyTracker(this)
        usageTracker = UsageTracker(this)
        sessionReportWriter = SessionReportWriter(this)
        translationEngine = AzureTranslationEngine(
            jitterQueue = jitterQueue,
            latencyTracker = latencyTracker,
            usageTracker = usageTracker,
            callbacks = translationCallbacks,
        )
        speakEngine = SpeakTranslationEngine(
            usageTracker = usageTracker,
            callbacks = speakCallbacks,
        )
        handsFreeEngine = HandsFreeEngine(
            jitterQueue = jitterQueue,
            latencyTracker = latencyTracker,
            usageTracker = usageTracker,
            callbacks = handsFreeCallbacks,
        )

        _state.update {
            it.copy(
                latencyCsvPath = latencyTracker.csvAbsolutePath(),
                monthlyUsedSeconds = usageTracker.getUsedSeconds(),
                monthlyRemainingSeconds = usageTracker.getRemainingSeconds(),
                monthlyWarningReached = usageTracker.isWarningReached(),
                monthlyLimitReached = usageTracker.isLimitReached(),
            )
        }

        createNotificationChannel()
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
        refreshAndLogDevices("service_created")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                AudioLogger.i("Stop action received")
                stopPipeline()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                if (ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    val msg = "RECORD_AUDIO permission is required before starting microphone service."
                    AudioLogger.e(msg)
                    _state.update { it.copy(errorMessage = msg, status = PipelineStatus.STOPPED) }
                    stopSelf()
                    return START_NOT_STICKY
                }

                val wavName = if (BuildConfig.DEBUG) intent.getStringExtra(EXTRA_TEST_WAV_NAME) else null
                val loops = if (BuildConfig.DEBUG) intent.getIntExtra(EXTRA_TEST_WAV_LOOPS, 1) else 1
                val overrideSilenceMs = if (BuildConfig.DEBUG) intent.getIntExtra(EXTRA_TEST_SILENCE_MS, -1) else -1
                val overrideSimpleEn = if (BuildConfig.DEBUG && intent.hasExtra(EXTRA_TEST_SIMPLE_EN)) {
                    intent.getBooleanExtra(EXTRA_TEST_SIMPLE_EN, false)
                } else {
                    null
                }
                val overrideHandsFree = if (BuildConfig.DEBUG && intent.hasExtra(EXTRA_TEST_HANDS_FREE)) {
                    intent.getBooleanExtra(EXTRA_TEST_HANDS_FREE, false)
                } else {
                    null
                }
                val wavFile = wavName?.takeIf { it.isNotBlank() }?.let { File(filesDir, it) }

                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification("Starting German -> English interpreter..."),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    } else {
                        0
                    }
                )
                startPipeline(wavFile, loops, overrideSilenceMs, overrideSimpleEn, overrideHandsFree)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopPipeline()
        simplifyExecutor.shutdownNow()
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        super.onDestroy()
    }

    fun refreshDevicesNow() {
        refreshAndLogDevices("manual_refresh")
    }

    fun clearLatencyStats() {
        val cleared = latencyTracker.clearStats()
        _state.update { it.copy(latencySummary = cleared) }
        AudioLogger.i("In-memory latency stats cleared (CSV preserved append-only)")
    }

    fun updateSettingsLive(updated: TranslationSettings) {
        activeSettings = updated
        vadRmsThreshold = updated.vadRmsThreshold
        val newSpeed = speedController.setUserSpeed(updated.speechSpeed)
        synchronized(audioLock) {
            audioTrack?.let { applyTrackSpeed(it, newSpeed) }
        }
        _state.update { it.copy(activePlaybackSpeed = newSpeed) }
        if (keepRunning) {
            translationEngine.updateVoiceMidSession(updated.voiceGender)
            speakEngine.updateSettings(updated)
        }
    }

    fun onSpeakPressed() {
        if (!keepRunning) return
        if (!conversationSm.onSpeakPressed()) return
        // Flush English earphone queue and pause A2DP track on entering Speak mode.
        jitterQueue.flush()
        synchronized(audioLock) {
            try {
                audioTrack?.pause()
                audioTrack?.flush()
            } catch (_: Exception) {
            }
            if (audioRecord?.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                runCatching { audioRecord?.startRecording() }
            }
        }
        _state.update {
            it.copy(
                conversationMode = ConversationMode.SPEAK_CAPTURE,
                speakStatusMessage = null,
                queueDepthMs = 0L,
            )
        }
        speakEngine.startCapture(activeSettings)
    }

    fun onSpeakReleased() {
        if (!keepRunning) return
        speakReleaseMs = System.currentTimeMillis()
        if (!conversationSm.onSpeakReleased(speakReleaseMs)) {
            // Short press (< 300 ms) ignored -> return to LISTEN
            synchronized(audioLock) {
                if (!isPausedByBluetooth && !isPausedByFocus) {
                    runCatching { audioTrack?.play() }
                }
            }
            _state.update { it.copy(conversationMode = ConversationMode.LISTEN) }
            return
        }
        _state.update { it.copy(conversationMode = ConversationMode.SPEAK_PLAYBACK) }
        speakEngine.finishCaptureAndSynthesize()
    }

    private fun playGermanOnSpeaker(pcm: ByteArray, englishText: String, germanText: String) {
        if (pcm.isEmpty()) {
            conversationSm.onPlaybackFinished()
            _state.update {
                it.copy(
                    conversationMode = ConversationMode.LISTEN,
                    isPlayingGermanOnSpeaker = false,
                )
            }
            return
        }

        _state.update {
            it.copy(
                conversationMode = ConversationMode.SPEAK_PLAYBACK,
                isPlayingGermanOnSpeaker = true,
                speakStatusMessage = null,
            )
        }

        SpeakerPlaybackHelper.playGermanOnSpeaker(
            audioManager = audioManager,
            pcm = pcm,
            onBeforePlay = { firstAudioMs ->
                val enToDeMs = (firstAudioMs - speakReleaseMs).coerceAtLeast(0L)
                latencyTracker.recordEnToDeLatency(
                    buttonReleaseMs = speakReleaseMs,
                    firstAudioMs = firstAudioMs,
                    englishText = englishText,
                    germanText = germanText,
                )
                _state.update { it.copy(lastEnToDeLatencyMs = enToDeMs) }
                AudioLogger.i("Playing German on phone speaker (en_to_de=${enToDeMs}ms, bytes=${pcm.size})")
            },
            onRouteError = { err ->
                _state.update { it.copy(speakStatusMessage = err) }
            },
        )

        conversationSm.onPlaybackFinished()
        synchronized(audioLock) {
            if (keepRunning && !isPausedByBluetooth && !isPausedByFocus) {
                runCatching { audioTrack?.play() }
            } else if (isPausedByBluetooth) {
                runCatching { audioRecord?.stop() }
            }
        }
        _state.update {
            it.copy(
                conversationMode = ConversationMode.LISTEN,
                isPlayingGermanOnSpeaker = false,
            )
        }
    }

    private fun refreshAndLogDevices(reason: String) {
        val rawInputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val rawOutputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        val inputDescriptors = rawInputs.map { it.toDescriptor() }
        val outputDescriptors = rawOutputs.map { it.toDescriptor() }

        AudioLogger.i("--- Device Snapshot ($reason) ---")
        AudioLogger.i("Inputs (${inputDescriptors.size}): " +
            inputDescriptors.joinToString("; ") {
                "[id=${it.id}, ${DeviceSelector.deviceTypeName(it.type)}, name='${it.productName}']"
            }
        )
        AudioLogger.i("Outputs (${outputDescriptors.size}): " +
            outputDescriptors.joinToString("; ") {
                "[id=${it.id}, ${DeviceSelector.deviceTypeName(it.type)}, name='${it.productName}']"
            }
        )

        val mic = DeviceSelector.selectBuiltInMic(inputDescriptors)
        val btSelection = DeviceSelector.selectBluetoothOutput(outputDescriptors)

        val btConnected = btSelection != null
        val banner = if (btSelection != null) {
            "Connected (${btSelection.transport.label}): ${btSelection.device.productName}"
        } else {
            "Bluetooth disconnected"
        }

        _state.update { current ->
            current.copy(
                preferredInputLabel = DeviceSelector.formatDevice(mic),
                preferredOutputLabel = DeviceSelector.formatDevice(btSelection?.device),
                outputTransportLabel = btSelection?.transport?.label ?: "None",
                bluetoothConnected = btConnected,
                bluetoothBanner = banner,
                isMicBuiltIn = if (current.status == PipelineStatus.STOPPED) mic != null else current.isMicBuiltIn,
                isOutputBluetoothMedia = if (current.status == PipelineStatus.STOPPED) btConnected else current.isOutputBluetoothMedia,
            )
        }

        if (keepRunning) {
            if (!btConnected && !isPausedByBluetooth) {
                AudioLogger.w("Bluetooth media output disconnected mid-session; flushing & pausing immediately")
                isPausedByBluetooth = true
                jitterQueue.flush()
                pauseAudioHardware()
                updatePausedStatus()
            } else if (btConnected && isPausedByBluetooth) {
                AudioLogger.i("Bluetooth media output reconnected (${btSelection?.transport?.label}); resuming")
                isPausedByBluetooth = false
                if (!isPausedByFocus) {
                    resumeAudioHardware()
                } else {
                    updatePausedStatus()
                }
            }
        }
    }

    private fun startPipeline(
        testWavFile: File?,
        testLoops: Int,
        overrideSilenceMs: Int = -1,
        overrideSimpleEn: Boolean? = null,
        overrideHandsFree: Boolean? = null,
    ) {
        if (keepRunning) {
            AudioLogger.i("Pipeline already running")
            return
        }

        if (usageTracker.isLimitReached()) {
            val msg = "Monthly Azure usage hard limit reached (4.5h / 270 min). Refusing to start."
            AudioLogger.e(msg)
            _state.update {
                it.copy(
                    status = PipelineStatus.STOPPED,
                    errorMessage = msg,
                    monthlyLimitReached = true,
                )
            }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        refreshAndLogDevices("start_requested")

        val rawInputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val rawOutputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        val micInfo = rawInputs.firstOrNull { it.type == DeviceSelector.TYPE_BUILTIN_MIC }
        val btSelection = DeviceSelector.selectBluetoothOutput(rawOutputs.map { it.toDescriptor() })
        val btInfo = btSelection?.let { sel -> rawOutputs.firstOrNull { it.id == sel.device.id } }

        if (btSelection == null || btInfo == null) {
            val msg = "Refused to start: no Bluetooth A2DP or LE Audio earphone connected. Speaker/SCO playback is blocked."
            AudioLogger.e(msg)
            _state.update {
                it.copy(
                    status = PipelineStatus.STOPPED,
                    errorMessage = msg,
                    bluetoothConnected = false,
                    bluetoothBanner = "Bluetooth disconnected",
                )
            }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val isFileMode = BuildConfig.DEBUG && testWavFile != null && testWavFile.exists()
        if (!isFileMode && micInfo == null) {
            val msg = "Refused to start: built-in microphone (TYPE_BUILTIN_MIC) not found."
            AudioLogger.e(msg)
            _state.update { it.copy(status = PipelineStatus.STOPPED, errorMessage = msg) }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        if (!requestAudioFocus()) {
            val msg = "Could not obtain audio focus."
            AudioLogger.e(msg)
            _state.update { it.copy(status = PipelineStatus.STOPPED, errorMessage = msg) }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val loaded = TranslationSettings.load(this)
        val settings = loaded.copy(
            segmentationSilenceMs = if (overrideSilenceMs > 0) overrideSilenceMs else loaded.segmentationSilenceMs,
            simpleEnglishEnabled = overrideSimpleEn ?: loaded.simpleEnglishEnabled,
            handsFreeEnabled = overrideHandsFree ?: loaded.handsFreeEnabled,
        )
        activeSettings = settings
        vadRmsThreshold = settings.vadRmsThreshold
        val initialSpeed = speedController.setUserSpeed(settings.speechSpeed)

        val created = createAndStartAudioHardware(
            micInfo = if (isFileMode) null else micInfo,
            btInfo = btInfo,
            transport = btSelection.transport,
            playbackSpeed = initialSpeed,
        )
        if (!created) {
            abandonAudioFocus()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        jitterQueue.flush()
        jitterQueue.resetMetrics()
        lastLatencyRecordedSegmentId = -1L
        sessionStartMs = System.currentTimeMillis()
        activeTestWavFile = if (isFileMode) testWavFile else null
        activeTestLoops = testLoops.coerceAtLeast(1)

        val customSessionId = if (isFileMode && testWavFile != null) {
            "${testWavFile.nameWithoutExtension}_sil${settings.segmentationSilenceMs}"
        } else {
            null
        }

        val startedEngine = if (settings.handsFreeEnabled) {
            handsFreeEngine.start(settings, customSessionId)
        } else {
            translationEngine.start(settings, customSessionId)
        }
        if (!startedEngine) {
            synchronized(audioLock) { releaseAudioHardwareLocked() }
            abandonAudioFocus()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        isPausedByBluetooth = false
        isPausedByFocus = false
        keepRunning = true
        _state.update {
            it.copy(
                status = PipelineStatus.RUNNING,
                errorMessage = null,
                recognizerErrorDetail = null,
                outputTransportLabel = btSelection.transport.label,
                activePlaybackSpeed = initialSpeed,
                isFileTestActive = isFileMode,
                activeFileTestName = if (isFileMode) testWavFile?.name else null,
                handsFreeActive = settings.handsFreeEnabled,
            )
        }
        val modePrefix = when {
            isFileMode -> "FileTest(${testWavFile?.name})"
            settings.handsFreeEnabled -> "Hands-Free DE<->EN"
            else -> "Live DE->EN"
        }
        updateNotification("$modePrefix: -> ${btSelection.transport.label}")
        if (!settings.handsFreeEnabled) {
            speakEngine.preWarm(settings)
        }
        startWorkerThreads(isFileMode)
    }

    private fun createAndStartAudioHardware(
        micInfo: AudioDeviceInfo?,
        btInfo: AudioDeviceInfo,
        transport: OutputTransport,
        playbackSpeed: Float,
    ): Boolean {
        synchronized(audioLock) {
            releaseAudioHardwareLocked()

            var record: AudioRecord? = null
            if (micInfo != null) {
                val minRecBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                val recBufBytes = maxOf(minRecBuf, CHUNK_BYTES * 4)

                val rec = try {
                    AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.MIC)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(recBufBytes)
                        .build()
                } catch (e: SecurityException) {
                    AudioLogger.e("SecurityException creating AudioRecord", e)
                    _state.update { it.copy(errorMessage = "Microphone permission denied: ${e.message}") }
                    return false
                } catch (e: Exception) {
                    AudioLogger.e("Failed to create AudioRecord", e)
                    _state.update { it.copy(errorMessage = "AudioRecord init failed: ${e.message}") }
                    return false
                }

                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    AudioLogger.e("AudioRecord not initialized")
                    rec.release()
                    _state.update { it.copy(errorMessage = "AudioRecord failed to initialize") }
                    return false
                }
                val micPrefOk = rec.setPreferredDevice(micInfo)
                AudioLogger.i("Preferred mic set before start: ${micInfo.productName} ($micPrefOk)")
                record = rec
            }

            val minTrackBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val trackBufBytes = maxOf(minTrackBuf, CHUNK_BYTES * 4)

            val trackBuilder = AudioTrack.Builder()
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
                .setBufferSizeInBytes(trackBufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }

            val track = try {
                trackBuilder.build()
            } catch (e: Exception) {
                AudioLogger.e("Failed to create AudioTrack", e)
                record?.release()
                _state.update { it.copy(errorMessage = "AudioTrack init failed: ${e.message}") }
                return false
            }

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                AudioLogger.e("AudioTrack not initialized")
                record?.release()
                track.release()
                _state.update { it.copy(errorMessage = "AudioTrack failed to initialize") }
                return false
            }

            val trackPrefOk = track.setPreferredDevice(btInfo)
            AudioLogger.i("Preferred output set before start: ${btInfo.productName} [${transport.label}] ($trackPrefOk)")
            applyTrackSpeed(track, playbackSpeed)

            totalFramesWritten = 0L
            record?.startRecording()
            track.play()

            val (routedIn, routedOut) = waitForRoutedDevices(record, track)
            val routedInDesc = routedIn?.toDescriptor()
            val routedOutDesc = routedOut?.toDescriptor()

            val micValid = if (record != null) DeviceSelector.isAcceptedInput(routedInDesc) else true
            val outValid = DeviceSelector.isAcceptedOutput(routedOutDesc)
            val routedTransport = DeviceSelector.outputTransportForType(routedOutDesc?.type)

            AudioLogger.i(
                "Routed devices after start: input=${if (record != null) DeviceSelector.formatDevice(routedInDesc) else "FileTest"}, " +
                    "output=${DeviceSelector.formatDevice(routedOutDesc)}"
            )

            _state.update {
                it.copy(
                    routedInputLabel = if (record != null) DeviceSelector.formatDevice(routedInDesc) else "FileTest (${activeTestWavFile?.name})",
                    routedOutputLabel = DeviceSelector.formatDevice(routedOutDesc),
                    isMicBuiltIn = micValid,
                    isOutputBluetoothMedia = outValid,
                    outputTransportLabel = routedTransport?.label ?: it.outputTransportLabel,
                )
            }

            if (!micValid || !outValid) {
                val reason = buildString {
                    if (!micValid) {
                        append("Routed input is NOT built-in mic (${DeviceSelector.formatDevice(routedInDesc)}). ")
                    }
                    if (!outValid) {
                        append("Routed output is NOT A2DP/LE Audio (${DeviceSelector.formatDevice(routedOutDesc)}). ")
                    }
                }.trim()
                AudioLogger.e("Routing verification failed: $reason")
                track.pause()
                track.flush()
                track.release()
                record?.stop()
                record?.release()
                _state.update {
                    it.copy(
                        status = PipelineStatus.STOPPED,
                        errorMessage = reason,
                    )
                }
                return false
            }

            audioRecord = record
            audioTrack = track
            return true
        }
    }

    private fun applyTrackSpeed(track: AudioTrack, speed: Float) {
        try {
            track.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1.0f)
        } catch (e: Exception) {
            AudioLogger.w("setPlaybackParams($speed) failed: ${e.message}")
        }
    }

    private fun waitForRoutedDevices(
        record: AudioRecord?,
        track: AudioTrack,
    ): Pair<AudioDeviceInfo?, AudioDeviceInfo?> {
        val deadlineNs = System.nanoTime() + ROUTED_RETRY_TIMEOUT_NS
        var routedIn: AudioDeviceInfo? = record?.routedDevice
        var routedOut: AudioDeviceInfo? = track.routedDevice

        while (((record != null && routedIn == null) || routedOut == null) && System.nanoTime() < deadlineNs) {
            try {
                Thread.sleep(ROUTED_POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                break
            }
            routedIn = record?.routedDevice
            routedOut = track.routedDevice
        }
        return routedIn to routedOut
    }

    private fun pauseAudioHardware() {
        synchronized(audioLock) {
            try {
                audioTrack?.pause()
                audioTrack?.flush()
            } catch (e: Exception) {
                AudioLogger.w("Error pausing AudioTrack: ${e.message}")
            }
            try {
                if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord?.stop()
                }
            } catch (e: Exception) {
                AudioLogger.w("Error stopping AudioRecord: ${e.message}")
            }
            _state.update { it.copy(rmsLevel = 0f, queueDepthMs = 0L) }
        }
    }

    private fun resumeAudioHardware() {
        val rawInputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val rawOutputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val micInfo = rawInputs.firstOrNull { it.type == DeviceSelector.TYPE_BUILTIN_MIC }
        val btSelection = DeviceSelector.selectBluetoothOutput(rawOutputs.map { it.toDescriptor() })
        val btInfo = btSelection?.let { sel -> rawOutputs.firstOrNull { it.id == sel.device.id } }

        val isFileMode = activeTestWavFile != null
        if ((!isFileMode && micInfo == null) || btSelection == null || btInfo == null) {
            AudioLogger.w("Cannot resume: mic or Bluetooth media output unavailable")
            isPausedByBluetooth = btInfo == null
            updatePausedStatus()
            return
        }

        val ok = createAndStartAudioHardware(
            micInfo = if (isFileMode) null else micInfo,
            btInfo = btInfo,
            transport = btSelection.transport,
            playbackSpeed = speedController.getCurrentSpeed(),
        )
        if (ok) {
            _state.update {
                it.copy(
                    status = PipelineStatus.RUNNING,
                    errorMessage = null,
                    outputTransportLabel = btSelection.transport.label,
                )
            }
            updateNotification("Live DE->EN: -> ${btSelection.transport.label}")
        } else {
            stopPipeline()
            stopSelf()
        }
    }

    private fun updatePausedStatus() {
        val newStatus = when {
            !keepRunning -> PipelineStatus.STOPPED
            isPausedByBluetooth -> PipelineStatus.PAUSED_BLUETOOTH_DISCONNECTED
            isPausedByFocus -> PipelineStatus.PAUSED_AUDIO_FOCUS_LOST
            else -> PipelineStatus.RUNNING
        }
        _state.update { it.copy(status = newStatus) }
        val notifText = when (newStatus) {
            PipelineStatus.PAUSED_BLUETOOTH_DISCONNECTED -> "Paused: Bluetooth disconnected"
            PipelineStatus.PAUSED_AUDIO_FOCUS_LOST -> "Paused: Audio focus lost"
            PipelineStatus.RUNNING -> "Live DE->EN: -> ${_state.value.outputTransportLabel}"
            PipelineStatus.STOPPED -> "Stopped"
        }
        updateNotification(notifText)
    }

    private fun startWorkerThreads(isFileMode: Boolean) {
        val capThread = if (isFileMode) {
            Thread({
                val file = activeTestWavFile ?: return@Thread
                WavFileFeeder.feedFileLoop(
                    wavFile = file,
                    loops = activeTestLoops,
                    isRunning = { keepRunning },
                    isPaused = { isPausedByBluetooth || isPausedByFocus },
                    onChunk = { samples, count ->
                        val rms = computeRms(samples, count)
                        if (conversationSm.shouldPushToListen()) {
                            latencyTracker.recordSpeechActivity(rms, vadRmsThreshold)
                            if (activeSettings.handsFreeEnabled) {
                                handsFreeEngine.pushMicAudio(samples, count)
                            } else {
                                translationEngine.pushMicAudio(samples, count)
                            }
                        }
                        _state.update {
                            it.copy(
                                rmsLevel = rms,
                                queueDepthMs = jitterQueue.bufferedMs(),
                            )
                        }
                    },
                    onCompleted = {
                        AudioLogger.i("FileTest feeder finished; tap Stop when final TTS finishes.")
                    }
                )
            }, "FileTestFeederThread")
        } else {
            Thread({
                val pcmBuffer = ShortArray(CHUNK_FRAMES)
                var lastUiUpdateNs = 0L
                var lastRouteCheckNs = 0L

                while (keepRunning) {
                    val inSpeakCapture = conversationSm.shouldPushToSpeak()
                    if (!inSpeakCapture && (isPausedByBluetooth || isPausedByFocus)) {
                        try {
                            Thread.sleep(50)
                        } catch (_: InterruptedException) {
                            break
                        }
                        continue
                    }

                    val rec: AudioRecord?
                    val trk: AudioTrack?
                    synchronized(audioLock) {
                        rec = audioRecord
                        trk = audioTrack
                    }

                    if (rec == null || (!inSpeakCapture && trk == null) ||
                        rec.recordingState != AudioRecord.RECORDSTATE_RECORDING
                    ) {
                        try {
                            Thread.sleep(20)
                        } catch (_: InterruptedException) {
                            break
                        }
                        continue
                    }

                    val read = rec.read(pcmBuffer, 0, pcmBuffer.size)
                    if (read <= 0) {
                        if (read < 0) {
                            AudioLogger.w("AudioRecord.read returned $read")
                        }
                        continue
                    }

                    val rms = computeRms(pcmBuffer, read)
                    if (conversationSm.shouldPushToSpeak()) {
                        speakEngine.pushAudio(pcmBuffer, read)
                    } else if (conversationSm.shouldPushToListen()) {
                        latencyTracker.recordSpeechActivity(rms, vadRmsThreshold)
                        if (activeSettings.handsFreeEnabled) {
                            handsFreeEngine.pushMicAudio(pcmBuffer, read)
                        } else {
                            translationEngine.pushMicAudio(pcmBuffer, read)
                        }
                    }

                    val nowNs = System.nanoTime()
                    if (!inSpeakCapture && trk != null && nowNs - lastRouteCheckNs >= ROUTE_CHECK_INTERVAL_NS) {
                        lastRouteCheckNs = nowNs
                        val curOut = trk.routedDevice?.toDescriptor()
                        if (curOut != null && !DeviceSelector.isAcceptedOutput(curOut)) {
                            AudioLogger.e("Unsafe output routing detected (${DeviceSelector.formatDevice(curOut)}); pausing AudioTrack")
                            isPausedByBluetooth = true
                            jitterQueue.flush()
                            pauseAudioHardware()
                            updatePausedStatus()
                            continue
                        }
                    }

                    if (nowNs - lastUiUpdateNs >= UI_UPDATE_INTERVAL_NS) {
                        lastUiUpdateNs = nowNs
                        _state.update {
                            it.copy(
                                rmsLevel = rms,
                                queueDepthMs = jitterQueue.bufferedMs(),
                            )
                        }
                    }
                }
            }, "AudioCaptureThread")
        }

        val playThread = Thread({
            val audioTimestamp = AudioTimestamp()
            var lastSpeedCheckNs = 0L
            while (keepRunning) {
                if (isPausedByBluetooth || isPausedByFocus) {
                    try {
                        Thread.sleep(40)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                val chunk = jitterQueue.pollForPlayback()
                if (chunk == null) {
                    try {
                        Thread.sleep(15)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                val trk: AudioTrack?
                synchronized(audioLock) {
                    trk = audioTrack
                }
                if (trk == null || trk.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    continue
                }

                if (chunk.segmentId > 0L && chunk.segmentId != lastLatencyRecordedSegmentId) {
                    lastLatencyRecordedSegmentId = chunk.segmentId
                    val summary = latencyTracker.recordFirstAudioWrite(chunk.segmentId)
                    if (summary != null) {
                        _state.update { it.copy(latencySummary = summary) }
                    }
                }

                var offset = 0
                val sliceBytes = CHUNK_BYTES * 2
                while (offset < chunk.pcmBytes.size && keepRunning && !isPausedByBluetooth && !isPausedByFocus) {
                    val nowNs = System.nanoTime()
                    if (nowNs - lastSpeedCheckNs >= SPEED_CHECK_INTERVAL_NS) {
                        lastSpeedCheckNs = nowNs
                        val remainingInChunkMs = ((chunk.pcmBytes.size - offset) * 1000L) / (SAMPLE_RATE * 2)
                        val totalBacklogMs = jitterQueue.bufferedMs() + remainingInChunkMs
                        val prevSpeed = speedController.getCurrentSpeed()
                        val nextSpeed = speedController.updateForBacklog(totalBacklogMs)
                        if (nextSpeed != prevSpeed) {
                            applyTrackSpeed(trk, nextSpeed)
                            AudioLogger.i("Adaptive playback speed -> ${nextSpeed}x (backlog=${totalBacklogMs}ms)")
                            _state.update { it.copy(activePlaybackSpeed = nextSpeed) }
                        }
                    }

                    val toWrite = minOf(sliceBytes, chunk.pcmBytes.size - offset)
                    val writtenBytes = trk.write(
                        chunk.pcmBytes,
                        offset,
                        toWrite,
                        AudioTrack.WRITE_BLOCKING
                    )
                    if (writtenBytes <= 0) break
                    offset += writtenBytes
                    totalFramesWritten += writtenBytes / 2
                }

                val trackDelayMs = estimateTrackBufferMs(trk, audioTimestamp, totalFramesWritten)
                _state.update {
                    it.copy(
                        loopbackDelayMs = trackDelayMs,
                        queueDepthMs = jitterQueue.bufferedMs(),
                    )
                }
            }
        }, "AudioPlaybackThread")

        captureThread = capThread
        playbackThread = playThread
        capThread.start()
        playThread.start()
    }

    private fun computeRms(samples: ShortArray, count: Int): Float {
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val normalized = samples[i] / 32768.0
            sumSq += normalized * normalized
        }
        return sqrt(sumSq / count).toFloat().coerceIn(0f, 1f)
    }

    private fun estimateTrackBufferMs(
        track: AudioTrack,
        timestamp: AudioTimestamp,
        writtenFrames: Long,
    ): Long {
        val hasTimestamp = try {
            track.getTimestamp(timestamp)
        } catch (_: Exception) {
            false
        }
        val queuedTrackFrames = if (hasTimestamp && timestamp.framePosition >= 0) {
            val elapsedNs = (System.nanoTime() - timestamp.nanoTime).coerceAtLeast(0L)
            val presentedNow = timestamp.framePosition + (elapsedNs * SAMPLE_RATE / 1_000_000_000L)
            (writtenFrames - presentedNow).coerceIn(0L, track.bufferSizeInFrames.toLong())
        } else {
            (track.bufferSizeInFrames / 2).toLong()
        }
        return (queuedTrackFrames * 1000L) / SAMPLE_RATE
    }

    private fun stopPipeline() {
        val wasRunning = keepRunning
        keepRunning = false
        isPausedByBluetooth = false
        isPausedByFocus = false

        val droppedMs = jitterQueue.totalDroppedMs()
        val maxBacklogMs = jitterQueue.maxBacklogMs()
        val reconnects = translationEngine.currentReconnectCount()
        val proactive = translationEngine.currentProactiveRestarts()
        val voiceSwaps = translationEngine.currentVoiceSwapRebuilds()

        jitterQueue.flush()
        translationEngine.stop()
        handsFreeEngine.stop()
        speakEngine.shutdown()
        conversationSm.reset()
        speedController.resetToUserSpeed()

        captureThread?.interrupt()
        playbackThread?.interrupt()
        captureThread = null
        playbackThread = null

        synchronized(audioLock) {
            releaseAudioHardwareLocked()
        }
        abandonAudioFocus()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)

        var report: SessionReport? = null
        if (wasRunning && sessionStartMs > 0L) {
            val durationSec = ((System.currentTimeMillis() - sessionStartMs) / 1000L).coerceAtLeast(0L)
            val summary = latencyTracker.currentSessionSummary()
            report = SessionReport(
                sessionId = latencyTracker.currentSessionId(),
                durationSec = durationSec,
                segments = summary.count,
                recMedianMs = summary.medianTotalMs,
                recP95Ms = summary.p95TotalMs,
                e2eMedianMs = summary.medianTrueEndToEndMs,
                e2eP95Ms = summary.p95TrueEndToEndMs,
                reconnectCount = reconnects,
                proactiveRestarts = proactive,
                voiceSwapRebuilds = voiceSwaps,
                droppedAudioMs = droppedMs,
                maxBacklogMs = maxBacklogMs,
            )
            sessionReportWriter.append(report)
        }
        sessionStartMs = 0L
        activeTestWavFile = null

        _state.update {
            it.copy(
                status = PipelineStatus.STOPPED,
                routedInputLabel = "None",
                routedOutputLabel = "None",
                rmsLevel = 0f,
                loopbackDelayMs = null,
                queueDepthMs = 0L,
                germanPartial = "",
                englishPartial = "",
                isFileTestActive = false,
                activeFileTestName = null,
                handsFreeActive = false,
                conversationMode = ConversationMode.LISTEN,
                isPlayingGermanOnSpeaker = false,
                speakStatusMessage = null,
                lastSessionReport = report ?: it.lastSessionReport,
            )
        }
    }

    private fun releaseAudioHardwareLocked() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {
        } finally {
            audioTrack = null
        }
        try {
            if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                audioRecord?.stop()
            }
            audioRecord?.release()
        } catch (_: Exception) {
        } finally {
            audioRecord = null
        }
    }

    private fun requestAudioFocus(): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
            .build()
        focusRequest = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        focusRequest?.let { req ->
            audioManager.abandonAudioFocusRequest(req)
            focusRequest = null
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Live Interpreter",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "German to English live translation over Bluetooth A2DP/LE Audio"
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AudioLoopbackService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("German -> English Interpreter")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    private fun AudioDeviceInfo.toDescriptor(): AudioDeviceDescriptor {
        return AudioDeviceDescriptor(
            type = type,
            id = id,
            productName = productName?.toString().orEmpty(),
        )
    }

    companion object {
        const val ACTION_START = "com.example.interpreter.action.START"
        const val ACTION_STOP = "com.example.interpreter.action.STOP"
        const val EXTRA_TEST_WAV_NAME = "extra_test_wav_name"
        const val EXTRA_TEST_WAV_LOOPS = "extra_test_wav_loops"
        const val EXTRA_TEST_SILENCE_MS = "extra_test_silence_ms"
        const val EXTRA_TEST_SIMPLE_EN = "extra_test_simple_en"
        const val EXTRA_TEST_HANDS_FREE = "extra_test_hands_free"

        private const val CHANNEL_ID = "interpreter_audio_channel"
        private const val NOTIFICATION_ID = 1001

        private const val SAMPLE_RATE = 16_000
        private const val CHUNK_FRAMES = 320
        private const val CHUNK_BYTES = CHUNK_FRAMES * 2

        private const val ROUTED_RETRY_TIMEOUT_NS = 1_000_000_000L
        private const val ROUTED_POLL_INTERVAL_MS = 50L
        private const val ROUTE_CHECK_INTERVAL_NS = 500_000_000L
        private const val UI_UPDATE_INTERVAL_NS = 100_000_000L
        private const val SPEED_CHECK_INTERVAL_NS = 400_000_000L
    }
}
