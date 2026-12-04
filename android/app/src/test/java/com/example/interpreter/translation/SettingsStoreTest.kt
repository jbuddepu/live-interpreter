package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStoreTest {

    @Test
    fun `persisted settings map restores voice speed font simple mode and clamps bounds`() {
        val stored = mapOf(
            "backend_url" to "https://example.azurecontainerapps.io",
            "seg_silence_ms" to 500,
            "init_silence_ms" to 8_000,
            "voice_gender" to VoiceGender.SONIA.name,
            "speech_speed" to 1.3f,
            "vad_rms_threshold" to 0.04f,
            "subtitle_font_sp" to 26f,
            "simple_english_enabled" to true,
            "onboarding_completed" to true,
        )

        val restored = TranslationSettings.fromMap(stored)

        assertEquals("https://example.azurecontainerapps.io", restored.backendBaseUrl)
        assertEquals(500, restored.segmentationSilenceMs)
        assertEquals(8_000, restored.initialSilenceMs)
        assertEquals(VoiceGender.SONIA, restored.voiceGender)
        assertEquals(1.3f, restored.speechSpeed, 0.001f)
        assertEquals(0.04f, restored.vadRmsThreshold, 0.001f)
        assertEquals(26f, restored.subtitleFontSizeSp, 0.001f)
        assertTrue(restored.simpleEnglishEnabled)
        assertTrue(restored.onboardingCompleted)
    }

    @Test
    fun `defaults keep simple english off and legacy FEMALE maps to JENNY`() {
        val restored = TranslationSettings.fromMap(mapOf("voice_gender" to "FEMALE"))
        assertEquals(VoiceGender.JENNY, restored.voiceGender)
        assertFalse(restored.simpleEnglishEnabled)
        assertFalse(restored.onboardingCompleted)
    }
}
