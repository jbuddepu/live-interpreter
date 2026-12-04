package com.example.interpreter.translation

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
}

data class ReconnectMetrics(
    val state: ConnectionState,
    val reconnectCount: Int,
    val lastRecoveryMs: Long?,
)

/**
 * Tracks network/recognizer connection transitions, backoff attempts,
 * reconnect count, and time-to-recover in milliseconds.
 */
class ReconnectStateMachine(
    private val backoff: BackoffSchedule = BackoffSchedule(),
) {
    private var state: ConnectionState = ConnectionState.DISCONNECTED
    private var disconnectStartMs: Long? = null
    private var reconnectCount: Int = 0
    private var lastRecoveryMs: Long? = null

    fun onConnecting(nowMs: Long = System.currentTimeMillis()): ReconnectMetrics {
        if (state == ConnectionState.RECONNECTING && disconnectStartMs == null) {
            disconnectStartMs = nowMs
        } else if (state != ConnectionState.RECONNECTING) {
            state = ConnectionState.CONNECTING
        }
        return snapshot()
    }

    fun onConnected(nowMs: Long = System.currentTimeMillis()): ReconnectMetrics {
        val start = disconnectStartMs
        if (state == ConnectionState.RECONNECTING && start != null) {
            lastRecoveryMs = (nowMs - start).coerceAtLeast(0L)
            reconnectCount++
        }
        disconnectStartMs = null
        backoff.reset()
        state = ConnectionState.CONNECTED
        return snapshot()
    }

    /**
     * Marks connection lost and returns the next backoff delay in ms.
     */
    fun onConnectionLost(nowMs: Long = System.currentTimeMillis()): Pair<Long, ReconnectMetrics> {
        if (state != ConnectionState.RECONNECTING) {
            disconnectStartMs = nowMs
            state = ConnectionState.RECONNECTING
        }
        val delayMs = backoff.nextDelayMs()
        return delayMs to snapshot()
    }

    fun onStopped(): ReconnectMetrics {
        disconnectStartMs = null
        backoff.reset()
        state = ConnectionState.DISCONNECTED
        return snapshot()
    }

    fun snapshot(): ReconnectMetrics {
        return ReconnectMetrics(
            state = state,
            reconnectCount = reconnectCount,
            lastRecoveryMs = lastRecoveryMs,
        )
    }

    fun resetSessionCounters() {
        disconnectStartMs = null
        reconnectCount = 0
        lastRecoveryMs = null
        backoff.reset()
        state = ConnectionState.DISCONNECTED
    }
}
