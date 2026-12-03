package com.nx.android.data

import android.content.Context
import android.util.Log
import com.nx.android.core.storage.AppPaths
import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.domain.environment.GuestProcessLauncher
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import org.projecthorizon.sx.SxGuest

/** The bundled ARM64 Python and porting tools run inside Horizon's PRoot environment. */
class Env(private val ctx: Context, private val paths: AppPaths) : EnvironmentSetup, GuestProcessLauncher {
    companion object {
        private const val TAG = "Nx2aEnv"
        const val VERSION = "v0.4.1-alpha04"
    }

    private fun asset(name: String) = ctx.assets.open("horizon/sx-builds/$name")

    private val files = paths.files
    private val rootfs = paths.rootfs
    private val tool = paths.tool
    private val home = paths.home
    private val nxHome = paths.nxHome
    private val tmp = paths.tmp
    private val dotnetHome = File(nxHome, "toolchains/dotnet")
    private val python = File(rootfs, "usr/bin/python3.13")
    private val interpPath = "$rootfs/usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"
    private val stampFile = File(files, ".nx2a-build")
    private val stamp by lazy { asset("build-id").bufferedReader().use { it.readText().trim() } }

    private val toolsUnpacked: Boolean
        get() = python.isFile && File(tool, "porter/phone_cli.py").isFile &&
            File(tool, "toolchain/clang/bin/clang").canExecute() &&
            File(dotnetHome, "dotnet").canExecute()

    override val ready: Boolean
        get() = toolsUnpacked && stampFile.isFile && stampFile.readText().trim() == stamp

    override fun guestEnv(): MutableMap<String, String> {
        home.mkdirs()
        tmp.mkdirs()
        nxHome.mkdirs()
        return mutableMapOf(
            "PATH" to "$tool/toolchain/clang/bin:$tool/toolchain/bin:$rootfs/usr/bin",
            "HOME" to home.absolutePath,
            "TMPDIR" to tmp.absolutePath,
            "PYTHONHOME" to "$rootfs/usr",
            "PYTHONPATH" to "$tool/pylibs",
            "LD_LIBRARY_PATH" to "$rootfs/usr/lib/aarch64-linux-gnu:$rootfs/usr/lib",
            "SSL_CERT_FILE" to "$rootfs/etc/ssl/certs/ca-certificates.crt",
            "NX2A_HOME" to nxHome.absolutePath,
            "NX2A_NDK" to "$tool/toolchain/ndk",
            "NX2A_REPO" to tool.absolutePath,
            "NX2A_TOOLCHAIN" to "$tool/toolchain",
            "NX2A_ON_DEVICE" to "1",
            "NX2A_NX_EXTRACT" to "$tool/tools/nx_extract",
            "NX2A_WORK" to paths.work.absolutePath,
            "NX2A_RUNTIMES" to paths.runtimes.absolutePath,
            "PYTHONUNBUFFERED" to "1",
            "PYTHONIOENCODING" to "utf-8",
            "DOTNET_ROOT" to dotnetHome.absolutePath,
            "DOTNET_SYSTEM_GLOBALIZATION_INVARIANT" to "1",
            "DOTNET_EnableWriteXorExecute" to "0",
            "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
            "DOTNET_SKIP_FIRST_TIME_EXPERIENCE" to "1",
            "NUGET_PACKAGES" to "$nxHome/nuget",
        )
    }

    @Synchronized
    override fun guest(args: List<String>, extra: Map<String, String>): Process {
        refreshTools()
        return SxGuest.start(ctx, rootfs, tool, args, guestEnv() + extra)
    }

    @Synchronized
    override fun refreshTools() {
        if (!ready) unpack {}
    }

    @Synchronized
    @OptIn(ExperimentalPathApi::class)
    override fun unpack(onStep: (String) -> Unit) {
        fun step(message: String) {
            Log.i(TAG, message)
            onStep(message)
        }
        if (ready) {
            step("检查 $VERSION")
            checkGuest()
            return
        }
        // Replace the packaged tools together. Workspaces, profiles, installed runtimes and saves
        // live outside these three directories. A partial extraction never gets a build stamp.
        step("解包 nx2Arm $VERSION")
        require(stamp.isNotEmpty()) { "nx2Arm payload stamp is missing" }
        Files.deleteIfExists(stampFile.toPath())
        for ((name, directory) in listOf("rootfs" to rootfs, "tools" to tool, "dotnet" to dotnetHome)) {
            step("解包 $name")
            directory.toPath().deleteRecursively()
            asset("$name.pkg").use { raw ->
                GZIPInputStream(raw).use { Tar.unpack(it, directory) }
            }
        }
        check(toolsUnpacked) { "The bundled nx2Arm toolchain is incomplete or cannot be executed" }
        step("配置解释器与工具链")
        patchInterpreters()
        runGuestScript(listOf(File(tool, "tools/fix_globalization.py").path, dotnetHome.path), "globalization")
        step("检查 $VERSION")
        checkGuest()
        stampFile.writeText(stamp)
    }

    @Synchronized
    @OptIn(ExperimentalPathApi::class)
    override fun reset() {
        Files.deleteIfExists(stampFile.toPath())
        for (directory in listOf(rootfs, tool, nxHome, home, tmp)) {
            directory.toPath().deleteRecursively()
        }
    }

    override var lastCheck: String = ""
        private set

    private fun checkGuest() {
        lastCheck = runGuestScript(listOf(
            "-c",
            "import sys, lz4.block, capstone, porter.phone_cli; print('guest ok', sys.version.split()[0])",
        ), "Python and porter")
        check(lastCheck.contains("guest ok")) { "nx2Arm tool check did not return a result" }
    }

    override fun patchInterpreters() {
        val script = File(tool, "tools/patch_interp.py")
        val targets = listOf(File(tool, "toolchain"), File(rootfs, "usr/bin"), File(rootfs, "usr/sbin"),
            dotnetHome, File(tool, "tools/nx_extract"))
        for (target in targets.filter { it.isDirectory }) {
            runGuestScript(listOf(script.path, target.path, interpPath), "interpreter ${target.name}")
        }
    }

    private fun runGuestScript(args: List<String>, name: String): String {
        val process = SxGuest.start(ctx, rootfs, tool, args, guestEnv())
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val code = process.waitFor()
        if (code != 0) throw IOException("nx2Arm $name failed ($code): ${output.takeLast(600)}")
        Log.i(TAG, "$name: ${output.takeLast(300)}")
        return output
    }
}
