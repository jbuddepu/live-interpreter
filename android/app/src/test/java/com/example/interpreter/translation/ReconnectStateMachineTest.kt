package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReconnectStateMachineTest {

    @Test
    fun `tracks disconnect recovery time and reconnect count`() {
        val sm = ReconnectStateMachine()

        assertEquals(ConnectionState.DISCONNECTED, sm.snapshot().state)
        sm.onConnecting(1_000L)
        sm.onConnected(1_500L)
        assertEquals(ConnectionState.CONNECTED, sm.snapshot().state)
        assertEquals(0, sm.snapshot().reconnectCount)
        assertNull(sm.snapshot().lastRecoveryMs)

        // Network drops at t=10_000
        val (delay1, m1) = sm.onConnectionLost(10_000L)
        assertEquals(1_000L, delay1)
        assertEquals(ConnectionState.RECONNECTING, m1.state)

        // Second retry at t=11_000 keeps original disconnectStartMs=10_000
        val (delay2, _) = sm.onConnectionLost(11_000L)
        assertEquals(2_000L, delay2)

        // Recovers at t=13_200 -> recoveryMs = 3_200, reconnectCount = 1
        val recovered = sm.onConnected(13_200L)
        assertEquals(ConnectionState.CONNECTED, recovered.state)
        assertEquals(1, recovered.reconnectCount)
        assertEquals(3_200L, recovered.lastRecoveryMs)

        // Next drop starts backoff fresh at 1_000ms
        val (delayAfterReset, _) = sm.onConnectionLost(20_000L)
        assertEquals(1_000L, delayAfterReset)
    }
}
