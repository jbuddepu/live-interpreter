package com.example.interpreter.translation

enum class ConversationMode(val label: String) {
    LISTEN("Listening"),
    SPEAK_CAPTURE("Speak: Listening (EN)"),
    SPEAK_PLAYBACK("Speak: Playing German"),
}

/**
 * Pure Kotlin half-duplex state machine for Phase 5a push-to-talk mode.
 * Ensures Listen recognizer receives no mic audio during SPEAK_CAPTURE,
 * SPEAK_PLAYBACK, or the 300 ms post-playback tail.
 */
class ConversationModeStateMachine(
    private val minPressMs: Long = 300L,
    private val postPlaybackTailMs: Long = 300L,
) {
    private val lock = Any()
    private var mode: ConversationMode = ConversationMode.LISTEN
    private var pressStartMs: Long = 0L
    private var tailUntilMs: Long = 0L

    fun currentMode(): ConversationMode = synchronized(lock) { mode }

    fun onSpeakPressed(nowMs: Long = System.currentTimeMillis()): Boolean {
        synchronized(lock) {
            if (mode != ConversationMode.LISTEN) return false
            pressStartMs = nowMs
            mode = ConversationMode.SPEAK_CAPTURE
            return true
        }
    }

    /**
     * Returns true if press was long enough (>= 300 ms) and transitions to SPEAK_PLAYBACK;
     * returns false if short press (< 300 ms) was ignored and reverts to LISTEN.
     */
    fun onSpeakReleased(nowMs: Long = System.currentTimeMillis()): Boolean {
        synchronized(lock) {
            if (mode != ConversationMode.SPEAK_CAPTURE) return false
            val heldMs = (nowMs - pressStartMs).coerceAtLeast(0L)
            if (heldMs < minPressMs) {
                mode = ConversationMode.LISTEN
                return false
            }
            mode = ConversationMode.SPEAK_PLAYBACK
            return true
        }
    }

    fun onPlaybackFinished(nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            tailUntilMs = nowMs + postPlaybackTailMs
            mode = ConversationMode.LISTEN
        }
    }

    fun onSpeakErrorOrNoSpeech() {
        synchronized(lock) {
            tailUntilMs = 0L
            mode = ConversationMode.LISTEN
        }
    }

    fun shouldPushToListen(nowMs: Long = System.currentTimeMillis()): Boolean {
        synchronized(lock) {
            return mode == ConversationMode.LISTEN && nowMs >= tailUntilMs
        }
    }

    fun shouldPushToSpeak(): Boolean {
        synchronized(lock) {
            return mode == ConversationMode.SPEAK_CAPTURE
        }
    }

    fun reset() {
        synchronized(lock) {
            mode = ConversationMode.LISTEN
            pressStartMs = 0L
            tailUntilMs = 0L
        }
    }
}
