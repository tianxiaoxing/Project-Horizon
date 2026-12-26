package com.droiddeck.launcher.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.projecthorizon.library.*

@Composable private fun installedEden(): Boolean {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var installed by remember(context) { mutableStateOf(EdenLaunch.available(context)) }
    DisposableEffect(context, owner) {
        val listener = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) installed = EdenLaunch.available(context)
        }
        owner.lifecycle.addObserver(listener)
        onDispose { owner.lifecycle.removeObserver(listener) }
    }
    return installed
}

@Composable internal fun EdenEntryButton(game: Game, ports: List<EmbeddedPort>) {
    if (game.entries.none { it.runtime == GameRuntime.HNR || it.runtime == GameRuntime.EMBEDDED_SWITCH }) return
    if (!installedEden()) return
    val uri = remember(game.entries, ports) { EdenLaunch.original(game, ports) }
    EdenFileButton(true, game.id, uri)
}

@Composable private fun EdenFileButton(enabled: Boolean, gameId: String?, original: Uri?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { context.getSharedPreferences("horizon-eden-links", Context.MODE_PRIVATE) }
    var saved by remember(gameId) { mutableStateOf(gameId?.let { prefs.getString(it, null) }?.let(Uri::parse)) }
    var invalidOriginal by remember(original, gameId) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember(gameId) { mutableStateOf("") }
    fun launch(uri: Uri, picked: Boolean) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            var opening = false
            try {
                val i = withContext(Dispatchers.IO) {
                    val name = HnrRuntime.name(context, uri)
                    val launchIntent = EdenLaunch.intent(uri, name)
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { } ?: error("无法读取所选文件")
                    launchIntent
                }
                opening = true
                context.startActivity(i)
                if (picked && gameId != null) {
                    try {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        prefs.edit().putString(gameId, uri.toString()).apply()
                        saved = uri
                    } catch (_: SecurityException) {
                        prefs.edit().remove(gameId).apply()
                        saved = null
                        message = "文件提供方仅允许本次读取，下次请重新选文件。"
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!opening && !picked) {
                    if (saved == uri && gameId != null) { prefs.edit().remove(gameId).apply(); saved = null }
                    if (uri == original) invalidOriginal = true
                }
                message = when {
                    e is ActivityNotFoundException -> "未找到 Eden 标准版的游戏入口。"
                    opening -> "无法启动 Eden，请检查安装和文件访问权限。"
                    e is IllegalArgumentException -> "请选择 NRO、XCI 或 NSP 原文件。"
                    else -> "原文件已移动、已删除或授权失效，请重新选文件。"
                }
            } finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { u -> if (u != null) launch(u, true) }
    val direct = saved ?: original?.takeUnless { invalidOriginal }
    fun pick() {
        try {
            picker.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            message = "无法打开系统文件选择器。"
        }
    }
    Actions {
        SecondaryButton(if (direct == null) "选原文件，用 Eden 打开" else "用 Eden 打开原文件",
            enabled = enabled && !busy, modifier = Modifier.testTag("eden-open")) {
            if (direct == null) pick() else launch(direct, false)
        }
        if (gameId != null && direct != null) {
            SecondaryButton("重新选文件", enabled = enabled && !busy, onClick = ::pick)
        }
    }
    if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
}

@Composable internal fun SwitchCompatibilitySection(canUse: Boolean) {
    val context = LocalContext.current
    val present = installedEden()
    var open by rememberSaveable { mutableStateOf(false) }
    HorizonWorkspaceSection("其他运行方式与兼容记录") {
        Text(if (present) "Eden 标准版已安装。仅授予所选文件的读取权限，存档单独管理。"
            else "可选用 Eden 标准版打开原文件。当前未检测到可用入口。")
        if (present) EdenFileButton(canUse, null, null)
        SecondaryButton(if (open) "收起兼容记录" else "查看游戏兼容记录", modifier = Modifier.testTag("switch-compatibility")) { open = !open }
    }
    if (!open) return
    var query by rememberSaveable { mutableStateOf("") }
    val rows = remember(context) {
        try {
            context.assets.open("horizon/compatibility.tsv").bufferedReader(Charsets.UTF_8).use(CompatibilityCatalog::read)
        } catch (e: java.io.IOException) {
            android.util.Log.e("Horizon", "Cannot read Switch compatibility records", e)
            null
        }
    }
    HorizonWorkspaceSection("游戏兼容记录") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val filters = remember(rows) { listOf("全部") + rows.orEmpty().map { it.environment }.distinct() }
            var environment by rememberSaveable { mutableStateOf(0) }
            if (filters.size > 1) SheetChips(filters, environment) { environment = it }
            SearchFilterButton(query, { query = it }, "查游戏或运行环境", label = "搜索兼容记录")
            Text("玩家反馈与实测分别标注。未收录的游戏仍可尝试运行。", style = MaterialTheme.typography.bodySmall)
            val found = rows.orEmpty().filter { (environment == 0 || it.environment == filters.getOrNull(environment)) && it.matches(query) }
            if (rows == null) Text("记录暂时无法读取。")
            else if (found.isEmpty()) Text("暂无匹配记录。")
            for (r in found) {
                val status = when (r.status) {
                    CompatibilityCatalog.State.VERIFIED -> "已实测"
                    CompatibilityCatalog.State.REPORTED_OK -> "反馈可运行 · 未复测"
                    CompatibilityCatalog.State.ISSUE -> "已报告问题"
                    else -> "未测试"
                }
                HorizontalDivider(color = LocalPalette.current.line)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(r.game + " · " + r.environment, style = MaterialTheme.typography.titleSmall)
                    Text(status + " · " + r.note)
                    val details = listOfNotNull(r.version.takeUnless { it == "?" }, r.device.takeUnless { it == "?" },
                        r.source, r.recorded)
                    Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
