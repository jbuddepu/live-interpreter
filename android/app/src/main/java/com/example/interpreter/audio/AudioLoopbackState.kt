package com.example.interpreter.audio

import com.example.interpreter.translation.ConversationMode
import com.example.interpreter.translation.LatencySummary
import com.example.interpreter.translation.RecognizerStatus
import com.example.interpreter.translation.SessionReport
import com.example.interpreter.translation.SubtitleEntry
import com.example.interpreter.translation.UsageTracker

enum class PipelineStatus {
    STOPPED,
    RUNNING,
    PAUSED_BLUETOOTH_DISCONNECTED,
    PAUSED_AUDIO_FOCUS_LOST,
}

data class AudioLoopbackState(
    val status: PipelineStatus = PipelineStatus.STOPPED,
    val preferredInputLabel: String = "None",
    val routedInputLabel: String = "None",
    val preferredOutputLabel: String = "None",
    val routedOutputLabel: String = "None",
    val isMicBuiltIn: Boolean = false,
    val isOutputBluetoothMedia: Boolean = false,
    val outputTransportLabel: String = "None",
    val bluetoothConnected: Boolean = false,
    val bluetoothBanner: String = "Checking Bluetooth audio...",
    val rmsLevel: Float = 0f,
    val loopbackDelayMs: Long? = null,
    val errorMessage: String? = null,
    // Phase 2 & 3 translation state
    val tokenOk: Boolean = false,
    val tokenStatusText: String = "Token: Idle",
    val recognizerStatus: RecognizerStatus = RecognizerStatus.IDLE,
    val recognizerErrorDetail: String? = null,
    val germanFinals: List<String> = emptyList(),
    val germanPartial: String = "",
    val englishFinals: List<String> = emptyList(),
    val englishPartial: String = "",
    val subtitleEntries: List<SubtitleEntry> = emptyList(),
    val isTranslating: Boolean = false,
    val queueDepthMs: Long = 0L,
    val backlogWarning: String? = null,
    val latencySummary: LatencySummary = LatencySummary(emptyList(), null, null, null, null, 0),
    val latencyCsvPath: String = "",
    val monthlyUsedSeconds: Long = 0L,
    val monthlyRemainingSeconds: Long = UsageTracker.HARD_LIMIT_SECONDS,
    val monthlyLimitSeconds: Long = UsageTracker.HARD_LIMIT_SECONDS,
    val monthlyWarningReached: Boolean = false,
    val monthlyLimitReached: Boolean = false,
    // Phase 3 reliability, speed, file test, and session report
    val activePlaybackSpeed: Float = 1.0f,
    val reconnectCount: Int = 0,
    val proactiveRestarts: Int = 0,
    val voiceSwapRebuilds: Int = 0,
    val lastRecoveryMs: Long? = null,
    val isFileTestActive: Boolean = false,
    val activeFileTestName: String? = null,
    val lastSessionReport: SessionReport? = null,
    // Phase 5a push-to-talk Speak mode
    val conversationMode: ConversationMode = ConversationMode.LISTEN,
    val isPlayingGermanOnSpeaker: Boolean = false,
    val speakStatusMessage: String? = null,
    val lastEnToDeLatencyMs: Long? = null,
    // Phase 5b hands-free mode
    val handsFreeActive: Boolean = false,
    val lastArbiterDebug: String? = null,
) {
    val isActiveOrPaused: Boolean
        get() = status != PipelineStatus.STOPPED
}
