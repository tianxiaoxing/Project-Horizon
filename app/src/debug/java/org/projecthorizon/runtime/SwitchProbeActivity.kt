package org.projecthorizon.runtime

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.droiddeck.launcher.R

class SwitchProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val back = Button(this).apply {
            setText(R.string.mode_back)
            setOnClickListener { finish() }
        }
        val output = TextView(this).apply {
            setText(R.string.horizon_switch_running)
            setTextIsSelectable(true)
        }
        column.addView(back)
        column.addView(output)
        setContentView(ScrollView(this).apply { addView(column) })
        Thread({
            val result = runCatching { NativeSwitchRuntime.verifyGraphics(this).evidence }
                .getOrElse { it.stackTraceToString() }
            runOnUiThread { if (!isFinishing && !isDestroyed) output.text = result }
        }, "switch-vulkan-probe").start()
    }
}