package com.droiddeck.launcher.input

import android.view.InputDevice
import android.view.MotionEvent
import java.util.WeakHashMap
import kotlin.math.abs

internal object SwitchStickCenter {
    const val LEFT = 1
    const val RIGHT = 2

    private const val CENTER_TOLERANCE = 0.01f
    private const val RIGHT_Z_RZ = 2
    private const val RIGHT_RX_RY = 4
    private val calibrated = WeakHashMap<InputDevice, Int>()

    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun offsets(
        event: MotionEvent,
        device: InputDevice,
        rightXAxis: Int = MotionEvent.AXIS_Z,
        rightYAxis: Int = MotionEvent.AXIS_RZ,
    ): Int {
        if (device.vendorId != 0x057e || device.productId != 0x2009 ||
            !PadBridge.isControllerMotionEvent(event, device)) return 0
        val leftX = event.getAxisValue(MotionEvent.AXIS_X)
        val leftY = event.getAxisValue(MotionEvent.AXIS_Y)
        val rightPair = when {
            rightXAxis == MotionEvent.AXIS_Z && rightYAxis == MotionEvent.AXIS_RZ -> RIGHT_Z_RZ
            rightXAxis == MotionEvent.AXIS_RX && rightYAxis == MotionEvent.AXIS_RY -> RIGHT_RX_RY
            else -> 0
        }
        var result = calibrated[device] ?: 0
        if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            if (result != 0 &&
                (outsideHalfRange(leftX, leftY) ||
                    (result and rightPair != 0 && outsideHalfRange(event.getAxisValue(rightXAxis), event.getAxisValue(rightYAxis))))) {
                calibrated.remove(device)
                return 0
            }
            if (result == 0 && offsetCenter(leftX, leftY)) {
                val source = event.source
                val hasZRz = PadBridge.hasAxis(device, source, MotionEvent.AXIS_Z) &&
                    PadBridge.hasAxis(device, source, MotionEvent.AXIS_RZ)
                val hasRxRy = PadBridge.hasAxis(device, source, MotionEvent.AXIS_RX) &&
                    PadBridge.hasAxis(device, source, MotionEvent.AXIS_RY)
                val shiftedZRz = hasZRz && offsetCenter(event.getAxisValue(MotionEvent.AXIS_Z), event.getAxisValue(MotionEvent.AXIS_RZ))
                val shiftedRxRy = hasRxRy && offsetCenter(event.getAxisValue(MotionEvent.AXIS_RX), event.getAxisValue(MotionEvent.AXIS_RY))
                // A normal Switch Pro can pass through the same point on one stick.
                if ((hasZRz || hasRxRy) && !shiftedZRz && !shiftedRxRy) return 0
                result = LEFT or (if (shiftedZRz) RIGHT_Z_RZ else 0) or (if (shiftedRxRy) RIGHT_RX_RY else 0)
                calibrated[device] = result
            }
        }
        return (result and LEFT) or (if (result and rightPair != 0) RIGHT else 0)
    }

    @JvmStatic
    @Synchronized
    fun removeDevice(deviceId: Int) {
        calibrated.keys.removeAll { it.id == deviceId }
    }

    @JvmStatic
    fun horizontal(value: Float): Float = ((value + 0.5f) * 2f).coerceIn(-1f, 1f)

    @JvmStatic
    fun vertical(value: Float): Float = ((value - 0.5f) * 2f).coerceIn(-1f, 1f)

    private fun offsetCenter(x: Float, y: Float): Boolean =
        abs(x + 0.5f) < CENTER_TOLERANCE && abs(y - 0.5f) < CENTER_TOLERANCE

    private fun outsideHalfRange(x: Float, y: Float): Boolean = x > 0.05f || y < -0.05f
}
