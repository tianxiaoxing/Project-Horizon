package com.droiddeck.launcher.input

import android.content.Context
import android.content.SharedPreferences
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import java.util.WeakHashMap
import kotlin.math.abs

internal data class Sticks(val lx: Float = 0f, val ly: Float = 0f, val rx: Float = 0f, val ry: Float = 0f) {
    fun near(other: Sticks, tolerance: Float) =
        abs(lx - other.lx) <= tolerance && abs(ly - other.ly) <= tolerance &&
            abs(rx - other.rx) <= tolerance && abs(ry - other.ry) <= tolerance

    fun withDeadZone(radius: Float): Sticks {
        val left = PadBridge.inStickDeadZone(lx, ly, radius)
        val right = PadBridge.inStickDeadZone(rx, ry, radius)
        return Sticks(if (left) 0f else lx, if (left) 0f else ly, if (right) 0f else rx, if (right) 0f else ry)
    }

    fun normalized(mask: Int): Sticks = if (mask == 0) this else Sticks(
        if (mask and SwitchStickCenter.LEFT != 0) SwitchStickCenter.horizontal(lx) else lx,
        if (mask and SwitchStickCenter.LEFT != 0) SwitchStickCenter.vertical(ly) else ly,
        if (mask and SwitchStickCenter.RIGHT != 0) SwitchStickCenter.horizontal(rx) else rx,
        if (mask and SwitchStickCenter.RIGHT != 0) SwitchStickCenter.vertical(ry) else ry,
    )
}

internal data class PadTuning(
    val center: Sticks = Sticks(),
    val sensitivity: Int = 100,
    val deadZone: Int = -1,
    val invertLeft: Boolean = false,
    val invertRight: Boolean = false,
    val swapButtons: Boolean = false,
) {
    val adjustsNavigation get() = center.lx != 0f || center.ly != 0f || sensitivity != 100 || invertLeft

    private fun axis(value: Float, zero: Float): Float {
        val range = if (value > zero) 1f - zero else 1f + zero
        return ((value - zero) / range * (sensitivity / 100f)).coerceIn(-1f, 1f)
    }

    fun leftX(v: Float) = axis(v, center.lx)
    fun leftY(v: Float) = axis(v, center.ly) * if (invertLeft) -1f else 1f
    fun rightX(v: Float) = axis(v, center.rx)
    fun rightY(v: Float) = axis(v, center.ry) * if (invertRight) -1f else 1f
    fun corrected(s: Sticks) = Sticks(leftX(s.lx), leftY(s.ly), rightX(s.rx), rightY(s.ry))

    fun mapButton(code: Int): Int = if (!swapButtons) code else when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_B
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
        KeyEvent.KEYCODE_BUTTON_X -> KeyEvent.KEYCODE_BUTTON_Y
        KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_X
        else -> code
    }

    companion object {
        private var prefs: SharedPreferences? = null
        private val cache = WeakHashMap<InputDevice, PadTuning>()
        private val stock = PadTuning()

        @Synchronized fun init(context: Context) {
            prefs = ControllerPrefs.prefs(context.applicationContext)
            cache.clear()
        }

        @JvmStatic @Synchronized fun forDevice(device: InputDevice): PadTuning =
            cache.getOrPut(device) { device.descriptor?.takeIf { it.isNotBlank() }?.let(::load) ?: stock }

        fun sessionSticks(event: MotionEvent, device: InputDevice?,
                          ax: Int = MotionEvent.AXIS_Z, ay: Int = MotionEvent.AXIS_RZ): Sticks {
            val raw = Sticks(event.x, event.y, event.getAxisValue(ax), event.getAxisValue(ay))
            if (device == null || JoyCon.side(device) >= 0) return raw
            val sticks = raw.normalized(SwitchStickCenter.offsets(event, device, ax, ay))
            val tuning = forDevice(device)
            if (tuning == stock) return sticks
            val corrected = tuning.corrected(sticks)
            return if (tuning.deadZone > 0) corrected.withDeadZone(tuning.deadZone / 100f) else corrected
        }

        fun load(descriptor: String): PadTuning {
            val p = prefs ?: return stock
            val key = "pad.$descriptor."
            if (!p.contains(key + "speed")) return stock
            fun offset(axis: String) = p.getFloat(key + axis, 0f).takeIf { abs(it) <= .25f } ?: 0f
            return PadTuning(
                Sticks(offset("lx"), offset("ly"), offset("rx"), offset("ry")),
                p.getInt(key + "speed", 100).coerceIn(70, 130),
                p.getInt(key + "zone", -1).takeIf { it in ControllerPrefs.deadZones } ?: -1,
                p.getBoolean(key + "left", false), p.getBoolean(key + "right", false), p.getBoolean(key + "swap", false)
            )
        }

        @Synchronized fun save(descriptor: String, tuning: PadTuning) {
            require(descriptor.isNotBlank() && tuning.center.near(Sticks(), .25f))
            val key = "pad.$descriptor."
            val p = checkNotNull(prefs)
            val edit = p.edit()
            if (tuning == stock) {
                p.all.keys.filter { it.startsWith(key) }.forEach { edit.remove(it) }
            } else with(tuning) {
                edit.putInt(key + "speed", sensitivity).putInt(key + "zone", deadZone)
                    .putFloat(key + "lx", center.lx).putFloat(key + "ly", center.ly)
                    .putFloat(key + "rx", center.rx).putFloat(key + "ry", center.ry)
                    .putBoolean(key + "left", invertLeft).putBoolean(key + "right", invertRight)
                    .putBoolean(key + "swap", swapButtons)
            }
            edit.apply()
            cache.clear()
        }
    }
}

