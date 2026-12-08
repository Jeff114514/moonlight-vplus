package com.limelight

import com.limelight.ui.cursorLocalToWindow
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class CursorOverlayGeometryTest {
    private fun map(
        localX: Float,
        localY: Float,
        viewOriginX: Float,
        viewOriginY: Float,
        scaleX: Float = 1f,
        scaleY: Float = 1f
    ): FloatArray {
        val out = FloatArray(2)
        cursorLocalToWindow(localX, localY, viewOriginX, viewOriginY, scaleX, scaleY, out)
        return out
    }

    @Test
    fun addsViewOriginWhenStreamIsLetterboxed() {
        assertArrayEquals(floatArrayOf(180f, 90f), map(100f, 50f, 80f, 40f), 0.0001f)
    }

    @Test
    fun appliesViewScaleAroundTheViewOrigin() {
        assertArrayEquals(floatArrayOf(280f, 140f), map(100f, 50f, 80f, 40f, 2f, 2f), 0.0001f)
    }

    @Test
    fun keepsFullscreenPositionsUnchanged() {
        assertArrayEquals(floatArrayOf(100f, 50f), map(100f, 50f, 0f, 0f), 0.0001f)
    }
}
