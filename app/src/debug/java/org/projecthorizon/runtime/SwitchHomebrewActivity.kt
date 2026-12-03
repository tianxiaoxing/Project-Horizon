package org.projecthorizon.runtime

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.droiddeck.launcher.FrontEndActivity
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

class SwitchHomebrewActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val label = TextView(this).apply {
            text = "正在验证 2048 原始 NRO 的启动…"
            textSize = 22f
        }
        System.loadLibrary("horizon_homebrew")
        var started = false
        val screen = SurfaceView(this).apply {
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    nativeSurface(holder.surface)
                    if (!started) {
                        started = true
                        runGuest(label)
                    }
                }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                override fun surfaceDestroyed(holder: SurfaceHolder) = nativeSurface(null)
            })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(label)
            addView(screen, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(Button(this@SwitchHomebrewActivity).apply {
                text = "停止并返回 Gaming Home"
                setOnClickListener { stop() }
            })
        })
    }

    private fun runGuest(label: TextView) {
        thread(name = "SwitchHomebrew") {
            val result = runCatching {
                val dir = File(filesDir, "switch/homebrew-2048")
                val expected = mapOf("main.patched.bin" to "a86bcf9f98b9aa35240be19c80127dce3958814de5be13a29a48ddd57ba85551",
                    "main.fixups.tsv" to "229369fd3aefe4ed5a1311120e5e120e851a86fd92f780f1bc0dce5f296d8818",
                    "main.gates.tsv" to "0be6313660d44aa5de17eb541555fd51043e686402234201fe225bf57789124b",
                    "main.obs.tsv" to "d8c1b2ed0969ac2ee9390e62b230c22234b7116b698660465db5030c1e25ac16")
                for ((name, hash) in expected) {
                    val input = File(dir, name)
                    check(input.isFile && input.canonicalFile.parentFile == dir.canonicalFile) {
                        "缺少已审查的 2048 调试输入"
                    }
                    val digest = MessageDigest.getInstance("SHA-256").digest(input.readBytes())
                    check(digest.joinToString("") { "%02x".format(it) } == hash) { "调试输入校验失败" }
                }
                val input = File(dir, "2048-original.nro")
                check(input.isFile && input.canonicalFile.parentFile == dir.canonicalFile &&
                    input.length() == 7_817_135L) { "缺少已校验的只读资源输入" }
                val original = input.inputStream().use { it.readNBytes(7_817_136) }
                val digest = MessageDigest.getInstance("SHA-256").digest(original)
                check(digest.joinToString("") { "%02x".format(it) } ==
                    "51f6588000d899c58faadc4443f9550f4e4bcc93719fabb3dc0537ec11037ff5") {
                    "原版 NRO 校验失败"
                }
                val font = assets.open("horizon-font/DejaVuSans.ttf").use { it.readNBytes(1_048_577) }
                check(font.size <= 1_048_576)
                nativeExecute(dir.absolutePath, original, font)
            }
            runOnUiThread {
                if (!isFinishing) label.text = result.fold(
                    { code ->
                        if (code in 0x1000..0x10ff) "2048 已执行，缺少系统调用 0x${(code and 0xff).toString(16)}。"
                        else if (code == 0x2026) "2048 Applet 启动诊断已停止。详见 native.log。"
                        else "2048 启动诊断退出，状态 $code。详见 native.log。"
                    },
                    { it.message ?: "启动诊断失败" },
                )
            }
        }
    }

    @Deprecated("Horizon debug session owns back navigation")
    override fun onBackPressed() = stop()

    private fun stop() {
        startActivity(Intent(this, FrontEndActivity::class.java)
            .setAction(FrontEndActivity.ACTION_GAMING_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finishAndRemoveTask()
        Process.killProcess(Process.myPid())
    }

    private external fun nativeSurface(surface: Surface?)
    private external fun nativeExecute(directory: String, original: ByteArray, font: ByteArray): Int
}
