package org.projecthorizon.sx

import android.app.Activity
import android.app.AlertDialog
import android.hardware.input.InputManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import android.widget.EditText
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.droiddeck.launcher.core.AppUiPrefs
import com.nx.android.game.Native
import com.nx.android.input.PadAxes
import org.json.JSONObject
import org.projecthorizon.library.PresentationCorrection
import java.io.File
import java.io.IOException

class SxPlayActivity : Activity(), InputManager.InputDeviceListener {
    private lateinit var presentation: SxPresentation
    private lateinit var correctionFile: File
    private var correctionDialog: AlertDialog? = null
    private var started = false
    private var legacyHost = false
    private var shuttingDown = false
    private var quitDialog: AlertDialog? = null
    private var textDialog: AlertDialog? = null
    private var padValues: FloatArray? = null
    private var touches: TouchPoints? = null
    private val noIds = IntArray(0)
    private val noCoords = FloatArray(0)
    private val noAxes = FloatArray(PadAxes.COUNT)

    internal class TouchPoints(count: Int) {
        val ids = IntArray(count)
        val x = FloatArray(count)
        val y = FloatArray(count)

        fun read(event: MotionEvent, correction: PresentationCorrection = PresentationCorrection.NORMAL,
                 width: Int = 0, height: Int = 0) {
            for (i in ids.indices) {
                ids[i] = event.getPointerId(i)
                x[i] = correction.guestX(event.getX(i), width)
                y[i] = correction.guestY(event.getY(i), height)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterImmersiveMode()
        val pack = SxLibrary.resolve(this, intent.getStringExtra("pack").orEmpty(),
            intent.getStringExtra("title").orEmpty())
        val host = pack?.let { SxLibrary.host(this, it) }
        legacyHost = host?.name == "libdmplay.so"
        if (pack == null || host == null || !runCatching {
                SxDirect.prepare(pack)
                System.load(host.path)
                // The OPPO Pad 3 Pro's Adreno 750 driver crashes compiling this
                // build's unused compute pipelines at startup. Keep compilation on demand.
                val environment = if (Build.MODEL == "OPD2401" && Build.SOC_MODEL == "SM8650" &&
                    pack.titleId.equals("010051F0207B2000", ignoreCase = true) &&
                    pack.display == "1.0.3" && pack.graphics == "nvn"
                ) arrayOf("DM_VK_COMPUTE_WARM_MAX=0") else emptyArray()
                Native.start(pack.pack.path, SxGuest.scope(this).path, pack.titleId,
                    resources.displayMetrics.densityDpi, environment, this)
            }.onFailure { android.util.Log.e("Horizon", "Switch launch failed", it) }.getOrDefault(false)) {
            val reason = if (pack != null && SxDirect.folder(pack) != null)
                "直读游戏启动失败，请检查固定目录、存储权限和运行库" else "Switch 原生宿主启动失败，请检查运行库或设备日志"
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
            end()
            return
        }
        started = true
        if (AppUiPrefs.y700Performance(this)) padValues = FloatArray(PadAxes.COUNT)
        if (legacyHost) {
            getSystemService(InputManager::class.java).registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
            refreshControllers()
        }
        correctionFile = File(pack.pack, SxPresentation.FILE)
        presentation = SxPresentation(this, { if (started) Native.setSurface(it) },
            View.OnTouchListener { view, event ->
                val n = event.pointerCount
                val points = touches?.takeIf { it.ids.size == n } ?: TouchPoints(n).also {
                    if (padValues != null) touches = it
                }
                points.read(event, presentation.correction ?: PresentationCorrection.NORMAL, view.width, view.height)
                Native.motion(event.source, event.deviceId, event.action, points.ids, points.x, points.y, noAxes)
            })
        setContentView(presentation)
        presentation.display(SxPresentation.readCorrection(correctionFile))
    }

    private fun chooseCorrection() {
        val choices = PresentationCorrection.values()
        val current = presentation.correction ?: PresentationCorrection.NORMAL
        val labels = arrayOf("原始画面", "左右镜像", "上下翻转", "旋转 180°")
        correctionDialog = AlertDialog.Builder(this).setTitle("画面和触控 · 仅当前构建")
            .setSingleChoiceItems(labels, current.ordinal) { d, i ->
                val next = choices[i]
                presentation.display(next)
                try {
                    SxDirect.atomicText(correctionFile, next.name)
                } catch (e: IOException) {
                    android.util.Log.w("Horizon", "Cannot save display correction", e)
                    Toast.makeText(this, "校正已生效，未能保存到本次构建。", Toast.LENGTH_LONG).show()
                }
                d.dismiss()
            }.setNegativeButton("取消", null).setOnDismissListener { correctionDialog = null }.show()
    }

    private val acceptsGameInput get() = started && !shuttingDown && quitDialog == null &&
        textDialog == null && correctionDialog == null

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (acceptsGameInput && (event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
                event.isFromSource(InputDevice.SOURCE_DPAD))) {
            val handled = if (legacyHost) {
                Native.keyScan(event.deviceId, event.source, event.keyCode, event.scanCode, event.action,
                    event.metaState, event.repeatCount)
            } else {
                Native.key(event.deviceId, event.source, event.keyCode, event.action, event.metaState, event.repeatCount)
            }
            if (handled) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (acceptsGameInput && event.isFromSource(InputDevice.SOURCE_JOYSTICK) &&
            Native.motion(event.source, event.deviceId, event.action, noIds, noCoords, noCoords,
                PadAxes.read(event, padValues ?: FloatArray(PadAxes.COUNT)))) return true
        return super.dispatchGenericMotionEvent(event)
    }

    private fun refreshControllers() {
        val manager = getSystemService(InputManager::class.java)
        Native.padDevices(manager.inputDeviceIds.count { id ->
            manager.getInputDevice(id)?.supportsSource(InputDevice.SOURCE_GAMEPAD) == true
        })
    }

    override fun onInputDeviceAdded(deviceId: Int) = refreshControllers()
    override fun onInputDeviceChanged(deviceId: Int) = refreshControllers()
    override fun onInputDeviceRemoved(deviceId: Int) {
        Native.padReleaseAll()
        refreshControllers()
    }

    override fun onResume() {
        super.onResume()
        if (started) Native.lifecycle(1)
    }

    override fun onPause() {
        if (started) {
            if (legacyHost) Native.padReleaseAll()
            Native.lifecycle(0)
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !shuttingDown) enterImmersiveMode()
        if (started) {
            if (!hasFocus && legacyHost) Native.padReleaseAll()
            Native.lifecycle(if (hasFocus) 2 else 3)
        }
    }

    private fun enterImmersiveMode() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    @androidx.annotation.Keep
    fun onHostNotice(what: Int) {
        runOnUiThread {
            if (shuttingDown) return@runOnUiThread
            when (what) {
                1 -> if (textDialog == null) onBackPressed()
                2 -> quitDialog?.dismiss()
                3 -> requestText()
            }
        }
    }

    @androidx.annotation.Keep
    fun exitGame() {
        runOnUiThread {
            if (started && !shuttingDown) {
                setResult(RESULT_OK, android.content.Intent()
                    .putExtra("title", intent.getStringExtra("title"))
                    .putExtra("pack", intent.getStringExtra("pack")))
                end()
            }
        }
    }

    @androidx.annotation.Keep
    fun openAudioMenu() {
        runOnUiThread {
            if (!started || shuttingDown) return@runOnUiThread
            val outputs = getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val ids = listOf(0) + outputs.map { it.id }
            val names = (listOf("系统默认") + outputs.map { it.productName.toString() }).toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("声音输出")
                .setSingleChoiceItems(names, ids.indexOf(Native.audioGet())) { dialog, index ->
                    Native.audioSet(ids[index])
                    dialog.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun requestText() {
        if (textDialog != null) return
        val request = runCatching { JSONObject(Native.textRequest()) }.getOrNull()
        if (request == null) {
            Native.textResult(false, "")
            return
        }
        quitDialog?.dismiss()
        correctionDialog?.dismiss()
        Native.padReleaseAll()
        val input = EditText(this)
        val max = request.optInt("max").coerceIn(0, 16384)
        if (max > 0) input.filters = arrayOf(android.text.InputFilter.LengthFilter(max))
        input.setText(request.optString("text"))
        var accepted = false
        textDialog = AlertDialog.Builder(this)
            .setTitle(request.optString("title", "输入文本")).setView(input)
            .setPositiveButton("确定") { _, _ ->
                accepted = true
                Native.textResult(true, input.text.toString())
            }
            .setNegativeButton("取消", null)
            .setOnDismissListener {
                textDialog = null
                if (!accepted) Native.textResult(false, "")
            }.show()
        input.requestFocus()
        textDialog?.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }

    @Deprecated("Fallback for the player with Android predictive back disabled")
    override fun onBackPressed() {
        if (!started) {
            end()
            return
        }
        if (!acceptsGameInput) return
        if (legacyHost) Native.padReleaseAll()
        val dialog = AlertDialog.Builder(this)
            .setTitle("游戏菜单")
            .setItems(arrayOf("画面方向 / 镜像校正")) { _, _ -> chooseCorrection() }
            .setNegativeButton("返回游戏", null)
            .setPositiveButton("停止（不会自动存档）") { _, _ -> exitGame() }
            .setOnDismissListener { quitDialog = null }
        if (legacyHost) dialog.setNeutralButton("创建私有存档备份") { _, _ -> Native.menuExport() }
        quitDialog = dialog.show()
    }

    override fun onDestroy() {
        quitDialog?.dismiss()
        correctionDialog?.dismiss()
        textDialog?.dismiss()
        if (started) {
            if (legacyHost) {
                getSystemService(InputManager::class.java).unregisterInputDeviceListener(this)
                Native.padReleaseAll()
            }
            if (::presentation.isInitialized) presentation.detachTarget() else Native.setSurface(null)
        }
        super.onDestroy()
        if (isFinishing) end()
    }

    private fun end() {
        if (shuttingDown) return
        shuttingDown = true
        finish()
        Handler(Looper.getMainLooper()).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 300)
    }
}
