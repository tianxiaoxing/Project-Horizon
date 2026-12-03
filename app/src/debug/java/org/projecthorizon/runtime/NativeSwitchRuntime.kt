package org.projecthorizon.runtime

import android.app.Application
import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File

internal object NativeSwitchRuntime {
    data class GraphicsResult(val passed: Boolean, val evidence: String)

    @Synchronized
    fun verifyHost(): String {
        System.loadLibrary("dmhost")
        check(nativeProbe(-1) == 1) { "Invalid route accepted" }
        repeat(2) {
            check(nativeProbe(0) == 0) { "Host initialization or release failed" }
        }
        return "load=ok invalid_route=rejected initialization=ok release=ok reinitialize=ok"
    }

    @Synchronized
    fun verifyGraphics(context: Context): GraphicsResult {
        // The native timeout path exits this process without waiting on a hung driver.
        check(Application.getProcessName() == "${context.packageName}:switch_probe")
        return runCatching {
            val host = verifyHost()
            val first = nativeGraphics(false)
            val injected = nativeGraphics(true)
            val second = nativeGraphics(false)
            fun passed(report: String) = report.endsWith("result=0 closed=1")
            val recovered = injected.endsWith("result=-4 closed=1") &&
                "injected loss before submit" in injected
            GraphicsResult(passed(first) && recovered && passed(second),
                "host=$host\nfirst:\n$first\ninjection:\n$injected\nsecond:\n$second")
        }.getOrElse { GraphicsResult(false, it.stackTraceToString()) }.also { result ->
            val status = if (result.passed) "passed" else "failed"
            val file = AtomicFile(File(context.filesDir, "switch-vulkan-status"))
            val out = file.startWrite()
            try {
                out.write(status.toByteArray(Charsets.UTF_8))
                file.finishWrite(out)
            } catch (error: Exception) {
                file.failWrite(out)
                Log.w("HorizonVulkan", "Could not save the graphics result", error)
            }
            Log.i("HorizonVulkan", result.evidence)
        }
    }

    private external fun nativeProbe(player: Int): Int
    private external fun nativeGraphics(inject: Boolean): String
}