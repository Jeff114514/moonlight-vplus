package com.limelight.binding.input.touchpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchpadAccelerationTest {
    @Test
    fun `slow movement is attenuated`() {
        val out = TouchpadAcceleration.scale(2f, 0f, 0.02f)

        assertEquals(2f * 0.275f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.001f)
    }

    @Test
    fun `medium speed follows measured curve`() {
        val out = TouchpadAcceleration.scale(24.5f, 0f, 0.01f)

        assertEquals(24.5f * 0.39f, out[0], 0.001f)
    }

    @Test
    fun `high speed saturates below one`() {
        assertEquals(0.92f, TouchpadAcceleration.factorFor(10_000f), 0.001f)
        assertTrue(TouchpadAcceleration.factorFor(100_000f) <= 1.0f)
    }

    @Test
    fun `zero movement stays zero`() {
        val out = TouchpadAcceleration.scale(0f, 0f, 0.01f)

        assertEquals(0f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.001f)
    }

    @Test
    fun `tiny dt is clamped to the minimum`() {
        val out = TouchpadAcceleration.scale(10f, 0f, 0.0001f)

        assertTrue(out[0] > 3.9f)
        assertTrue(out[0] < 4.3f)
    }

    @Test
    fun `large dt is clamped to the maximum`() {
        val out = TouchpadAcceleration.scale(10f, 0f, 1.0f)

        assertEquals(10f * 0.275f, out[0], 0.001f)
    }

    @Test
    fun `direction is preserved`() {
        val out = TouchpadAcceleration.scale(-20f, 7f, 0.01f)

        assertTrue(out[0] < 0f)
        assertTrue(out[1] > 0f)
    }

    @Test
    fun `gain is monotonically non-decreasing`() {
        var previous = 0f
        for (speed in 0..20_000 step 50) {
            val factor = TouchpadAcceleration.factorFor(speed.toFloat())
            assertTrue("speed=$speed factor=$factor previous=$previous", factor >= previous - 0.0001f)
            previous = factor
        }
    }
}
