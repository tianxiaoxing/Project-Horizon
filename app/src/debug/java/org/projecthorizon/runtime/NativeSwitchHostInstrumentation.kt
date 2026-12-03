package org.projecthorizon.runtime

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle

class NativeSwitchHostInstrumentation : Instrumentation() {
    private var graphics = false

    override fun onCreate(arguments: Bundle?) {
        graphics = arguments?.getString("probe") == "vulkan"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = runCatching {
            if (graphics) NativeSwitchRuntime.verifyGraphics(targetContext)
            else NativeSwitchRuntime.GraphicsResult(true, NativeSwitchRuntime.verifyHost())
        }.getOrElse { NativeSwitchRuntime.GraphicsResult(false, it.stackTraceToString()) }
        val output = Bundle().apply { putString("stream", "\nNativeSwitchRuntime: ${result.evidence}\npassed=${result.passed}\n") }
        finish(if (result.passed) Activity.RESULT_OK else Activity.RESULT_CANCELED, output)
    }
}