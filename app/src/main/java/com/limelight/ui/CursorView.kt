package com.limelight.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.limelight.R

/** Maps a cursor position in this view's local space to window space. */
internal fun cursorLocalToWindow(
    localX: Float,
    localY: Float,
    viewOriginX: Float,
    viewOriginY: Float,
    scaleX: Float,
    scaleY: Float,
    out: FloatArray
) {
    out[0] = viewOriginX + localX * scaleX
    out[1] = viewOriginY + localY * scaleY
}

class CursorView : View {

    // 网络接收到的光标
    private var cursorBitmap: Bitmap? = null
    private var pivotX = 0f
    private var pivotY = 0f

    // === 兜底方案 (默认光标) ===
    private var defaultCursorBitmap: Bitmap? = null
    private var defaultPivotX = 0f
    private var defaultPivotY = 0f

    // 状态
    private var cursorX = -100f
    private var cursorY = -100f
    private var inputWantsCursor = false
    private var hostCursorVisible = false
    private var surfaceCursor: SurfaceCursorOverlay? = null
    private var surfaceCursorActive = false
    private var lastSurfaceCursorAttempt = 0L
    private val paint = Paint()

    constructor(context: Context) : super(context) {
        init(context)
    }

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs) {
        init(context)
    }

    private fun init(context: Context) {
        elevation = 100f
        setWillNotDraw(false)

        // === 加载本地 SVG 作为兜底 ===
        val vectorDrawable = ContextCompat.getDrawable(context, R.drawable.arrow)
        if (vectorDrawable != null) {
            // 将 VectorDrawable 转为 Bitmap
            defaultCursorBitmap = Bitmap.createBitmap(DEFAULT_SIZE, DEFAULT_SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(defaultCursorBitmap!!)
            vectorDrawable.setBounds(0, 0, DEFAULT_SIZE, DEFAULT_SIZE)
            vectorDrawable.draw(canvas)

            // 设置默认热点 (箭头尖端: 6/24, 3/24)
            defaultPivotX = DEFAULT_SIZE * (6f / 24f)
            defaultPivotY = DEFAULT_SIZE * (3f / 24f)
        }
    }

    /**
     * 设置网络光标 (收到 UDP 包时调用)
     */
    fun setCursorBitmap(bitmap: Bitmap?, hotX: Int, hotY: Int) {
        if (cursorBitmap === bitmap && pivotX == hotX.toFloat() && pivotY == hotY.toFloat()) {
            return
        }
        this.cursorBitmap = bitmap
        this.pivotX = hotX.toFloat()
        this.pivotY = hotY.toFloat()

        if (syncSurfaceCursor()) {
            return
        }

        val width = bitmap?.width ?: 1
        val height = bitmap?.height ?: 1
        invalidate(
            (cursorX - width - 4).toInt().coerceAtLeast(0),
            (cursorY - height - 4).toInt().coerceAtLeast(0),
            (cursorX + width + 4).toInt().coerceAtMost(this.width),
            (cursorY + height + 4).toInt().coerceAtMost(this.height)
        )
    }

    /**
     * 重置为默认光标 (断连或初始化时调用)
     */
    fun resetToDefault() {
        this.cursorBitmap = null // 清空网络图片，触发 onDraw 里的回退逻辑
        if (!syncSurfaceCursor()) {
            invalidate()
        }
    }

    fun updateCursorPosition(x: Float, y: Float) {
        val oldX = cursorX
        val oldY = cursorY
        this.cursorX = x
        this.cursorY = y

        val overlay = surfaceCursor
        if (overlay != null && surfaceCursorActive) {
            overlay.moveTo(x - effectiveHotspotX(), y - effectiveHotspotY())
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastSurfaceCursorAttempt >= SURFACE_CURSOR_RETRY_MS) {
                lastSurfaceCursorAttempt = now
                if (syncSurfaceCursor()) {
                    return
                }
            }
        }

        // The overlay spans the whole stream; invalidating only the union of
        // the old and new cursor rectangles avoids redrawing a full-screen
        // transparent layer for every touchpad sample.
        val bitmap = cursorBitmap ?: defaultCursorBitmap
        val width = bitmap?.width ?: 1
        val height = bitmap?.height ?: 1
        val pad = 4f
        val left = minOf(oldX, x) - width - pad
        val top = minOf(oldY, y) - height - pad
        val right = maxOf(oldX, x) + width + pad
        val bottom = maxOf(oldY, y) + height + pad
        invalidate(
            left.toInt().coerceAtLeast(0),
            top.toInt().coerceAtLeast(0),
            right.toInt().coerceAtMost(this.width),
            bottom.toInt().coerceAtMost(this.height)
        )
    }

    fun show() {
        inputWantsCursor = true
        updateVisibility()
    }

    fun hide() {
        inputWantsCursor = false
        updateVisibility()
    }

    fun setHostCursorVisible(visible: Boolean) {
        hostCursorVisible = visible
        updateVisibility()
        if (!surfaceCursorActive) {
            invalidate()
        }
    }

    private fun updateVisibility() {
        val target = inputWantsCursor && hostCursorVisible
        val overlay = surfaceCursor
        if (overlay != null && surfaceCursorActive) {
            overlay.setVisible(target)
            if (visibility != GONE) {
                visibility = GONE
            }
            return
        }
        val targetVisibility = if (target) VISIBLE else GONE
        if (visibility != targetVisibility) {
            visibility = targetVisibility
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (surfaceCursorActive) return
        if (!inputWantsCursor || !hostCursorVisible) return

        val bmpToDraw: Bitmap?
        val pX: Float
        val pY: Float

        // === 核心逻辑：优先用网络图，没有就用兜底图 ===
        if (cursorBitmap != null) {
            bmpToDraw = cursorBitmap
            pX = pivotX
            pY = pivotY
        } else {
            // 兜底方案
            bmpToDraw = defaultCursorBitmap
            pX = defaultPivotX
            pY = defaultPivotY
        }

        if (bmpToDraw != null) {
            val left = cursorX - pX
            val top = cursorY - pY
            canvas.drawBitmap(bmpToDraw, left, top, paint)
        }
    }

    override fun onDetachedFromWindow() {
        surfaceCursor?.release()
        surfaceCursor = null
        surfaceCursorActive = false
        lastSurfaceCursorAttempt = 0L
        super.onDetachedFromWindow()
    }

    private fun effectiveHotspotX(): Float = if (cursorBitmap != null) pivotX else defaultPivotX

    private fun effectiveHotspotY(): Float = if (cursorBitmap != null) pivotY else defaultPivotY

    /**
     * Pushes the current bitmap and position into the SurfaceFlinger layer.
     * Returns false when the layer is unavailable, so callers fall back to
     * drawing through the view hierarchy.
     */
    private fun syncSurfaceCursor(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        var overlay = surfaceCursor
        if (overlay == null) {
            overlay = SurfaceCursorOverlay(this)
            if (!overlay.createIfNeeded()) {
                return false
            }
            surfaceCursor = overlay
            surfaceCursorActive = true
            overlay.moveTo(cursorX - effectiveHotspotX(), cursorY - effectiveHotspotY())
        } else if (!surfaceCursorActive) {
            if (!overlay.createIfNeeded()) return false
            surfaceCursorActive = true
        }

        val bitmap = cursorBitmap ?: defaultCursorBitmap ?: return false
        overlay.setBitmap(bitmap)
        overlay.moveTo(cursorX - effectiveHotspotX(), cursorY - effectiveHotspotY())
        overlay.setVisible(inputWantsCursor && hostCursorVisible)
        if (visibility != GONE) {
            visibility = GONE
        }
        return true
    }

    companion object {
        // 默认光标大小 (像素)
        private const val DEFAULT_SIZE = 24

        // Retry attaching the SurfaceFlinger layer while the window is coming up.
        private const val SURFACE_CURSOR_RETRY_MS = 500L
    }
}
