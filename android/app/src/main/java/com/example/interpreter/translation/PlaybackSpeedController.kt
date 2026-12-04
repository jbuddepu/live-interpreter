package com.example.interpreter.translation

import kotlin.math.roundToInt

/**
 * Pure Kotlin playback speed controller.
 * Keeps user's preferred speed (0.8x..1.5x) unless backlog > 3000 ms,
 * in which case it ramps up in +0.1x steps up to 1.5x, returning to user speed
 * once backlog drops below 1000 ms.
 */
class PlaybackSpeedController(
    private val minSpeed: Float = 0.8f,
    private val maxSpeed: Float = 1.5f,
    private val highBacklogMs: Long = 3_000L,
    private val lowBacklogMs: Long = 1_000L,
    private val stepSize: Float = 0.1f,
) {
    private var userSpeed: Float = 1.0f
    private var currentSpeed: Float = 1.0f

    fun setUserSpeed(speed: Float): Float {
        userSpeed = speed.coerceIn(minSpeed, maxSpeed)
        if (currentSpeed < userSpeed) {
            currentSpeed = userSpeed
        }
        return currentSpeed
    }

    fun getUserSpeed(): Float = userSpeed

    fun getCurrentSpeed(): Float = currentSpeed

    fun resetToUserSpeed(): Float {
        currentSpeed = userSpeed
        return currentSpeed
    }

    /**
     * Evaluates current [queueDepthMs] and returns the target playback speed.
     */
    fun updateForBacklog(queueDepthMs: Long): Float {
        currentSpeed = when {
            queueDepthMs > highBacklogMs -> {
                roundToTenth((currentSpeed + stepSize).coerceAtMost(maxSpeed))
            }
            queueDepthMs < lowBacklogMs -> {
                if (currentSpeed > userSpeed) {
                    roundToTenth((currentSpeed - stepSize).coerceAtLeast(userSpeed))
                } else {
                    userSpeed
                }
            }
            else -> currentSpeed
        }
        return currentSpeed
    }

    private fun roundToTenth(value: Float): Float {
        return (value * 10f).roundToInt() / 10f
    }
}
