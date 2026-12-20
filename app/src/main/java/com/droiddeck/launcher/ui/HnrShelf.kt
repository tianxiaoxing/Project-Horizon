package com.droiddeck.launcher.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hnr.experimental.HnrPlatform
import org.projecthorizon.library.GameCore
import org.projecthorizon.library.HnrRuntime

@Composable
internal fun HnrShelf(canTest: Boolean) {
    val context = LocalContext.current
    val library = LocalGameLibrary.current ?: return
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val gamePicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null && canTest && !busy) scope.launch {
            busy = true
            try {
                val game = withContext(Dispatchers.IO) {
                    val result = HnrRuntime.game(uri, HnrRuntime.name(context, uri))
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    result
                }
                val entry = game.entries.single()
                val merged = GameCore.reconcile(library.games, listOf(game)).first { entry in it.entries }
                check(library.save(merged)) { "无法保存游戏入口" }
                library.refreshSources()
                status = "已加入 Switch 游戏库 · " + merged.title
            } catch (e: SecurityException) {
                status = "文件授权无法保留，请从系统文件管理器重新选择原文件"
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                status = e.message ?: "添加游戏失败"
            } finally {
                busy = false
            }
        }
    }
    val setupPicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null && canTest && !busy) scope.launch {
            busy = true
            try {
                status = withContext(Dispatchers.IO) {
                    HnrPlatform.configure(context, uri, HnrRuntime.name(context, uri))
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                status = e.message ?: "运行资料导入失败"
            } finally {
                busy = false
            }
        }
    }
    HorizonWorkspaceSection("HNR 0.40 · 直读原文件（实验性）") {
        Text("从游戏库启动 XCI / NSP，无需 nx2Arm 转换。请保留原文件。首次使用请分别导入自己的运行配置和固件，存档与其他环境独立。")
        Actions {
            SecondaryButton("添加 XCI / NSP", enabled = canTest && !busy) { gamePicker.launch(arrayOf("*/*")) }
            SecondaryButton("导入配置或固件", enabled = canTest && !busy) { setupPicker.launch(arrayOf("*/*")) }
        }
        if (busy) Text("正在导入…") else if (status.isNotBlank()) Text(status)
    }
}
