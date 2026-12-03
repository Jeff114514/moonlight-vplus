package com.limelight.binding.input.touchpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PointerDeltaTrackerTest {
    @Test
    fun `first sample establishes baseline without movement`() {
        val tracker = PointerDeltaTracker()

        assertNull(tracker.update(100f, 200f))
    }

    @Test
    fun `returns movement between consecutive samples`() {
        val tracker = PointerDeltaTracker()
        tracker.update(100f, 200f)

        val delta = tracker.update(112f, 195f)!!

        assertEquals(12f, delta.first, 0.001f)
        assertEquals(-5f, delta.second, 0.001f)
    }

    @Test
    fun `movement accumulates across samples`() {
        val tracker = PointerDeltaTracker(maxJump = 100f)
        tracker.update(10f, 10f)
        tracker.update(12f, 11f)

        val delta = tracker.update(15f, 13f)!!

        assertEquals(3f, delta.first, 0.001f)
        assertEquals(2f, delta.second, 0.001f)
    }

    @Test
    fun `reset drops the baseline`() {
        val tracker = PointerDeltaTracker()
        tracker.update(100f, 200f)

        tracker.reset()

        assertNull(tracker.update(300f, 400f))
    }

    @Test
    fun `reset with position seeds a new baseline`() {
        val tracker = PointerDeltaTracker()
        tracker.update(100f, 200f)

        tracker.reset(300f, 400f)

        val delta = tracker.update(305f, 402f)!!
        assertEquals(5f, delta.first, 0.001f)
        assertEquals(2f, delta.second, 0.001f)
    }

    @Test
    fun `jump beyond limit is suppressed and re-baselines`() {
        val tracker = PointerDeltaTracker(maxJump = 50f)
        tracker.update(0f, 0f)

        assertNull(tracker.update(500f, 0f))

        val delta = tracker.update(505f, 0f)!!
        assertEquals(5f, delta.first, 0.001f)
    }

    @Test
    fun `movement exactly at limit is kept`() {
        val tracker = PointerDeltaTracker(maxJump = 50f)
        tracker.update(0f, 0f)

        val delta = tracker.update(50f, -50f)!!

        assertEquals(50f, delta.first, 0.001f)
        assertEquals(-50f, delta.second, 0.001f)
    }
}
