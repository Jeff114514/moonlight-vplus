package com.limelight.binding.input.touchpad

import android.view.MotionEvent
import kotlin.math.hypot

/**
 * Classifies hardware touchpad contact movement into cursor motion, two-finger
 * scrolling, or a tap. The Android layer turns the result into mouse packets.
 */
internal class HardwareTouchpadMotionClassifier(
    private val tapSlop: Float = DEFAULT_TAP_SLOP,
    private val scrollStart: Float = DEFAULT_SCROLL_START,
    private val tapTimeoutMs: Long = DEFAULT_TAP_TIMEOUT_MS
) {
    data class Output(
        val moveX: Float = 0f,
        val moveY: Float = 0f,
        val scrollX: Float = 0f,
        val scrollY: Float = 0f,
        val leftClick: Boolean = false,
        val rightClick: Boolean = false
    )

    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var startTime = 0L
    private var maxPointers = 0
    private var moving = false
    private var scrolling = false
    private var twoFingerTapCandidate = false
    private var tapSuppressed = false
    private var moveDistance = 0f
    private var scrollDistance = 0f

    fun down(timeMs: Long, x: Float, y: Float) {
        startX = x
        startY = y
        lastX = x
        lastY = y
        startTime = timeMs
        maxPointers = 1
        moving = false
        scrolling = false
        twoFingerTapCandidate = false
        tapSuppressed = false
        moveDistance = 0f
        scrollDistance = 0f
    }

    fun pointerDown(timeMs: Long, x: Float, y: Float) {
        if (maxPointers == 0) {
            down(timeMs, x, y)
            return
        }

        maxPointers = maxOf(maxPointers, 2)
        lastX = x
        lastY = y
        scrollDistance = 0f
        twoFingerTapCandidate = !moving && !scrolling
    }

    fun move(timeMs: Long, pointerCount: Int, x: Float, y: Float): Output {
        val deltaX = x - lastX
        val deltaY = y - lastY
        lastX = x
        lastY = y

        if (pointerCount >= 2) {
            if (!scrolling) {
                scrollDistance += hypot(deltaX, deltaY)
                if (scrollDistance < scrollStart) {
                    return Output()
                }
                scrolling = true
            }
            return Output(scrollX = deltaX, scrollY = deltaY)
        }

        if (scrolling) {
            // The two-finger scroll ended because one finger lifted. Re-arm
            // cursor movement through the normal dead-zone from the current
            // position instead of freezing until every finger is up.
            scrolling = false
            moving = false
            moveDistance = 0f
            startX = x
            startY = y
            tapSuppressed = true
            return Output()
        }

        if (!moving) {
            moveDistance += hypot(deltaX, deltaY)
            if (moveDistance < tapSlop) {
                return Output()
            }
            moving = true
            return Output(moveX = x - startX, moveY = y - startY)
        }

        return Output(moveX = deltaX, moveY = deltaY)
    }

    fun pointerUp(timeMs: Long, x: Float, y: Float): Output {
        if (maxPointers >= 2) {
            // Do not compare the remaining finger with the two-finger average:
            // normally spaced fingers are far from that average and would
            // suppress every right click. Movement below scrollStart still
            // counts as a tap, matching the threshold used for one finger.
            twoFingerTapCandidate = !moving && !scrolling &&
                timeMs - startTime <= tapTimeoutMs
            lastX = x
            lastY = y
        }
        return Output()
    }

    fun up(timeMs: Long, x: Float, y: Float): Output {
        val elapsed = timeMs - startTime
        val withinSlop = hypot(x - startX, y - startY) <= tapSlop
        val click = !tapSuppressed && when {
            maxPointers >= 2 -> twoFingerTapCandidate && !moving && !scrolling && elapsed <= tapTimeoutMs
            maxPointers == 1 -> !moving && !scrolling && elapsed <= tapTimeoutMs && withinSlop
            else -> false
        }

        val output = when {
            !click -> Output()
            maxPointers >= 2 -> Output(rightClick = true)
            else -> Output(leftClick = true)
        }
        reset()
        return output
    }

    fun cancel(): Output {
        reset()
        return Output()
    }

    private fun reset() {
        maxPointers = 0
        moving = false
        scrolling = false
        twoFingerTapCandidate = false
        tapSuppressed = false
        moveDistance = 0f
        scrollDistance = 0f
    }

    private companion object {
        const val DEFAULT_TAP_SLOP = 18f
        const val DEFAULT_SCROLL_START = 12f
        const val DEFAULT_TAP_TIMEOUT_MS = 250L
    }
}

/** Raw contacts and Android's synthesized scroll can describe the same gesture. */
internal class HardwareTouchpadGesture {
    private var owner: Int? = null
    private var contactsDown = false
    private var cancelPending = false

    fun ownsContacts(deviceId: Int): Boolean = owner == deviceId && contactsDown

    fun cancel(sendCancel: () -> Boolean) {
        if (owner == null) return
        cancelPending = !sendCancel()
        if (!cancelPending) {
            owner = null
            contactsDown = false
        }
    }

    fun dispatch(
        deviceId: Int, action: Int, systemPointer: Boolean, captureActive: Boolean,
        primaryButtonDown: Boolean, sendContacts: () -> Boolean, sendScroll: () -> Unit,
        sendCancel: () -> Boolean
    ) {
        if (cancelPending || (!systemPointer && !captureActive)) {
            cancel(sendCancel)
            if (cancelPending || (!systemPointer && !captureActive)) return
        }
        val allowContactContinuation = !systemPointer && captureActive
        val contactsAfter = when (action) {
            MotionEvent.ACTION_DOWN -> {
                if (contactsDown || (owner != null && owner != deviceId)) cancel(sendCancel)
                if (cancelPending) return
                true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                // Captured devices can start reporting mid-gesture. A missing or failed
                // first frame must not block subsequent contacts from the same device.
                if (!ownsContacts(deviceId) &&
                    (!allowContactContinuation || (owner != null && owner != deviceId))) return
                action != MotionEvent.ACTION_UP
            }
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> {
                if (owner != null && owner != deviceId) return
                contactsDown
            }
            MotionEvent.ACTION_CANCEL -> {
                if (owner == deviceId) cancel(sendCancel)
                return
            }
            MotionEvent.ACTION_SCROLL -> {
                if (!ownsContacts(deviceId)) sendScroll()
                return
            }
            else -> return
        }
        if (sendContacts()) {
            contactsDown = contactsAfter
            // Every raw frame carries the current physical button state, even the final UP.
            owner = if (contactsDown || primaryButtonDown) deviceId else null
        } else if (owner == deviceId && (!allowContactContinuation ||
                action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP ||
                action == MotionEvent.ACTION_BUTTON_RELEASE)) {
            cancel(sendCancel)
        }
    }
}
