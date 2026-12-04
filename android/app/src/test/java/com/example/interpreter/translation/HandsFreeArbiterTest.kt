package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandsFreeArbiterTest {

    @Test
    fun `parses NBest confidence from Azure detailed JSON`() {
        val json = """{"RecognitionStatus":"Success","NBest":[{"Confidence":0.892,"Lexical":"hallo"}]}"""
        assertEquals(0.892, HandsFreeArbiter.parseConfidenceFromJson(json), 0.001)
        assertEquals(0.5, HandsFreeArbiter.parseConfidenceFromJson(null), 0.001)
    }

    @Test
    fun `picks German winner for clear German utterance and drops English alternative`() {
        val de = UtteranceCandidate(TranslationDirection.DE_TO_EN, "Guten Tag, wie geht es Ihnen?", "Hello, how are you?", confidence = 0.90, detectedLang = "de-DE")
        val en = UtteranceCandidate(TranslationDirection.EN_TO_DE, "Good and tug.", "Gut und Schlepper.", confidence = 0.55, detectedLang = "de-DE")

        val decision = HandsFreeArbiter.arbitrate(de, en)

        assertFalse(decision.isUnclear)
        assertEquals(TranslationDirection.DE_TO_EN, decision.winner?.direction)
        assertEquals("Good and tug.", decision.droppedText)
    }

    @Test
    fun `picks English winner for short phrases like Ja Nein and Okay`() {
        val jaDe = UtteranceCandidate(TranslationDirection.DE_TO_EN, "Ja.", "Yes.", confidence = 0.85, detectedLang = "de-DE")
        val jaEn = UtteranceCandidate(TranslationDirection.EN_TO_DE, "Yeah.", "Ja.", confidence = 0.50, detectedLang = "de-DE")
        assertEquals(TranslationDirection.DE_TO_EN, HandsFreeArbiter.arbitrate(jaDe, jaEn).winner?.direction)

        val okDe = UtteranceCandidate(TranslationDirection.DE_TO_EN, "Okay.", "Okay.", confidence = 0.72, detectedLang = "en-US")
        val okEn = UtteranceCandidate(TranslationDirection.EN_TO_DE, "Okay.", "Okay.", confidence = 0.80, detectedLang = "en-US")
        assertEquals(TranslationDirection.EN_TO_DE, HandsFreeArbiter.arbitrate(okDe, okEn).winner?.direction)
    }

    @Test
    fun `marks unclear and drops utterance when scores are too close`() {
        val de = UtteranceCandidate(TranslationDirection.DE_TO_EN, "Okay.", "Okay.", confidence = 0.75, detectedLang = null)
        val en = UtteranceCandidate(TranslationDirection.EN_TO_DE, "Okay.", "Okay.", confidence = 0.76, detectedLang = null)

        val decision = HandsFreeArbiter.arbitrate(de, en, minMargin = 0.08)

        assertTrue(decision.isUnclear)
        assertNull(decision.winner)
        assertTrue(decision.droppedText?.contains("Okay") == true)
    }
}
