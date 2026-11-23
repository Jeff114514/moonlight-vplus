package com.limelight.binding.input.touchpad

import kotlin.math.roundToInt

/** Converts raw touchpad surface movement into device-range-independent scroll units. */
internal object HardwareTouchpadScroll {
    // TouchpadScrollScaler already multiplies by 5; 200 keeps a full-surface
    // two-finger swipe near a handful of wheel notches at the default speed.
    const val SURFACE_UNITS = 200f

    fun normalizedUnits(delta: Float, rangeSize: Float): Int {
        if (rangeSize <= 0f || delta == 0f) {
            return 0
        }
        return (delta / rangeSize * SURFACE_UNITS).roundToInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
    }
}
