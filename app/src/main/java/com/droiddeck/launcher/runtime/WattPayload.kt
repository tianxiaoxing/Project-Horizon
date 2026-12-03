package com.droiddeck.launcher.runtime

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.droiddeck.launcher.core.FileUtils
import com.droiddeck.launcher.core.TarZst
import java.io.File
import java.io.IOException

internal object WattPayload {
    private const val TAG = "WattPayload"
    private const val VERSION = "3.3.0-4"
    private const val ARCHIVE = "watt-toolkit-3.3.0-aarch64.tar.zst"
    private const val VERSION_FILE = ".horizon-watt-version"
    private val executables = listOf("Steam++", "modules/Accelerator/Steam++.Accelerator",
        "horizon/watt-session", "horizon/bin/Xvfb", "horizon/bin/certutil-real",
        "horizon/bin/certutil", "horizon/bin/pkexec", "horizon/watt-compat.so")

    val desktopFiles = listOf(
        "watt/watt-start" to "usr/local/bin/horizon-watt",
        "watt/watt.desktop" to "usr/share/applications/horizon-watt.desktop",
    )

    private fun assets(context: Context): Array<out String> = try {
        context.assets.list("watt").orEmpty()
    } catch (e: IOException) {
        Log.w(TAG, "Could not read bundled Watt Toolkit assets", e)
        emptyArray()
    }

    private fun hasLaunchers(assets: Array<out String>): Boolean =
        desktopFiles.all { (asset, _) -> asset.substringAfter('/') in assets }

    fun isBundled(context: Context): Boolean = assets(context).let { ARCHIVE in it && hasLaunchers(it) }

    fun stage(context: Context, root: File): Boolean {
        val assets = assets(context)
        if (ARCHIVE !in assets) return false
        if (!hasLaunchers(assets)) {
            Log.w(TAG, "Bundled Watt Toolkit launcher files are incomplete")
            return false
        }

        val base = File(root, "opt/horizon-watt")
        val app = File(base, "app")
        val staging = File(base, ".app-staged")
        val previous = File(base, ".app-previous")
        try {
            if (previous.exists() && !app.exists()) {
                check(previous.renameTo(app)) { "Could not restore the previous Watt Toolkit" }
            }
            if (FileUtils.readString(File(app, VERSION_FILE)) == VERSION && complete(app)) {
                FileUtils.delete(previous)
                return true
            }

            FileUtils.delete(staging)
            check(staging.mkdirs()) { "Could not create the Watt Toolkit staging directory" }
            check(TarZst.extractAsset(context, "watt/$ARCHIVE", staging) && complete(staging)) {
                "Bundled Watt Toolkit archive is incomplete"
            }
            check(FileUtils.writeString(File(staging, VERSION_FILE), VERSION)) {
                "Could not record the installed Watt Toolkit version"
            }

            FileUtils.delete(previous)
            if (app.exists()) check(app.renameTo(previous)) { "Could not set aside the previous Watt Toolkit" }
            if (!staging.renameTo(app)) {
                if (previous.exists() && !previous.renameTo(app)) Log.e(TAG, "Could not restore the previous Watt Toolkit")
                error("Could not install the bundled Watt Toolkit")
            }
            FileUtils.delete(previous)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "Could not stage Watt Toolkit", e)
            return false
        } finally {
            FileUtils.delete(staging)
        }
    }

    private fun complete(directory: File): Boolean = executables.all { relative ->
        val file = File(directory, relative)
        file.isFile && file.length() > 0 && (Os.stat(file.path).st_mode and OsConstants.S_IXUSR) != 0
    }
}
