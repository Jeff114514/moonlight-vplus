package com.limelight.binding.input.touchpad

import android.view.InputDevice

/** Detects a keyboard-cover touchpad without mistaking a gamepad for one. */
internal object HardwareTouchpadDetector {
    fun hasTouchpad(): Boolean {
        for (id in InputDevice.getDeviceIds()) {
            val device = InputDevice.getDevice(id) ?: continue
            if (!device.supportsSource(InputDevice.SOURCE_TOUCHPAD)) {
                continue
            }
            if (device.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
                device.supportsSource(InputDevice.SOURCE_JOYSTICK)
            ) {
                continue
            }
            return true
        }
        return false
    }
}
