package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyVadTest {

    @Test
    fun `ignores tail noise and holds 100ms hangover without advancing lastSpeechVadMs`() {
        val vad = EnergyVad(minThreshold = 0.025f, noiseMarginMultiplier = 2.0f, hangoverMs = 100L)

        // Quiet background frames
        assertFalse(vad.onFrame(0.010f, timestampMs = 1000L))
        assertFalse(vad.onFrame(0.012f, timestampMs = 1020L))

        // Speech frames (2+ consecutive above threshold)
        assertTrue(vad.onFrame(0.080f, timestampMs = 1040L))
        assertTrue(vad.onFrame(0.090f, timestampMs = 1060L))

        // Tail noise below threshold: hangover active at 1120 (60ms after 1060), expired at 1200 (140ms after)
        assertTrue(vad.onFrame(0.012f, timestampMs = 1120L))
        assertFalse(vad.onFrame(0.012f, timestampMs = 1200L))

        val trace = vad.snapshotAndResetSegmentTrace(fallbackMs = 1400L)
        assertEquals(1060L, trace.lastSpeechVadMs)
        assertEquals(6, trace.frameCount)
        assertTrue(trace.outlierBuckets100ms.isEmpty())
    }

    @Test
    fun `captures 100ms RMS buckets when vadGap exceeds 2000ms`() {
        val vad = EnergyVad(minThreshold = 0.025f, noiseMarginMultiplier = 2.0f, hangoverMs = 100L)
        vad.onFrame(0.080f, timestampMs = 1000L)
        vad.onFrame(0.085f, timestampMs = 1020L)
        vad.onFrame(0.015f, timestampMs = 2000L)
        vad.onFrame(0.018f, timestampMs = 3100L)

        val trace = vad.snapshotAndResetSegmentTrace(fallbackMs = 3500L)
        assertEquals(1020L, trace.lastSpeechVadMs)
        assertTrue(trace.outlierBuckets100ms.isNotEmpty())
    }
}
