package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatencyStatsTest {

    @Test
    fun `empty samples produce null median and p95`() {
        val summary = LatencyStats.summarize(emptyList())
        assertNull(summary.medianTotalMs)
        assertNull(summary.p95TotalMs)
        assertNull(summary.medianTrueEndToEndMs)
        assertNull(summary.p95TrueEndToEndMs)
        assertEquals(0, summary.count)
    }

    @Test
    fun `even sample count uses standard median average of two middle values`() {
        val s1 = LatencySample(
            segmentId = 1,
            speechEndMs = 1_000L,
            firstSynthMs = 1_500L,
            firstAudioMs = 1_593L,
            lastSpeechVadMs = 374L, // true_end_to_end = 1219
        )
        val s2 = LatencySample(
            segmentId = 2,
            speechEndMs = 2_000L,
            firstSynthMs = 2_300L,
            firstAudioMs = 2_368L,
            lastSpeechVadMs = 1_994L, // true_end_to_end = 374
        )

        val summary = LatencyStats.summarize(listOf(s1, s2))

        assertEquals(2, summary.count)
        assertEquals((593L + 368L) / 2L, summary.medianTotalMs)
        assertEquals((1219L + 374L) / 2L, summary.medianTrueEndToEndMs) // 796
    }

    @Test
    fun `computes median p95 and last 10 for both metrics`() {
        val samples = (1L..20L).map { idx ->
            LatencySample(
                segmentId = idx,
                speechEndMs = 1_000L,
                firstSynthMs = 1_000L + idx * 50L,
                firstAudioMs = 1_000L + idx * 100L,
                lastSpeechVadMs = 650L,
                segmentationSilenceMs = 350,
                sampleIndexN = idx.toInt(),
            )
        }

        val summary = LatencyStats.summarize(samples)

        assertEquals(20, summary.count)
        assertEquals(10, summary.lastTen.size)
        assertEquals(11L, summary.lastTen.first().segmentId)
        assertEquals(20L, summary.lastTen.last().segmentId)
        assertEquals(1_050L, summary.medianTotalMs) // avg(1000, 1100)
        assertEquals(1_900L, summary.p95TotalMs)
        assertEquals(1_400L, summary.medianTrueEndToEndMs) // avg(1350, 1450)
        assertEquals(2_250L, summary.p95TrueEndToEndMs)
    }
}
