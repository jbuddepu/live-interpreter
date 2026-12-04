package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedControllerTest {

    @Test
    fun `ramps speed up when backlog exceeds 3s and returns to user speed below 1s`() {
        val controller = PlaybackSpeedController()
        controller.setUserSpeed(1.0f)

        // Normal backlog -> stays at 1.0x
        assertEquals(1.0f, controller.updateForBacklog(500L), 0.001f)

        // Backlog > 3000 ms -> gradual ramp up to 1.5x cap
        assertEquals(1.1f, controller.updateForBacklog(3_500L), 0.001f)
        assertEquals(1.2f, controller.updateForBacklog(3_600L), 0.001f)
        assertEquals(1.3f, controller.updateForBacklog(3_700L), 0.001f)
        assertEquals(1.4f, controller.updateForBacklog(3_800L), 0.001f)
        assertEquals(1.5f, controller.updateForBacklog(3_900L), 0.001f)
        assertEquals(1.5f, controller.updateForBacklog(4_000L), 0.001f)

        // Hysteresis zone (1s..3s) -> holds current speed
        assertEquals(1.5f, controller.updateForBacklog(1_800L), 0.001f)

        // Backlog < 1000 ms -> steps back down to 1.0x
        assertEquals(1.4f, controller.updateForBacklog(800L), 0.001f)
        assertEquals(1.3f, controller.updateForBacklog(700L), 0.001f)
        assertEquals(1.2f, controller.updateForBacklog(600L), 0.001f)
        assertEquals(1.1f, controller.updateForBacklog(500L), 0.001f)
        assertEquals(1.0f, controller.updateForBacklog(400L), 0.001f)
        assertEquals(1.0f, controller.updateForBacklog(200L), 0.001f)
    }
}
