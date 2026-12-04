package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Test

class BackoffScheduleTest {

    @Test
    fun `follows exponential schedule capped at 30s and resets cleanly`() {
        val backoff = BackoffSchedule()

        assertEquals(1_000L, backoff.nextDelayMs())
        assertEquals(2_000L, backoff.nextDelayMs())
        assertEquals(4_000L, backoff.nextDelayMs())
        assertEquals(8_000L, backoff.nextDelayMs())
        assertEquals(16_000L, backoff.nextDelayMs())
        assertEquals(30_000L, backoff.nextDelayMs())
        assertEquals(30_000L, backoff.nextDelayMs())

        backoff.reset()
        assertEquals(0, backoff.currentAttempt())
        assertEquals(1_000L, backoff.nextDelayMs())
    }
}
