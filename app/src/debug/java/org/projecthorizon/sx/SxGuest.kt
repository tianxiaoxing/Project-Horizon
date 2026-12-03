package org.projecthorizon.sx

import android.content.Context
import com.droiddeck.launcher.runtime.LinuxRuntime
import java.io.File

object SxGuest {
    fun scope(context: Context): File {
        val scope = File(context.filesDir.canonicalFile, "switch-runtime")
        check(scope.canonicalFile == scope)
        check(scope.isDirectory || scope.mkdir())
        return scope
    }

    fun start(
        context: Context, root: File, tool: File,
        args: List<String>, environment: Map<String, String>,
    ): Process {
        val scope = scope(context)
        require(root.canonicalFile.parentFile == scope && tool.canonicalFile.parentFile == scope)
        val temp = File(scope, "proot-tmp").apply { mkdirs() }
        val loader = File(root, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1")
        val python = File(root, "usr/bin/python3.13")
        // nx2Arm runs its headless game helper against Android's own Bionic linker.
        val platformBinds = listOf("/system", "/apex", "/vendor", "/odm", "/linkerconfig/ld.config.txt")
            .filter { File(it).canRead() }
            .flatMap { listOf("-b", it) }
        val command = LinuxRuntime.prootPrefix(context, root, tool.path) + listOf(
            "-b", "${scope.path}:${scope.path}", "-b", "/proc", "-b", "/dev/null", "-b", "/dev/urandom",
        ) + platformBinds + listOf(
            loader.path, "--library-path", environment.getValue("LD_LIBRARY_PATH"),
            "--argv0", python.path, python.path,
        ) + args
        val pb = ProcessBuilder(command).directory(tool).redirectErrorStream(true)
        pb.environment().apply {
            clear()
            putAll(environment)
            put("PROOT_LOADER", LinuxRuntime.prootLoader(context).path)
            put("PROOT_TMP_DIR", temp.path)
        }
        return pb.start()
    }
}
