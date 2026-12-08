package com.limelight.binding.input.touchpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareTouchpadMotionClassifierTest {
    @Test
    fun `one finger move below tap slop emits nothing`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 0f, 0f)
        val out = gesture.move(10, 1, 10f, 0f)
        assertEquals(0f, out.moveX)
        assertEquals(0f, out.moveY)
    }

    @Test
    fun `one finger move past tap slop emits accumulated then incremental`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 0f, 0f)
        gesture.move(10, 1, 10f, 0f)
        val first = gesture.move(20, 1, 30f, 0f)
        assertEquals(30f, first.moveX)
        assertEquals(0f, first.moveY)
        val second = gesture.move(30, 1, 40f, 0f)
        assertEquals(10f, second.moveX)
    }

    @Test
    fun `one finger tap emits left click`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 10f, 10f)
        val out = gesture.up(100, 11f, 11f)
        assertTrue(out.leftClick)
        assertFalse(out.rightClick)
    }

    @Test
    fun `tap after movement emits no click`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 0f, 0f)
        gesture.move(20, 1, 30f, 0f)
        val out = gesture.up(100, 30f, 0f)
        assertFalse(out.leftClick)
    }

    @Test
    fun `two finger move emits scroll not move`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 10f, 10f)
        gesture.pointerDown(10, 50f, 50f)
        gesture.move(20, 2, 50f, 60f)
        val out = gesture.move(30, 2, 50f, 75f)
        assertEquals(0f, out.moveX)
        assertEquals(0f, out.moveY)
        assertEquals(15f, out.scrollY)
        val next = gesture.move(40, 2, 50f, 85f)
        assertEquals(10f, next.scrollY)
    }

    @Test
    fun `two finger tap emits right click`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 10f, 10f)
        gesture.pointerDown(20, 20f, 20f)
        gesture.pointerUp(80, 20f, 20f)
        val out = gesture.up(100, 20f, 20f)
        assertTrue(out.rightClick)
        assertFalse(out.leftClick)
    }

    @Test
    fun `two finger tap with separated fingers emits right click`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 10f, 10f)
        gesture.pointerDown(20, 70f, 70f)
        // ACTION_POINTER_UP reports the average of the remaining pointers.
        gesture.pointerUp(80, 10f, 10f)
        val out = gesture.up(100, 10f, 10f)
        assertTrue(out.rightClick)
        assertFalse(out.leftClick)
    }

    @Test
    fun `two finger scroll then one finger move resumes cursor`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 0f, 0f)
        gesture.pointerDown(10, 50f, 50f)
        gesture.move(20, 2, 50f, 70f)
        gesture.move(30, 2, 50f, 90f)
        // Second finger lifts; ACTION_POINTER_UP reports the remaining pointer.
        gesture.pointerUp(40, 0f, 0f)
        gesture.move(50, 1, 10f, 0f)
        val out = gesture.move(60, 1, 40f, 0f)
        assertEquals(30f, out.moveX)
        assertEquals(0f, out.moveY)
    }

    @Test
    fun `two finger scroll then one finger lift does not click`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 0f, 0f)
        gesture.pointerDown(10, 50f, 50f)
        gesture.move(20, 2, 50f, 70f)
        gesture.pointerUp(30, 0f, 0f)
        gesture.move(40, 1, 10f, 0f)
        val out = gesture.up(50, 10f, 0f)
        assertFalse(out.leftClick)
        assertFalse(out.rightClick)
    }

    @Test
    fun `cancel clears pending click`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 10f, 10f)
        gesture.cancel()
        val out = gesture.up(100, 10f, 10f)
        assertFalse(out.leftClick)
        assertFalse(out.rightClick)
    }

    @Test
    fun `slow tap times out`() {
        val gesture = HardwareTouchpadMotionClassifier()
        gesture.down(0, 10f, 10f)
        val out = gesture.up(400, 10f, 10f)
        assertFalse(out.leftClick)
    }
}
