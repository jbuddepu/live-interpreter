package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageTrackerTest {

    private class InMemoryUsageStore : UsageStore {
        private val map = mutableMapOf<String, Long>()
        override fun getLong(key: String, defaultValue: Long): Long = map[key] ?: defaultValue
        override fun putLong(key: String, value: Long) {
            map[key] = value
        }
    }

    @Test
    fun `persists monthly usage across restarts and enforces 4h warn and 4_5h hard stop`() {
        val backingStore = InMemoryUsageStore()
        val tracker1 = UsageTracker(backingStore) { "2026-12" }

        // Push 4.0 hours (14,400 s * 16,000 samples/s)
        for (i in 0 until 14_400) {
            tracker1.addAudioSamples(16_000)
        }
        assertTrue(tracker1.isWarningReached())
        assertFalse(tracker1.isLimitReached())
        assertEquals(1_800L, tracker1.getRemainingSeconds())

        // Recreate tracker (simulating app restart) with same backing store
        val tracker2 = UsageTracker(backingStore) { "2026-12" }
        assertEquals(14_400L, tracker2.getUsedSeconds())
        assertTrue(tracker2.isWarningReached())
        assertFalse(tracker2.isLimitReached())

        // Push another 0.5 hours -> hits 4.5 h hard limit (16,200 s)
        for (i in 0 until 1_800) {
            tracker2.addAudioSamples(16_000)
        }
        assertTrue(tracker2.isLimitReached())
        assertEquals(0L, tracker2.getRemainingSeconds())
    }

    @Test
    fun `hands free doubles quota consumption and enforces 3h warn and 4h hard stop`() {
        val backingStore = InMemoryUsageStore()
        val tracker = UsageTracker(backingStore) { "2026-12" }

        // Push 5,400 s of wall-clock audio at 2x multiplier = 10,800 s (3.0 h)
        for (i in 0 until 5_400) {
            tracker.addAudioSamples(16_000, multiplier = 2)
        }
        assertEquals(10_800L, tracker.getUsedSeconds())
        assertTrue(tracker.isWarningReached(handsFreeMode = true))
        assertFalse(tracker.isLimitReached(handsFreeMode = true))
        assertEquals(3_600L, tracker.getRemainingSeconds(handsFreeMode = true))

        // Push another 1,800 s at 2x = 14,400 s (4.0 h)
        for (i in 0 until 1_800) {
            tracker.addAudioSamples(16_000, multiplier = 2)
        }
        assertTrue(tracker.isLimitReached(handsFreeMode = true))
        assertEquals(0L, tracker.getRemainingSeconds(handsFreeMode = true))
    }
}
