package com.limelight.binding.input.touchpad

import org.junit.Assert.assertEquals
import org.junit.Test

class HardwareTouchpadScrollTest {
    @Test
    fun `normalizes delta by device range`() {
        assertEquals(100, HardwareTouchpadScroll.normalizedUnits(100f, 1000f))
        assertEquals(-50, HardwareTouchpadScroll.normalizedUnits(-50f, 1000f))
    }

    @Test
    fun `zero range yields zero`() {
        assertEquals(0, HardwareTouchpadScroll.normalizedUnits(100f, 0f))
    }

    @Test
    fun `clamps to short range`() {
        assertEquals(Short.MAX_VALUE.toInt(), HardwareTouchpadScroll.normalizedUnits(1_000_000f, 1f))
        assertEquals(Short.MIN_VALUE.toInt(), HardwareTouchpadScroll.normalizedUnits(-1_000_000f, 1f))
    }
}
