package org.projecthorizon.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import org.hnr.experimental.HnrPlatform
import com.droiddeck.launcher.core.AppUiPrefs

internal object HnrRuntime {
    private val idInName = Regex("(?i)(?<![a-f0-9])01[a-f0-9]{14}(?![a-f0-9])")

    fun name(context: Context, uri: Uri): String {
        require(uri.scheme == "content")
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: error("无法读取文件名")
    }

    fun game(uri: Uri, name: String): Game {
        val format = name.substringAfterLast('.').uppercase()
        require(uri.scheme == "content" && format in listOf("XCI", "NSP")) { "请选择 XCI 或 NSP 原文件" }
        val title = name.substringBeforeLast('.')
        return GameCore.discovered(GamePlatform.SWITCH, idInName.findAll(title).singleOrNull()?.value, title,
            LaunchEntry(GameRuntime.HNR, "$format|$uri"))
    }

    fun source(entry: LaunchEntry): Uri = Uri.parse(entry.target.substringAfter('|'))

    fun uses(game: Game, original: Uri): Boolean = game.entries.any {
        if (it.runtime != GameRuntime.HNR) return@any false
        val other = source(it)
        other == original || (other.authority == original.authority && other.pathSegments.contains("document") &&
            original.pathSegments.contains("document") &&
            DocumentsContract.getDocumentId(other) == DocumentsContract.getDocumentId(original))
    }

    fun intent(context: Context, title: String, entry: LaunchEntry): Intent {
        val format = entry.target.substringBefore('|')
        require(HnrPlatform.available && entry.runtime == GameRuntime.HNR && format in listOf("XCI", "NSP"))
        return Intent().setClassName(context.packageName, "org.hnr.experimental.RetailActivity")
            .setData(source(entry)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra("format", format).putExtra("title", title).putExtra("graphics", 3)
            .putExtra("player", 0).putExtra("dark", true)
            .putExtra("y700Handheld", AppUiPrefs.y700Profile(AppUiPrefs.handheldMode(context)))
            .putExtra("y700Performance", AppUiPrefs.y700Performance(context))
    }
}
