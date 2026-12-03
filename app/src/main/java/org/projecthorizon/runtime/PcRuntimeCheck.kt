package org.projecthorizon.runtime

import android.content.Context
import com.droiddeck.launcher.runtime.GuestCommand
import com.droiddeck.launcher.runtime.LinuxRuntime
import com.droiddeck.launcher.runtime.LinuxRuntimeInstaller
import com.droiddeck.launcher.session.SessionPhase
import com.droiddeck.launcher.session.SessionState
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object PcRuntimeCheck {
    enum class Outcome { PASSED, FAILED, CANCELLED, TIMED_OUT, INTERRUPTED }
    enum class Progress { IDLE, RUNNING, CANCELLING }
    data class Result(val outcome: Outcome, val code: Int, val timestamp: Long)
    enum class Start { STARTED, BUSY, MISSING }

    private val worker = Executors.newSingleThreadExecutor()
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private const val CHECK_REVISION = 2
    private val gnuVersion = Regex("^(?:gnu)?uname \\(GNU coreutils\\) .+$")
    private val mutableProgress = MutableStateFlow(Progress.IDLE)
    val progress = mutableProgress.asStateFlow()
    private val mutableResult = MutableStateFlow<Result?>(null)
    val result = mutableResult.asStateFlow()
    private var cancellation: AtomicBoolean? = null

    private fun prefs(context: Context) = context.getSharedPreferences("pc-runtime-check", Context.MODE_PRIVATE)

    @Synchronized
    fun restore(context: Context) {
        if (mutableProgress.value != Progress.IDLE || mutableResult.value != null) return
        val stored = prefs(context)
        if (stored.getInt("revision", 0) != CHECK_REVISION) return
        val outcome = stored.getString("outcome", null)?.let { saved ->
            Outcome.entries.firstOrNull { it.name == saved }
        }
        if (stored.getBoolean("inFlight", false)) {
            finish(context, Result(Outcome.INTERRUPTED, -1, System.currentTimeMillis()))
        } else if (outcome != null) {
            mutableResult.value = Result(outcome, stored.getInt("code", -1), stored.getLong("at", 0))
        }
    }

    @Synchronized
    fun start(context: Context): Start {
        if (cancellation != null || LinuxRuntimeInstaller.isBusy() || SessionState.running ||
            SessionState.phase !in setOf(SessionPhase.IDLE, SessionPhase.FAILED)
        ) return Start.BUSY
        if (!LinuxRuntime.isInstalled(context)) return Start.MISSING
        val app = context.applicationContext
        val stop = AtomicBoolean(false)
        cancellation = stop
        mutableProgress.value = Progress.RUNNING
        prefs(app).edit().putInt("revision", CHECK_REVISION).putBoolean("inFlight", true).apply()
        worker.execute {
            val timedOut = AtomicBoolean(false)
            val deadline = timer.schedule({
                if (stop.compareAndSet(false, true)) timedOut.set(true)
            }, 25, TimeUnit.SECONDS)
            var confirmedGnu = false
            var confirmedArchitecture = false
            var code = -1
            try {
                code = GuestCommand.run(
                    app, listOf("/usr/bin/timeout", "-k", "3", "12", "/bin/sh", "-c", """
                        export LC_ALL=C
                        uname=/usr/bin/uname
                        if [ -x /usr/bin/gnuuname ]; then uname=/usr/bin/gnuuname; fi
                        "${'$'}uname" --version && "${'$'}uname" -sm
                    """.trimIndent()),
                    logName = "horizon-pc-check", cancelled = stop,
                ) { line ->
                    val output = line.trim()
                    if (gnuVersion.matches(output)) confirmedGnu = true
                    if (output == "Linux aarch64") confirmedArchitecture = true
                }
            } catch (error: Exception) {
                android.util.Log.w("HorizonPc", "Guest check failed", error)
            } finally {
                deadline.cancel(false)
                val outcome = when {
                    timedOut.get() || code == 124 -> Outcome.TIMED_OUT
                    stop.get() -> Outcome.CANCELLED
                    code == 0 && confirmedGnu && confirmedArchitecture -> Outcome.PASSED
                    else -> Outcome.FAILED
                }
                finish(app, Result(outcome, code, System.currentTimeMillis()))
            }
        }
        return Start.STARTED
    }

    @Synchronized
    fun cancel() {
        cancellation?.let {
            it.set(true)
            mutableProgress.value = Progress.CANCELLING
        }
    }

    @Synchronized
    private fun finish(context: Context, result: Result) {
        prefs(context).edit().putBoolean("inFlight", false).putString("outcome", result.outcome.name)
            .putInt("code", result.code).putLong("at", result.timestamp).apply()
        mutableResult.value = result
        cancellation = null
        mutableProgress.value = Progress.IDLE
    }

    fun running() = progress.value != Progress.IDLE
}
