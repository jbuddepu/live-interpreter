package com.example.interpreter.translation

/**
 * Exponential backoff schedule: 1s, 2s, 4s, 8s, 16s, capped at 30s.
 */
class BackoffSchedule(
    private val initialMs: Long = 1_000L,
    private val maxMs: Long = 30_000L,
) {
    private var attempt = 0

    fun nextDelayMs(): Long {
        val shift = attempt.coerceAtMost(10)
        val delay = (initialMs shl shift).coerceAtMost(maxMs)
        attempt++
        return delay
    }

    fun reset() {
        attempt = 0
    }

    fun currentAttempt(): Int = attempt
}