internal data class PadTriggers(val left: Float = 0f, val right: Float = 0f)

internal data class PadReading(
    val raw: Sticks, val normalized: Sticks, val triggers: PadTriggers, val hatX: Float, val hatY: Float,
)

internal class PadReader {
    private val layouts = HashMap<Int, Boolean>()
    private val keyTriggers = BooleanArray(2)

    fun resetTriggers() = keyTriggers.fill(false)

    fun key(event: KeyEvent, device: InputDevice, current: PadTriggers): PadTriggers {
        val down = event.action == KeyEvent.ACTION_DOWN
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_L2 -> current.copy(left = PadBridge.keyTrigger(current.left, down,
                event.repeatCount, PadBridge.analogTrigger(device, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE), keyTriggers, 0))
            KeyEvent.KEYCODE_BUTTON_R2 -> current.copy(right = PadBridge.keyTrigger(current.right, down,
                event.repeatCount, PadBridge.analogTrigger(device, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS), keyTriggers, 1))
            else -> current
        }
    }

    fun read(event: MotionEvent, device: InputDevice): PadReading {
        val wired = PadBridge.wiredXboxLayout(device, event.source)
        val rxRy = PadBridge.rightStickUsesRxRy(event, device, layouts)
        val ax = if (rxRy) MotionEvent.AXIS_RX else MotionEvent.AXIS_Z
        val ay = if (rxRy) MotionEvent.AXIS_RY else MotionEvent.AXIS_RZ
        val raw = Sticks(event.x, event.y, event.getAxisValue(ax), event.getAxisValue(ay))
        val mask = SwitchStickCenter.offsets(event, device, ax, ay)
        val lt = PadBridge.triggerValue(event, device, wired, rxRy, true)
        val rt = PadBridge.triggerValue(event, device, wired, rxRy, false)
        val triggers = PadTriggers(PadBridge.axisTrigger(lt, keyTriggers, 0), PadBridge.axisTrigger(rt, keyTriggers, 1))
        return PadReading(raw, raw.normalized(mask), triggers,
            event.getAxisValue(MotionEvent.AXIS_HAT_X), event.getAxisValue(MotionEvent.AXIS_HAT_Y))
    }
}
