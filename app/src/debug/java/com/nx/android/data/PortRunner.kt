package com.nx.android.data

import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.domain.environment.GuestProcessLauncher
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Runs the porter and the doctor: the process handling that used to live in the activity, unchanged in its
 * behavior (one stream for stdout and stderr, the porter's events by line, cancel stops the porter and the
 * tools it started). Every run is one thread; the output goes to [onLine] from that thread.
 */
class PortRunner(
    private val environmentSetup: EnvironmentSetup,
    private val guestLauncher: GuestProcessLauncher,
    private val statusFile: File? = null,
    private val onLine: (String) -> Unit,
) {

    @Volatile private var cancelled = false
    @Volatile private var proc: Process? = null

    fun port(
        gameFile: String, keys: String,
        touch: Boolean, fps60: Boolean, experimental: Boolean,
        aliasHeadroom: Int,
        sharedFont: String = "", firmware: String = "", mtReplay: Boolean = false,
        packDir: String? = null,
        workDir: String? = null,
        runtimeDir: String? = null,
        edgeConfigs: File? = null,
        onExit: ((Int) -> Unit)? = null,
        onEnd: () -> Unit,
    ): Thread {
        val args = portArgs(gameFile, keys, touch, fps60, experimental, aliasHeadroom,
            sharedFont, firmware, mtReplay, edgeConfigs != null)
        val extra = buildMap {
            if (edgeConfigs != null) put("NX2A_CONFIGS", edgeConfigs.absolutePath)
            if (!packDir.isNullOrBlank()) put("NX2A_PACK_DIR", packDir)
            if (!workDir.isNullOrBlank()) put("NX2A_WORK", workDir)
            if (!runtimeDir.isNullOrBlank()) put("NX2A_RUNTIMES", runtimeDir)
        }
        return start(args, onEnd, extra, onExit)
    }

    companion object {
        internal const val MODULE = "porter.phone_cli"

        /**
         * The porter's command line for a port: pure, so the test can check it on the JVM.
         *
         * There is no output folder on the command line: the data pack goes into the app's own folder
         * (the porter's app mode puts it there, whatever the caller says).
         *
         * The extra address space (the alias region): Auto passes nothing, the porter decides by itself
         * (the version the profile was tested with gets none, another one 8 GB).
         *
         * The player's own overrides: the system font (a .ttf; empty = the app's own, which has the CJK
         * glyphs), the firmware dump's system content folder (empty = none) and the multithread replay.
         */
        fun portArgs(gameFile: String, keys: String, touch: Boolean, fps60: Boolean,
                     experimental: Boolean, aliasHeadroom: Int,
                     sharedFont: String = "", firmware: String = "", mtReplay: Boolean = false, edge: Boolean = false): List<String> {
            val args = mutableListOf("-m", MODULE, "port", gameFile, "-k", keys,
                "--progress", "json", "--app", "--language", "system")
            if (edge) args += listOf("--config", "edge")
            if (touch) args += "--touch"
            if (fps60) args += "--fps60"
            if (experimental) args += "--experimental"
            if (aliasHeadroom >= 0) args += listOf("--alias-headroom", aliasHeadroom.toString())
            if (sharedFont.isNotBlank()) args += listOf("--shared-font", sharedFont.trim())
            if (firmware.isNotBlank()) args += listOf("--firmware", firmware.trim())
            if (mtReplay) args += "--mt-replay"
            return args
        }
    }

    /**
     * The tools check: the interpreter paths first (the porter would otherwise report its tools missing from the
     * saved setting). [json] asks for the rows as one JSON array, the form the keys check reads.
     */
    fun doctor(keys: String, json: Boolean, onEnd: () -> Unit): Thread {
        val args = mutableListOf("-m", MODULE, "doctor")
        if (json) args += "--json"
        if (keys.isNotBlank()) args += listOf("-k", keys.trim())
        val t = Thread {
            try {
                onLine("检查工具链")
                environmentSetup.patchInterpreters()
                onLine("已准备工具链")
            } catch (e: Exception) {
                onLine("工具链准备失败")
            }
            start(args, onEnd)
        }
        t.start()
        return t
    }

    /**
     * Imports a package of game profiles into the player's own folder (porter profiles import).
     *
     * The package has to be in the app's own folder: the guest sees the app's files, not the phone's storage, so a package
     * picked on the SD card is copied into the app's folder before it is handed over. The exit code says whether the
     * import worked; the porter's own lines say why it did not.
     */
    fun importProfiles(packageFile: String, stagingHome: File, onEnd: (Int) -> Unit): Thread {
        val args = mutableListOf("-m", MODULE, "profiles", "import", packageFile)
        return start(args, {}, extra = mapOf("NX2A_HOME" to stagingHome.absolutePath), onExit = onEnd)
    }

    private fun start(args: List<String>, onEnd: () -> Unit, extra: Map<String, String> = emptyMap(),
                      onExit: ((Int) -> Unit)? = null): Thread {
        val t = Thread {
            try {
                if (cancelled) return@Thread
                val p = guestLauncher.guest(args, extra = extra)
                proc = p
                if (cancelled) {
                    p.destroyForcibly()
                    return@Thread
                }
                p.inputStream.bufferedReader().forEachLine { onLine(it) }
                val code = runCatching { p.waitFor() }.getOrDefault(-1)
                if (code != 0) onLine(exitLine(code))
                statusFile?.let { writeStatus(it, code) }
                onExit?.invoke(code)
            } catch (e: Exception) {
                onLine("[RED] ${e.message}")
            } finally {
                proc = null
                onEnd()
            }
        }
        t.start()
        return t
    }

    /**
     * How the run ended: the exit code, or the signal that killed it (the system takes the memory when a port
     * grows too big; the JDK reports such a process as 128 + the signal).
     */
    private fun exitLine(code: Int): String {
        val sig = signal(code)
        return if (sig != 0) "进程收到信号 $sig" else "porter 退出码 $code"
    }

    /** The signal that killed the process, 0 when it ended on its own */
    private fun signal(code: Int): Int = if (code in 129..255) code - 128 else 0

    /**
     * The run's end, in a file: the log bundle takes it, so a port the system killed says so (the porter itself
     * had no chance to write anything).
     */
    private fun writeStatus(file: File, code: Int) {
        try {
            file.parentFile?.mkdirs()
            val sig = signal(code)
            val what = if (sig != 0) "killed by signal $sig" else "exit code $code"
            file.writeText("port: $what\ntime: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
        } catch (e: Exception) {
        }
    }

    /** Stops the porter and the tools it started (they are the app's own processes, stopped one by one) */
    fun cancel() {
        cancelled = true
        try { proc?.destroyForcibly() } catch (e: Exception) {
        }
        proc = null
    }
}
