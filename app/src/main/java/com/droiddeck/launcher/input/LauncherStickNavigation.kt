package com.droiddeck.launcher.input

import android.os.Handler
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs

internal class LauncherStickNavigation(
    private val handler: Handler,
    private val dispatch: (KeyEvent) -> Boolean,
) {
    private var held: KeyEvent? = null
    private val offsetDevices = mutableSetOf<Int>()
    private val repeat = object : Runnable {
        override fun run() {
            val previous = held ?: return
            val next = KeyEvent.changeTimeRepeat(previous, SystemClock.uptimeMillis(), previous.repeatCount + 1)
            held = next
            dispatch(next)
            if (held === next) handler.postDelayed(this, ViewConfiguration.getKeyRepeatDelay().toLong())
        }
    }

    fun handle(event: MotionEvent): Boolean {
        val input = event.device ?: return false
        if (input.vendorId != SWITCH_VENDOR || input.productId != SWITCH_PRO ||
            !PadBridge.isControllerMotionEvent(event, input)) return false
        val device = input.id
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (device !in offsetDevices) return false
            cancel(event.deviceId)
            return true
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE) return false
        val x = event.getAxisValue(MotionEvent.AXIS_X)
        val y = event.getAxisValue(MotionEvent.AXIS_Y)
        if (device !in offsetDevices) {
            // This report format centers both sticks at (-0.5, 0.5) in Android's nominal [-1, 1] range.
            if (!offsetCenter(x, y) && !offsetCenter(event.getAxisValue(MotionEvent.AXIS_Z), event.getAxisValue(MotionEvent.AXIS_RZ))) {
                return false
            }
            offsetDevices += device
        }
        val current = held?.takeIf { it.deviceId == device }?.keyCode ?: KeyEvent.KEYCODE_UNKNOWN
        val hat = direction(event.getAxisValue(MotionEvent.AXIS_HAT_X), event.getAxisValue(MotionEvent.AXIS_HAT_Y), current)
        val key = if (hat != KeyEvent.KEYCODE_UNKNOWN) hat else direction((x + 0.5f) * 2f, (y - 0.5f) * 2f, current)
        if (current == key) return true

        release(canceled = false)
        if (key != KeyEvent.KEYCODE_UNKNOWN) {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0, event.metaState, device, 0,
                KeyEvent.FLAG_FALLBACK, InputDevice.SOURCE_DPAD)
            held = down
            dispatch(down)
            if (held === down) handler.postDelayed(repeat, ViewConfiguration.getKeyRepeatTimeout().toLong())
        }
        return true
    }

    fun removeDevice(device: Int) {
        offsetDevices -= device
        cancel(device)
    }

    fun cancel(device: Int? = null) {
        if (device == null || held?.deviceId == device) release(canceled = true)
    }

    private fun release(canceled: Boolean) {
        handler.removeCallbacks(repeat)
        val previous = held ?: return
        held = null
        val flags = if (canceled) previous.flags or KeyEvent.FLAG_CANCELED else previous.flags
        dispatch(KeyEvent(previous.downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, previous.keyCode, 0,
            previous.metaState, previous.deviceId, 0, flags, previous.source))
    }

    companion object {
        private const val SWITCH_VENDOR = 0x057e
        private const val SWITCH_PRO = 0x2009
        private const val PRESS = 0.40f
        private const val RELEASE = 0.25f

        private fun offsetCenter(x: Float, y: Float) = abs(x + 0.5f) < 0.01f && abs(y - 0.5f) < 0.01f

        private fun direction(x: Float, y: Float, current: Int): Int {
            val vertical = abs(y) >= abs(x)
            val value = if (vertical) y else x
            val candidate = if (vertical) {
                if (value < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            } else if (value < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            val threshold = if (candidate == current) RELEASE else PRESS
            return if (abs(value) >= threshold) candidate else KeyEvent.KEYCODE_UNKNOWN
        }
    }
}
