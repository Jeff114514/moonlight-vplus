package com.limelight.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.os.Build
import android.view.Surface
import android.view.SurfaceControl
import android.view.View
import androidx.annotation.RequiresApi

/**
 * Cursor layer composited directly by SurfaceFlinger.
 *
 * Moving a HWUI view needs a traversal plus a RenderThread sync before the
 * frame can be queued, which regularly misses the 120 Hz deadline and adds a
 * whole vsync of cursor latency. A dedicated child layer only needs a
 * SurfaceControl transaction per sample, so the cursor can land on the next
 * composition just like the system pointer.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal class SurfaceCursorOverlay(private val anchor: View) {
    private var layer: SurfaceControl? = null
    private var surface: Surface? = null
    private var transaction: SurfaceControl.Transaction? = null
    private var visible = false
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val location = IntArray(2)
    private val windowPosition = FloatArray(2)

    fun createIfNeeded(): Boolean {
        if (layer != null) return true
        if (!anchor.isAttachedToWindow) return false
        return try {
            val parent = anchor.rootSurfaceControl ?: return false
            val sc = SurfaceControl.Builder()
                .setName("local-cursor")
                .setFormat(PixelFormat.TRANSLUCENT)
                .setBufferSize(MAX_SIZE, MAX_SIZE)
                .build()
            // Assign early so a failure below can still release the layer.
            layer = sc
            val reparent = parent.buildReparentTransaction(sc)
                ?: throw IllegalStateException("cursor reparent transaction unavailable")
            reparent.apply()
            surface = Surface(sc)
            val tx = SurfaceControl.Transaction()
            tx.setLayer(sc, TOP_LAYER)
            tx.setVisibility(sc, false)
            tx.apply()
            transaction = tx
            true
        } catch (_: Exception) {
            release()
            false
        }
    }

    fun setBitmap(bitmap: Bitmap) {
        if (!createIfNeeded()) return
        val target = surface ?: return
        try {
            val canvas = target.lockCanvas(null)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
            target.unlockCanvasAndPost(canvas)
        } catch (_: Exception) {
        }
    }

    fun moveTo(x: Float, y: Float) {
        val sc = layer ?: return
        val tx = transaction ?: return
        try {
            // The layer is parented to the window root, but x/y are local to the
            // cursor view. Account for its letterbox offset and pan/zoom scale.
            anchor.getLocationInWindow(location)
            cursorLocalToWindow(
                x, y,
                location[0].toFloat(), location[1].toFloat(),
                anchor.scaleX, anchor.scaleY,
                windowPosition
            )
            tx.setPosition(sc, windowPosition[0], windowPosition[1])
            tx.apply()
        } catch (_: Exception) {
        }
    }

    fun setVisible(visible: Boolean) {
        if (this.visible == visible) return
        this.visible = visible
        val sc = layer ?: return
        val tx = transaction ?: return
        try {
            tx.setVisibility(sc, visible)
            tx.apply()
        } catch (_: Exception) {
        }
    }

    fun release() {
        val sc = layer
        layer = null
        transaction = null
        try {
            surface?.release()
        } catch (_: Exception) {
        }
        surface = null
        if (sc != null) {
            try {
                SurfaceControl.Transaction().reparent(sc, null).apply()
            } catch (_: Exception) {
            }
            try {
                sc.release()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val MAX_SIZE = 512
        const val TOP_LAYER = 1_000_000
    }
}
