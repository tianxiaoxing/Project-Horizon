package com.droiddeck.launcher.power

import android.content.Context
import java.io.File

/** How DroidDeck is allowed to write clock limits and the fan on this device. */
enum class PowerAccess { SERVICE, ROOT, NONE }

/** Runs short shell commands with the rights the device gives DroidDeck. */
internal interface PowerWriter {
    val access: PowerAccess

    /** One command, one line of output back. Null when it could not run at all. */
    fun exec(command: String): String?

    /** Runs a script a line at a time, packed into as few commands as the writer's size limit allows. */
    fun run(script: String): Boolean {
        var ok = true
        val batch = StringBuilder()
        fun flush() {
            if (batch.isNotEmpty()) {
                if (exec(batch.toString()) == null) ok = false
                batch.setLength(0)
            }
        }
        for (line in script.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            if (batch.isNotEmpty() && batch.length + line.length + 2 > MAX_COMMAND) flush()
            if (batch.isNotEmpty()) batch.append("; ")
            batch.append(line)
        }
        flush()
        return ok
    }

    /** Several files in as few commands as fit; a missing or unreadable file reads as null. [tool] names the reader. */
    fun readMany(paths: List<String>, tool: String = "cat"): Map<String, String?> {
        val out = LinkedHashMap<String, String?>()
        fun command(group: List<String>) = "echo \"" + group.joinToString("|") { "$($tool $it 2>/dev/null)" } + "\""
        var group = ArrayList<String>()
        fun flush() {
            if (group.isEmpty()) return
            val parts = exec(command(group))?.split("|")
            group.forEachIndexed { i, path -> out[path] = parts?.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() } }
            group = ArrayList()
        }
        for (path in paths) {
            if (group.isNotEmpty() && command(group + path).length > MAX_COMMAND) flush()
            group.add(path)
        }
        flush()
        return out
    }

    companion object {
        /** The device service copies a command into a 256-byte buffer, so nothing longer may be sent. */
        const val MAX_COMMAND = 240
    }
}

/** Reads sysfs through the writer, for the nodes an app is not allowed to open. */
internal class PrivilegedSysFs(private val writer: PowerWriter) : SysFs {
    override fun read(path: String): String? = writer.readMany(listOf(path))[path]
    override fun readMany(paths: List<String>): Map<String, String?> = writer.readMany(paths)

    override fun list(path: String): List<String> =
        writer.exec("echo $(ls $path 2>/dev/null)")?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
}

/** Picks how this device lets DroidDeck write. Root is only ever tried after the user has asked for it. */
internal object PowerWriters {
    fun pick(context: Context): PowerWriter? {
        if (context.getSharedPreferences("power", Context.MODE_PRIVATE).getBoolean("root.allowed", false)) {
            RootWriter.open()?.let { return it }
        }
        return null
    }

    /** True when a root helper is on the device, without running it: running it could raise a root prompt. */
    fun rootCouldWork(): Boolean = listOf("/system/xbin/su", "/system/bin/su", "/sbin/su", "/debug_ramdisk/su", "/data/adb/magisk/su")
        .any { File(it).exists() }
}

internal class RootWriter private constructor() : PowerWriter {
    override val access = PowerAccess.ROOT

    override fun exec(command: String): String? = runCatching {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        if (process.waitFor() != 0) return null
        text.lineSequence().firstOrNull()?.trim().orEmpty()
    }.getOrNull()

    /** Root has no command-size limit, so the whole script goes in one shell. */
    override fun run(script: String): Boolean = runCatching {
        val process = ProcessBuilder("su", "-c", "sh").redirectErrorStream(true).start()
        // Attempt each restore even if a previous node failed. Never mask a failed write.
        val body = if (script.startsWith("echo ") || script.startsWith("settings ")) {
            "failed=0\n" + script.lineSequence().filter { it.isNotBlank() }
                .joinToString("\n") { "$it || failed=1" } + "\nexit \$failed\n"
        } else "set -e\n$script\nexit\n"
        process.outputStream.use { it.write(body.toByteArray()) }
        process.inputStream.readBytes()
        process.waitFor() == 0
    }.getOrDefault(false)

    companion object {
        fun open(): RootWriter? = RootWriter().takeIf { it.exec("id")?.contains("uid=0") == true }
    }
}
