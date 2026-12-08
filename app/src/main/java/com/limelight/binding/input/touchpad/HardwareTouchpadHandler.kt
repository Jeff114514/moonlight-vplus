package com.limelight.binding.input.touchpad

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import com.limelight.Game
import com.limelight.binding.input.touch.TouchpadScrollScaler
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.input.MouseButtonPacket
import kotlin.math.roundToInt

/**
 * Routes a hardware tablet touchpad through the low-latency local cursor and
 * client-side two-finger scrolling. It is independent of the screen touch mode.
 */
internal class HardwareTouchpadHandler(
    private val game: Game,
    private val gesture: HardwareTouchpadMotionClassifier = HardwareTouchpadMotionClassifier()
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activePointerIds = LinkedHashSet<Int>()
    private val scrollScalerX = TouchpadScrollScaler()
    private val scrollScalerY = TouchpadScrollScaler()
    private val pointerDeltaTracker = PointerDeltaTracker()
    private val pressedButtons = LinkedHashSet<Byte>()
    private val pendingTapUps = HashMap<Byte, Runnable>()

    private var remainderX = 0f
    private var remainderY = 0f
    private var lastButtonState = 0
    private var physicalButtonUsed = false
    private var hardwareTouchpadReported = false
    private var contactActive = false
    private var lastMoveEventTime = 0L
    private var lastAverageX = 0f
    private var lastAverageY = 0f

    fun handleMotionEvent(event: MotionEvent, conn: NvConnection?): Boolean {
        if (!NonRootTouchpadHandler.isHardwareTouchpadEvent(event)) {
            return false
        }

        if (!hardwareTouchpadReported) {
            hardwareTouchpadReported = true
            game.cursorServiceManager.setHardwareTouchpadPresent(true)
        }

        if (conn == null) {
            cancel(null)
            return true
        }

        if (!game.inputCaptureProvider.isCapturingEnabled()) {
            cancel(conn)
            return true
        }

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            physicalButtonUsed = false
        }
        syncButtonState(event, conn)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerIds.clear()
                activePointerIds.add(event.getPointerId(event.actionIndex))
                contactActive = true
                resetGestureMotion()
                seedPointerBaseline(event)
                val (x, y) = averagePosition(event, -1)
                gesture.down(event.eventTime, x, y)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                activePointerIds.add(event.getPointerId(event.actionIndex))
                contactActive = true
                val (x, y) = averagePosition(event, -1)
                gesture.pointerDown(event.eventTime, x, y)
            }

            MotionEvent.ACTION_MOVE -> {
                if (!contactActive) {
                    // OEM touchpads also deliver plain movement without a
                    // preceding touch-down; the relative axes carry the delta.
                    sendMove(event, 0f, 0f, conn)
                    return true
                }
                syncActivePointers(event)
                val (x, y) = averagePosition(event, -1)
                val output = gesture.move(event.eventTime, event.pointerCount, x, y)
                val directMove = usesPointerAxes(event) ||
                    (event.source == NonRootTouchpadHandler.OEM_TOUCHPAD_SOURCE &&
                        event.pointerCount == 1)
                if (directMove) {
                    // Movement is driven by the per-sample delta (the system
                    // pointer behaves the same way), so the tap slop never
                    // delays or batches the first cursor motion.
                    sendMove(event, 0f, 0f, conn)
                } else {
                    applyOutput(event, output, conn)
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val liftedId = event.getPointerId(event.actionIndex)
                activePointerIds.remove(liftedId)
                val (x, y) = averagePosition(event, event.actionIndex)
                val output = gesture.pointerUp(event.eventTime, x, y)
                applyOutput(event, output, conn)
            }

            MotionEvent.ACTION_UP -> {
                val (x, y) = averagePosition(event, -1)
                val directMove = usesPointerAxes(event) ||
                    (event.source == NonRootTouchpadHandler.OEM_TOUCHPAD_SOURCE &&
                        event.pointerCount == 1)
                if (directMove) {
                    sendMove(event, 0f, 0f, conn)
                }
                val output = gesture.up(event.eventTime, x, y)
                applyOutput(event, output, conn)
                activePointerIds.clear()
                contactActive = false
                pointerDeltaTracker.reset()
                lastMoveEventTime = 0L
            }

            MotionEvent.ACTION_CANCEL -> {
                contactActive = false
                cancel(conn)
            }

            MotionEvent.ACTION_SCROLL -> sendDirectScroll(event, conn)

            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE -> Unit

            MotionEvent.ACTION_HOVER_ENTER -> seedPointerBaseline(event)

            MotionEvent.ACTION_HOVER_MOVE -> sendMove(event, 0f, 0f, conn)

            MotionEvent.ACTION_HOVER_EXIT -> {
                pointerDeltaTracker.reset()
                lastMoveEventTime = 0L
            }

            else -> return false
        }

        return true
    }

    /**
     * Native-pointer mode still needs client-side two-finger scrolling: the
     * hardware reports raw multi-touch, not wheel axes. Returns true when the
     * event was consumed for scrolling, false when the caller should keep
     * processing it (one-finger movement, buttons, tap).
     */
    fun handleScrollOnly(event: MotionEvent, conn: NvConnection?): Boolean {
        if (!NonRootTouchpadHandler.isHardwareTouchpadEvent(event)) {
            return false
        }
        if (conn == null) {
            cancel(null)
            return false
        }
        if (!game.inputCaptureProvider.isCapturingActive()) {
            cancel(conn)
            return false
        }

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerIds.clear()
                activePointerIds.add(event.getPointerId(event.actionIndex))
                resetGestureMotion()
                val (x, y) = averagePosition(event, -1)
                gesture.down(event.eventTime, x, y)
                false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                activePointerIds.add(event.getPointerId(event.actionIndex))
                val (x, y) = averagePosition(event, -1)
                gesture.pointerDown(event.eventTime, x, y)
                true
            }

            MotionEvent.ACTION_MOVE -> {
                syncActivePointers(event)
                val (x, y) = averagePosition(event, -1)
                val output = gesture.move(event.eventTime, event.pointerCount, x, y)
                if (output.scrollX != 0f || output.scrollY != 0f) {
                    sendScroll(event, output.scrollX, output.scrollY, conn)
                }
                event.pointerCount >= 2
            }

            MotionEvent.ACTION_POINTER_UP -> {
                activePointerIds.remove(event.getPointerId(event.actionIndex))
                val (x, y) = averagePosition(event, event.actionIndex)
                gesture.pointerUp(event.eventTime, x, y)
                event.pointerCount > 2
            }

            MotionEvent.ACTION_UP -> {
                val (x, y) = averagePosition(event, -1)
                gesture.up(event.eventTime, x, y)
                activePointerIds.clear()
                resetGestureMotion()
                false
            }

            MotionEvent.ACTION_CANCEL -> {
                cancel(conn)
                false
            }

            else -> false
        }
    }

    fun cancel(conn: NvConnection?) {
        gesture.cancel()
        contactActive = false
        activePointerIds.clear()
        pointerDeltaTracker.reset()
        lastMoveEventTime = 0L
        scrollScalerX.reset()
        scrollScalerY.reset()
        remainderX = 0f
        remainderY = 0f
        lastButtonState = 0
        physicalButtonUsed = false

        for (runnable in pendingTapUps.values) {
            mainHandler.removeCallbacks(runnable)
        }
        pendingTapUps.clear()

        if (conn != null) {
            for (button in pressedButtons.toList()) {
                releaseButton(conn, button)
            }
        }
        pressedButtons.clear()
    }

    private fun applyOutput(event: MotionEvent, output: HardwareTouchpadMotionClassifier.Output, conn: NvConnection) {
        if (output.scrollX != 0f || output.scrollY != 0f) {
            sendScroll(event, output.scrollX, output.scrollY, conn)
        }
        if (output.moveX != 0f || output.moveY != 0f) {
            sendMove(event, output.moveX, output.moveY, conn)
        }
        if ((output.leftClick || output.rightClick) && !physicalButtonUsed) {
            sendTapClick(conn, right = output.rightClick)
        }
    }

    private fun usesPointerAxes(event: MotionEvent): Boolean {
        return event.source == InputDevice.SOURCE_MOUSE && event.pointerCount == 1
    }

    private fun seedPointerBaseline(event: MotionEvent) {
        lastMoveEventTime = 0L
        if (usesPointerAxes(event) && (event.getX(0) != 0f || event.getY(0) != 0f)) {
            pointerDeltaTracker.reset(event.getX(0), event.getY(0))
        } else {
            pointerDeltaTracker.reset()
        }
    }

    private fun scrollAxisTotal(event: MotionEvent, axis: Int): Float {
        var total = event.getAxisValue(axis)
        for (i in 0 until event.historySize) {
            total += event.getHistoricalAxisValue(axis, i)
        }
        return total
    }

    private fun forwardScrollAxes(event: MotionEvent, conn: NvConnection) {
        val vertical = scrollAxisTotal(event, MotionEvent.AXIS_VSCROLL)
        if (vertical != 0f) {
            val units = (vertical * 120f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            if (units.toInt() != 0) {
                conn.sendMouseHighResScroll(units)
            }
        }
        val horizontal = scrollAxisTotal(event, MotionEvent.AXIS_HSCROLL)
        if (horizontal != 0f) {
            val units = (horizontal * 120f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            if (units.toInt() != 0) {
                conn.sendMouseHighResHScroll(units)
            }
        }
    }

    private fun sendMove(event: MotionEvent, gestureX: Float, gestureY: Float, conn: NvConnection) {
        val usePointerAxes = usesPointerAxes(event)
        val rawX: Float
        val rawY: Float
        if (usePointerAxes) {
            // AXIS_RELATIVE_* carries the same post-acceleration delta as the
            // system pointer position but keeps reporting after the pointer
            // clamps at a screen edge, so the local cursor inherits the system
            // curve and the full travel range.
            val relativeX = game.inputCaptureProvider.getRelativeAxisX(event)
            val relativeY = game.inputCaptureProvider.getRelativeAxisY(event)
            if (relativeX != 0f || relativeY != 0f) {
                rawX = relativeX
                rawY = relativeY
            } else {
                val delta = pointerDeltaTracker.update(event.getX(0), event.getY(0))
                rawX = delta?.first ?: 0f
                rawY = delta?.second ?: 0f
            }
            forwardScrollAxes(event, conn)
        } else {
            val relativeX = game.inputCaptureProvider.getRelativeAxisX(event)
            val relativeY = game.inputCaptureProvider.getRelativeAxisY(event)
            if (relativeX != 0f || relativeY != 0f) {
                rawX = relativeX
                rawY = relativeY
            } else {
                rawX = gestureX
                rawY = gestureY
            }
        }

        val accelerated = if (event.source == NonRootTouchpadHandler.OEM_TOUCHPAD_SOURCE) {
            // Capture suppresses the system pointer, so reproduce its measured
            // velocity curve on the raw vendor delta.
            val dtSeconds = if (lastMoveEventTime != 0L) {
                (event.eventTime - lastMoveEventTime).coerceAtLeast(0L) / 1000f
            } else {
                DEFAULT_MOVE_DT_SECONDS
            }
            lastMoveEventTime = event.eventTime
            TouchpadAcceleration.scale(rawX, rawY, dtSeconds)
        } else {
            floatArrayOf(rawX, rawY)
        }

        val (correctedX, correctedY) = game.prefConfig.mouseAxisCorrection.apply(
            accelerated[0],
            accelerated[1]
        )
        val speedPercent = game.prefConfig.hardwareTouchpadPointerSpeedPercent

        // The local cursor keeps sub-pixel precision: truncating every sample
        // to whole pixels makes slow swipes move in visible steps, while the
        // system pointer is continuous.
        val speedScale = speedPercent.coerceIn(
            com.limelight.preferences.PreferenceConfiguration.MIN_HARDWARE_TOUCHPAD_POINTER_SPEED,
            com.limelight.preferences.PreferenceConfiguration.MAX_HARDWARE_TOUCHPAD_POINTER_SPEED
        ) / 100f
        val localPosition = game.cursorServiceManager.moveHardwareTouchpadCursor(
            correctedX * speedScale,
            correctedY * speedScale
        )
        val view = game.activeStreamView ?: game.streamView

        if (localPosition != null) {
            if (view.width > 0 && view.height > 0) {
                conn.sendMousePosition(
                    localPosition[0].toInt().toShort(),
                    localPosition[1].toInt().toShort(),
                    view.width.toShort(),
                    view.height.toShort()
                )
            }
            return
        }

        // Network fallback: relative mouse packets are whole counts, so keep
        // the fractional remainder between samples.
        val (scaledX, nextRemainderX) = TouchpadPointerSpeed.scaleRelativeDelta(
            correctedX,
            remainderX,
            speedPercent
        )
        val (scaledY, nextRemainderY) = TouchpadPointerSpeed.scaleRelativeDelta(
            correctedY,
            remainderY,
            speedPercent
        )
        remainderX = nextRemainderX
        remainderY = nextRemainderY
        if (scaledX == 0 && scaledY == 0) {
            return
        }

        val deltaX = scaledX.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        val deltaY = scaledY.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        if (game.prefConfig.absoluteMouseMode) {
            if (view.width > 0 && view.height > 0) {
                conn.sendMouseMoveAsMousePosition(
                    deltaX,
                    deltaY,
                    view.width.toShort(),
                    view.height.toShort()
                )
            }
        } else {
            conn.sendMouseMove(deltaX, deltaY)
        }
    }

    private fun sendScroll(event: MotionEvent, scrollX: Float, scrollY: Float, conn: NvConnection) {
        val rangeX = touchpadRange(event, MotionEvent.AXIS_X).takeIf { it > 0f } ?: 1000f
        val rangeY = touchpadRange(event, MotionEvent.AXIS_Y).takeIf { it > 0f } ?: 1000f
        val unitsX = HardwareTouchpadScroll.normalizedUnits(scrollX, rangeX)
        val unitsY = HardwareTouchpadScroll.normalizedUnits(scrollY, rangeY)
        val speedPercent = game.touchpadInputSettings.values.scrollSpeed

        scrollScalerX.send(unitsX, speedPercent, conn::sendMouseHighResHScroll)
        scrollScalerY.send(unitsY, speedPercent, conn::sendMouseHighResScroll)
    }

    private fun sendDirectScroll(event: MotionEvent, conn: NvConnection) {
        val vertical = (event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 120).roundToInt()
        val horizontal = (event.getAxisValue(MotionEvent.AXIS_HSCROLL) * 120).roundToInt()
        if (vertical != 0) {
            conn.sendMouseHighResScroll(
                vertical.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            )
        }
        if (horizontal != 0) {
            conn.sendMouseHighResHScroll(
                horizontal.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            )
        }
    }

    private fun sendTapClick(conn: NvConnection, right: Boolean) {
        val button = if (right) MouseButtonPacket.BUTTON_RIGHT else MouseButtonPacket.BUTTON_LEFT
        pendingTapUps.remove(button)?.let {
            mainHandler.removeCallbacks(it)
            releaseButton(conn, button)
        }
        if (pressedButtons.contains(button)) {
            return
        }

        syncCursorPosition(conn)
        pressButton(conn, button)

        val release = Runnable {
            pendingTapUps.remove(button)
            releaseButton(conn, button)
        }
        pendingTapUps[button] = release
        mainHandler.postDelayed(release, TAP_HOLD_MS)
    }

    private fun syncCursorPosition(conn: NvConnection) {
        val position = game.cursorServiceManager.moveHardwareTouchpadCursor(0f, 0f) ?: return
        val view = game.activeStreamView ?: game.streamView
        if (view.width > 0 && view.height > 0) {
            conn.sendMousePosition(
                position[0].toInt().toShort(),
                position[1].toInt().toShort(),
                view.width.toShort(),
                view.height.toShort()
            )
        }
    }

    private fun syncButtonState(event: MotionEvent, conn: NvConnection) {
        val state = event.buttonState
        val changed = state xor lastButtonState
        if (changed == 0) {
            return
        }

        physicalButtonUsed = true
        if (changed and MotionEvent.BUTTON_PRIMARY != 0) {
            if (state and MotionEvent.BUTTON_PRIMARY != 0) {
                pressButton(conn, MouseButtonPacket.BUTTON_LEFT)
            } else {
                releaseButton(conn, MouseButtonPacket.BUTTON_LEFT)
            }
        }
        if (changed and MotionEvent.BUTTON_SECONDARY != 0) {
            if (state and MotionEvent.BUTTON_SECONDARY != 0) {
                pressButton(conn, MouseButtonPacket.BUTTON_RIGHT)
            } else {
                releaseButton(conn, MouseButtonPacket.BUTTON_RIGHT)
            }
        }
        if (changed and MotionEvent.BUTTON_TERTIARY != 0) {
            if (state and MotionEvent.BUTTON_TERTIARY != 0) {
                pressButton(conn, MouseButtonPacket.BUTTON_MIDDLE)
            } else {
                releaseButton(conn, MouseButtonPacket.BUTTON_MIDDLE)
            }
        }
        lastButtonState = state
    }

    private fun pressButton(conn: NvConnection, button: Byte) {
        if (pressedButtons.add(button)) {
            conn.sendMouseButtonDown(button)
        }
    }

    private fun releaseButton(conn: NvConnection, button: Byte) {
        if (pressedButtons.remove(button)) {
            conn.sendMouseButtonUp(button)
        }
    }

    private fun syncActivePointers(event: MotionEvent) {
        activePointerIds.clear()
        for (i in 0 until event.pointerCount) {
            activePointerIds.add(event.getPointerId(i))
        }
    }

    private fun averagePosition(event: MotionEvent, skipIndex: Int): Pair<Float, Float> {
        var sumX = 0f
        var sumY = 0f
        var count = 0
        for (i in 0 until event.pointerCount) {
            if (i == skipIndex) {
                continue
            }
            sumX += event.getX(i)
            sumY += event.getY(i)
            count++
        }

        if (count == 0) {
            return lastAverageX to lastAverageY
        }

        lastAverageX = sumX / count
        lastAverageY = sumY / count
        return lastAverageX to lastAverageY
    }

    private fun touchpadRange(event: MotionEvent, axis: Int): Float {
        val device = event.device ?: return 0f
        return device.getMotionRange(axis, InputDevice.SOURCE_TOUCHPAD)?.range
            ?: device.getMotionRange(axis, event.source)?.range
            ?: 0f
    }

    private fun resetGestureMotion() {
        scrollScalerX.reset()
        scrollScalerY.reset()
        remainderX = 0f
        remainderY = 0f
    }

    private companion object {
        const val TAP_HOLD_MS = 50L
        const val DEFAULT_MOVE_DT_SECONDS = 0.008f
    }
}
