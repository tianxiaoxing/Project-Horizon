package org.projecthorizon.library

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import java.util.Locale

internal object EdenLaunch {
    const val PACKAGE = "dev.eden.eden_emulator"
    private val component = ComponentName(PACKAGE, "org.yuzu.yuzu_emu.activities.EmulationActivity")

    fun available(context: Context) = try {
        context.packageManager.getActivityInfo(component, 0).let {
            it.exported && it.enabled && it.applicationInfo.enabled && it.permission == null
        }
    } catch (_: PackageManager.NameNotFoundException) { false }
      catch (_: SecurityException) { false }

    fun original(game: Game, ports: List<EmbeddedPort>): Uri? {
        val files = game.entries.mapNotNull { entry ->
            when (entry.runtime) {
                GameRuntime.HNR -> HnrRuntime.source(entry)
                GameRuntime.EMBEDDED_SWITCH -> ports.firstOrNull { it.entry == entry }?.original
                else -> null
            }
        }.filter(::isDocument).distinct()
        // Two different dumps of a title may refer to different versions. Let the player pick.
        return files.singleOrNull()
    }

    private fun isDocument(uri: Uri) = uri.scheme == "content" && !uri.authority.isNullOrEmpty() &&
        (!DocumentsContract.isTreeUri(uri) || "document" in uri.pathSegments)

    fun intent(uri: Uri, displayName: String): Intent {
        require(isDocument(uri)) { "请在系统文件选择器中选择单个文件" }
        require(displayName.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("nro", "xci", "nsp")) {
            "请选择 NRO、XCI 或 NSP 原文件"
        }
        return Intent("android.nfc.action.TECH_DISCOVERED", uri).setComponent(component).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("Horizon: one selected game", uri)
        }
    }
}
