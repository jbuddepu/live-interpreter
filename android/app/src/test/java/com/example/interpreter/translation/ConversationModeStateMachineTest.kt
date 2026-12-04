package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationModeStateMachineTest {

    @Test
    fun `transitions through LISTEN SPEAK_CAPTURE SPEAK_PLAYBACK and enforces 300ms tail gate`() {
        val sm = ConversationModeStateMachine(minPressMs = 300L, postPlaybackTailMs = 300L)

        assertEquals(ConversationMode.LISTEN, sm.currentMode())
        assertTrue(sm.shouldPushToListen(1_000L))
        assertFalse(sm.shouldPushToSpeak())

        // Press at 1000
        assertTrue(sm.onSpeakPressed(1_000L))
        assertEquals(ConversationMode.SPEAK_CAPTURE, sm.currentMode())
        assertFalse(sm.shouldPushToListen(1_100L))
        assertTrue(sm.shouldPushToSpeak())

        // Release at 1500 (500ms >= 300ms)
        assertTrue(sm.onSpeakReleased(1_500L))
        assertEquals(ConversationMode.SPEAK_PLAYBACK, sm.currentMode())
        assertFalse(sm.shouldPushToListen(1_600L))
        assertFalse(sm.shouldPushToSpeak())

        // Playback finishes at 2500 -> 300ms tail until 2800
        sm.onPlaybackFinished(2_500L)
        assertEquals(ConversationMode.LISTEN, sm.currentMode())
        assertFalse(sm.shouldPushToListen(2_600L))
        assertFalse(sm.shouldPushToListen(2_799L))
        assertTrue(sm.shouldPushToListen(2_800L))
    }

    @Test
    fun `ignores short press under 300ms and returns to LISTEN`() {
        val sm = ConversationModeStateMachine(minPressMs = 300L, postPlaybackTailMs = 300L)

        assertTrue(sm.onSpeakPressed(1_000L))
        assertFalse(sm.onSpeakReleased(1_200L)) // 200ms < 300ms
        assertEquals(ConversationMode.LISTEN, sm.currentMode())
        assertTrue(sm.shouldPushToListen(1_201L))
        assertFalse(sm.shouldPushToSpeak())
    }
}
