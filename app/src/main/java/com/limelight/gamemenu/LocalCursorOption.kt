package com.limelight.gamemenu

/**
 * The local-cursor toggle drives both the on-screen trackpad and a hardware
 * touchpad. Keep it reachable in direct-touch mode when a hardware touchpad
 * is attached, and keep it visible whenever it is already enabled so it can
 * always be turned off again.
 */
internal fun shouldShowLocalCursorOption(
    touchscreenTrackpad: Boolean,
    localCursorEnabled: Boolean,
    hardwareTouchpadPresent: Boolean
): Boolean = touchscreenTrackpad || localCursorEnabled || hardwareTouchpadPresent
