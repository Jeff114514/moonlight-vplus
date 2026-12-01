package com.limelight.gamemenu

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalCursorOptionTest {
    @Test
    fun `shown in touchscreen trackpad mode`() {
        assertTrue(shouldShowLocalCursorOption(true, false, false))
    }

    @Test
    fun `shown in direct touch when hardware touchpad exists`() {
        assertTrue(shouldShowLocalCursorOption(false, false, true))
    }

    @Test
    fun `shown when already enabled so it can be disabled`() {
        assertTrue(shouldShowLocalCursorOption(false, true, false))
    }

    @Test
    fun `hidden when no touchpad and not enabled`() {
        assertFalse(shouldShowLocalCursorOption(false, false, false))
    }
}
