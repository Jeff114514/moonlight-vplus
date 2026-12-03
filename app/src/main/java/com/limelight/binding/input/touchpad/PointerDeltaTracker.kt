package com.limelight.binding.input.touchpad

import kotlin.math.abs

/**
 * Converts absolute pointer positions into per-sample movement.
 *
 * The system pointer path sends the post-acceleration pointer position to the
 * host. Reusing the same positions for the local cursor keeps both paths on the
 * exact same acceleration curve instead of approximating it with a linear gain.
 */
internal class PointerDeltaTracker(
    private val maxJump: Float = DEFAULT_MAX_JUMP
) {
    private var lastX = 0f
    private var lastY = 0f
    private var hasBaseline = false

    fun reset() {
        hasBaseline = false
    }

    fun reset(x: Float, y: Float) {
        lastX = x
        lastY = y
        hasBaseline = true
    }

    /**
     * Returns the movement since the previous sample. The first sample only
     * establishes a baseline and returns null. A jump beyond [maxJump] is a
     * pointer warp rather than physical motion, so it is suppressed and the
     * new position becomes the baseline.
     */
    fun update(x: Float, y: Float): Pair<Float, Float>? {
        if (!hasBaseline) {
            reset(x, y)
            return null
        }

        val deltaX = x - lastX
        val deltaY = y - lastY
        reset(x, y)

        if (abs(deltaX) > maxJump || abs(deltaY) > maxJump) {
            return null
        }
        return deltaX to deltaY
    }

    companion object {
        const val DEFAULT_MAX_JUMP = 512f
    }
}
