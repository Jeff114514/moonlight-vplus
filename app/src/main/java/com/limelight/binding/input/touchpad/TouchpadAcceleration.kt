package com.limelight.binding.input.touchpad

import kotlin.math.hypot

/**
 * Pointer response curve measured by aligning kernel touchpad events with the
 * system pointer's accelerated output.
 *
 * The vendor capture stream (0x20004) is already a fast delta: about 1.44 px
 * per raw touchpad unit, while the system pointer outputs only 0.40–1.35 px
 * per unit. The local cursor therefore has to attenuate slow movement (~0.27x)
 * and approach the vendor delta at high speed (~0.9x), not add acceleration on
 * top of it.
 */
internal object TouchpadAcceleration {
    // Input speed in vendor delta pixels per second, output gain relative to
    // the vendor delta. Binned from the measured system/vendor ratio.
    private val speeds = floatArrayOf(
        0f, 1300f, 1750f, 2450f, 4080f, 5550f, 7460f, 9000f
    )
    private val factors = floatArrayOf(
        0.275f, 0.275f, 0.31f, 0.39f, 0.42f, 0.65f, 0.88f, 0.92f
    )

    private const val MIN_DT_SECONDS = 0.003f
    private const val MAX_DT_SECONDS = 0.050f

    fun scale(deltaX: Float, deltaY: Float, dtSeconds: Float): FloatArray {
        val distance = hypot(deltaX, deltaY)
        if (distance < 0.0001f) {
            return floatArrayOf(0f, 0f)
        }
        val dt = dtSeconds.coerceIn(MIN_DT_SECONDS, MAX_DT_SECONDS)
        val factor = factorFor(distance / dt)
        return floatArrayOf(deltaX * factor, deltaY * factor)
    }

    internal fun factorFor(speed: Float): Float {
        if (speed <= speeds.first()) return factors.first()
        if (speed >= speeds.last()) return factors.last()
        for (i in 1 until speeds.size) {
            if (speed <= speeds[i]) {
                val span = speeds[i] - speeds[i - 1]
                val t = if (span <= 0f) 0f else (speed - speeds[i - 1]) / span
                return factors[i - 1] + t * (factors[i] - factors[i - 1])
            }
        }
        return factors.last()
    }
}
