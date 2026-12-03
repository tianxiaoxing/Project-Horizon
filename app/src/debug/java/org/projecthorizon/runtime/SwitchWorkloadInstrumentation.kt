package org.projecthorizon.runtime

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle

class SwitchWorkloadInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = runCatching {
            lateinit var workload: SwitchWorkloadActivity
            runOnMainSync { workload = SwitchWorkloadActivity() }
            workload.diagnostic(targetContext)
        }
        val evidence = result.fold({ it }, { it.stackTraceToString() })
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", "\n$evidence\n")
        })
    }
}