package org.projecthorizon.runtime

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.*
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.droiddeck.launcher.FrontEndActivity
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

class SwitchWorkloadActivity : Activity(), SurfaceHolder.Callback, InputManager.InputDeviceListener {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var directory: File
    private lateinit var video: SurfaceView
    private lateinit var status: TextView
    private lateinit var input: InputManager
    private var surface: Surface? = null
    private var resumed = false
    private var started = false
    private var bound = false
    private var inFlight = false
    private var stopping = false
    private var failed = false
    private var deviceId = -1
    private var keys = 0L
    private var hat = 0L
    private var sticks = IntArray(4)
    private val tick = Runnable { draw() }
    private val values = LongArray(9)
    private var lastInput = LongArray(6) { -1 }
    private var lastReportedFrame = 0L
    private var lastShownCount = -1L
    private var lastShownFrame = -1L
    private var missingPresents = 0
    private var libraryLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        directory = File(filesDir, "switch/counter").apply { mkdirs() }
        for (name in listOf("session.log", "vulkan.log")) {
            File(directory, name).takeIf(File::exists)?.let {
                it.copyTo(File(directory, "previous-$name"), overwrite = true)
                it.delete()
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        content.addView(TextView(this).apply { text = "Horizon Counter"; textSize = 26f })
        content.addView(TextView(this).apply { text = "nx2android · ARM64 · NVN→Vulkan · Guest HID" })
        status = TextView(this).apply { text = "正在初始化客体…" }
        content.addView(status)
        video = SurfaceView(this).apply {
            contentDescription = "Horizon Counter 实时画面"
            holder.addCallback(this@SwitchWorkloadActivity)
        }
        content.addView(video, LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = LinearLayout(this)
        actions.addView(Button(this).apply {
            text = "重建画面"
            setOnClickListener {
                video.visibility = View.GONE
                main.postDelayed({ if (!stopping) video.visibility = View.VISIBLE }, 250)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(Button(this).apply {
            text = "停止并返回 Gaming Home"
            setOnClickListener { stop() }
        }, LinearLayout.LayoutParams(0, -2, 2f))
        content.addView(actions)
        setContentView(content)
        input = getSystemService(InputManager::class.java)
        input.registerInputDeviceListener(this, main)
        worker.execute {
            val result = runCatching { loadWorkload(this, false) }
            main.post {
                if (!stopping) result.fold(
                    onSuccess = { started = true; bindIfReady() },
                    onFailure = ::showFailure,
                )
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        detach("surface changed")
        surface = holder.surface
        log("Surface ${width}x$height format=$format")
        bindIfReady()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surface = null
        detach("surface destroyed")
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        bindIfReady()
    }

    override fun onPause() {
        resumed = false
        detach("background")
        super.onPause()
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (!focus) clearInput("focus lost")
    }

    private fun bindIfReady() {
        val window = surface?.takeIf { it.isValid } ?: return
        if (!resumed || !started || bound || stopping || failed) return
        bound = true
        worker.execute {
            nativeWindow(window)
            missingPresents = 0
            log("Surface attached")
        }
        main.removeCallbacks(tick)
        main.post(tick)
    }

    private fun detach(reason: String) {
        clearInput(reason)
        main.removeCallbacks(tick)
        if (!bound) return
        bound = false
        val finish = worker.submit {
            nativeWindow(null)
            log("Surface detached: $reason")
        }
        try {
            finish.get(2, TimeUnit.SECONDS)
        } catch (error: Exception) {
            Log.e(TAG, "Surface detach failed; stopping isolated runtime", error)
            returnHome()
            Process.killProcess(Process.myPid())
        }
    }

    private fun draw() {
        if (!bound || inFlight || stopping || failed) return
        val buttons = keys or hat
        val axes = sticks.copyOf()
        inFlight = true
        worker.execute {
            val result = runCatching {
                val previousFrame = values[8]
                sample(buttons, axes, true)
                missingPresents = if (previousFrame == values[8]) missingPresents + 1 else 0
                check(missingPresents < 60) { "Android Surface 连续 60 帧未收到 Vulkan 输出" }
                values[7] to values[8]
            }
            main.post {
                inFlight = false
                if (stopping || failed) return@post
                result.onFailure(::showFailure)
                if (!bound || failed) return@post
                result.onSuccess { (count, frame) ->
                    if (count != lastShownCount || lastShownFrame < 0 || frame - lastShownFrame >= 30) {
                        lastShownCount = count
                        lastShownFrame = frame
                        status.text = "客体计数 $count  ·  已呈现 $frame 帧\n实体手柄会改变画面。Android 返回键退出。"
                    }
                }
                main.postDelayed(tick, 24)
            }
        }
    }

    private fun sample(buttons: Long, axes: IntArray, draw: Boolean) {
        val code = nativeFrame(buttons, axes[0], axes[1], axes[2], axes[3], draw, values)
        check(code == 0) { "客体 NVN 返回 $code" }
        check(values[0] > 0 && (values[6] and 1L) != 0L) { "Guest HID 未返回 FullKey 状态" }
        val current = values.copyOfRange(1, 7)
        if (!current.contentEquals(lastInput)) {
            lastInput = current
            log("guest HID sample=${values[0]} bits=0x${values[1].toString(16)} " +
                "axes=${current.slice(1..4)} attrs=${values[6]} count=${values[7]} presented=${values[8]}")
        }
        if (values[8] > 0 && (lastReportedFrame == 0L || values[8] - lastReportedFrame >= 120)) {
            lastReportedFrame = values[8]
            log("Vulkan Android Surface presented=${values[8]}")
        }
    }

    private fun showFailure(error: Throwable) {
        failed = true
        detach("frame failure")
        status.text = "会话失败 · ${error.message}\n可以停止并返回 Gaming Home。"
        log("error ${error.javaClass.simpleName}: ${error.message}")
    }

    private fun clearInput(reason: String) {
        keys = 0
        hat = 0
        sticks = IntArray(4)
        deviceId = -1
        if (!started || stopping || worker.isShutdown) return
        worker.execute {
            runCatching {
                sample(0, IntArray(4), false)
                sample(0, IntArray(4), false)
                log("HID neutral: $reason")
            }.onFailure { log("HID reset failed: ${it.message}") }
        }
    }

    private fun useController(device: InputDevice?): Boolean {
        if (!started || !bound || !resumed || !hasWindowFocus() || stopping || failed) return false
        if (device == null || device.isVirtual || SOURCES.none { device.supportsSource(it) }) return false
        if (deviceId == device.id) return true
        if (deviceId >= 0) return false
        deviceId = device.id
        log("controller active id=${device.id} name=${device.name}")
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val index = BUTTONS.indexOf(event.keyCode)
        if (index < 0 || !useController(event.device)) return super.dispatchKeyEvent(event)
        val bit = 1L shl index
        val updated = when (event.action) {
            KeyEvent.ACTION_DOWN -> keys or bit
            KeyEvent.ACTION_UP -> keys and bit.inv()
            else -> keys
        }
        if (updated != keys) {
            keys = updated
            val mask = keys or hat
            val axes = sticks.copyOf()
            worker.execute { nativePad(mask, axes[0], axes[1], axes[2], axes[3]) }
        }
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_MOVE || !event.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            !useController(event.device)) return super.onGenericMotionEvent(event)
        val source = event.source
        val pad = event.device ?: return false
        fun axis(code: Int): Int {
            val range = pad.getMotionRange(code, source) ?: return 0
            val reading = event.getAxisValue(code)
            val flat = range.flat.coerceIn(0.08f, 0.95f)
            if (abs(reading) <= flat) return 0
            val maximum = (if (reading > 0) range.max else -range.min).coerceAtLeast(flat + 0.01f)
            val relative = (abs(reading) - flat) / (maximum - flat)
            return ((if (reading < 0) -relative else relative).coerceIn(-1f, 1f) * 32767).roundToInt()
        }
        val rightX = if (pad.getMotionRange(MotionEvent.AXIS_RX, source) != null) MotionEvent.AXIS_RX else MotionEvent.AXIS_Z
        val rightY = if (pad.getMotionRange(MotionEvent.AXIS_RY, source) != null) MotionEvent.AXIS_RY else MotionEvent.AXIS_RZ
        sticks = intArrayOf(axis(MotionEvent.AXIS_X), -axis(MotionEvent.AXIS_Y), axis(rightX), -axis(rightY))
        val x = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val y = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val horizontal = if (x < -0.5f) 1L shl 12 else if (x > 0.5f) 1L shl 14 else 0L
        val vertical = if (y < -0.5f) 1L shl 13 else if (y > 0.5f) 1L shl 15 else 0L
        hat = horizontal or vertical
           return true
    }

    override fun onInputDeviceAdded(id: Int) {
        if (input.getInputDevice(id)?.let { d -> SOURCES.any(d::supportsSource) } == true) log("controller connected id=$id")
    }
    override fun onInputDeviceRemoved(id: Int) {
        if (deviceId == id) clearInput("controller disconnected id=$id")
    }
    override fun onInputDeviceChanged(id: Int) {
        if (deviceId == id) clearInput("controller changed id=$id")
    }

    @Deprecated("Uses Android back handling for this debug Activity")
    override fun onBackPressed() = stop()

    private fun stop() {
        if (stopping) return
        detach("stop")
        stopping = true
        status.text = "正在释放 Switch 会话…"
        worker.execute {
            if (libraryLoaded) nativeRelease()
            log("stop normal; Surface, NVN objects and HID released")
            main.post { returnHome(); finish() }
        }
    }

    private fun returnHome() {
        startActivity(Intent(this, FrontEndActivity::class.java)
            .setAction(FrontEndActivity.ACTION_GAMING_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    override fun onDestroy() {
        input.unregisterInputDeviceListener(this)
        main.removeCallbacks(tick)
        if (!stopping) {
            detach("activity destroyed")
            worker.execute { if (libraryLoaded) nativeRelease() }
        }
        worker.shutdown()
        super.onDestroy()
        if (android.app.Application.getProcessName().endsWith(":switch_workload")) {
            main.postDelayed({ Process.killProcess(Process.myPid()) }, 250)
        }
    }

    private fun loadWorkload(context: Context, diagnostic: Boolean) {
        val mods = File(directory, "mods").apply { mkdirs() }
        for (name in listOf("main.patched.bin", "main.fixups.tsv", "main.gates.tsv", "main.obs.tsv")) {
            context.assets.open("switch/counter/$name").use { src ->
                File(mods, name).outputStream().use { src.copyTo(it) }
            }
        }
        System.loadLibrary("horizon_counter")
        libraryLoaded = true
        check(nativeStart(mods.absolutePath)) { "宿主或执行入口初始化失败" }
        for (value in 0..2) check(nativeStep(value) == (value xor 0x73) * 3 + 1)
        log("ARM64 guest arithmetic and GetSystemTick passed; pid=${Process.myPid()}")
        check(nativePrepare(directory.absolutePath, diagnostic)) { "NVN 或 Guest HID 导入初始化失败" }
    }

    internal fun diagnostic(context: Context): String {
        directory = File(context.filesDir, "switch/counter/diagnostic").apply { mkdirs() }
        val image = File(directory, "frame_000001.ppm")
        if (image.exists()) check(image.delete())
        loadWorkload(context, true)
        try {
            sample(0, IntArray(4), true)
            val bytes = image.readBytes()
            check(bytes.size == 13 + 64 * 64 * 3 && bytes.copyOfRange(0, 13).contentEquals("P6\n64 64\n255\n".toByteArray()))
            val rgb = intArrayOf(64, 128, 191)
            for (index in 13 until bytes.size) check(abs((bytes[index].toInt() and 255) - rgb[(index - 13) % 3]) <= 1)
            sample(0x2001, intArrayOf(12000, -6000, -8000, 9000), true)
            check((values[1] and 0xffffL) == 0x2001L && values[2] == 12000L &&
                values[3] == -6000L && values[4] == -8000L && values[5] == 9000L && values[7] == 1L)
            sample(0, IntArray(4), true)
            check(values.slice(1..5).all { it == 0L } && values[7] == 1L && values[8] == 0L)
            return "ARM64 guest, NVN→Vulkan 4096 pixels and injected Guest HID press/axes/release passed."
        } finally {
            if (libraryLoaded) nativeRelease()
        }
    }

    private fun log(message: String) {
        Log.i(TAG, message)
        synchronized(this) {
            runCatching { File(directory, "session.log").appendText("${System.currentTimeMillis()} $message\n") }
        }
    }

    private external fun nativeStart(path: String): Boolean
    private external fun nativeStep(input: Int): Int
    private external fun nativePrepare(directory: String, diagnostic: Boolean): Boolean
    private external fun nativeWindow(surface: Surface?)
    private external fun nativePad(buttons: Long, lx: Int, ly: Int, rx: Int, ry: Int)
    private external fun nativeFrame(buttons: Long, lx: Int, ly: Int, rx: Int, ry: Int, draw: Boolean, values: LongArray): Int
    private external fun nativeRelease()

    private companion object {
        const val TAG = "HorizonSwitch"
        val SOURCES = intArrayOf(InputDevice.SOURCE_GAMEPAD, InputDevice.SOURCE_JOYSTICK)
        val BUTTONS = intArrayOf(
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN,
        )
    }
}