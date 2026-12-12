package com.droiddeck.launcher.ui

import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.droiddeck.launcher.FrontEndActivity
import com.droiddeck.launcher.core.DeviceSupport
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionService
import com.droiddeck.launcher.session.SessionSnapshots
import com.droiddeck.launcher.session.SessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
internal fun HorizonSaveSession(modifier: Modifier) {
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(SessionPrefs.sessionSnapshots(ctx)) }
    val saving = SessionState.savingSnapshot
    val ready = SessionState.snapshotsOn && SessionState.firstFrameSeen
    SettingsGroup("整机会话快照 · 实验") {
        SettingsRow("Steam 会话", when {
            saving -> "正在写入存储，请保持应用在前台"
            ready -> "保存运行中的游戏和 Steam，稍后从 PC 页恢复。"
            enabled -> "下次启动 Steam 时生效。需要原生用户空间和直连 Vulkan。"
            else -> "开启后需重新启动 Steam 才能保存整段会话。"
        }) {
            DrawerOutlineButton(when {
                saving -> "写入 " + (SessionState.snapshotProgress * 100).toInt() + "%"
                ready -> "保存并退出"
                enabled -> "取消启用"
                else -> "下次启用"
            }, modifier = modifier, progress = SessionState.snapshotProgress.takeIf { saving }) {
                if (!saving) {
                    if (ready) ask = true else {
                        enabled = !enabled
                        SessionPrefs.setSessionSnapshots(ctx, enabled)
                    }
                }
            }
        }
    }
    if (ask) SnapshotConfirm("保存并结束 Steam 会话？", "至少需要 3 GiB 可用空间，实际占用取决于游戏。写入期间会结束游戏，失败也可能丢失进度。请先在游戏内存档。", "保存并退出", { ask = false }) {
        ask = false
        ctx.startService(Intent(ctx, SessionService::class.java).setAction(SessionService.ACTION_SAVE_SNAPSHOT))
    }
}

@Composable
private fun SnapshotConfirm(title: String, detail: String, label: String, cancel: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = cancel, title = { Text(title) }, text = { Text(detail) },
        confirmButton = { TextButton(onClick = confirm) { Text(label) } },
        dismissButton = { TextButton(onClick = cancel) { Text("取消") } })
}

@Composable
internal fun HorizonSnapshotSection(s: FrontEndState) {
    val ctx = LocalContext.current
    val activity = ctx.findActivity() as? FrontEndActivity
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(SessionPrefs.sessionSnapshots(ctx)) }
    var slots by remember { mutableStateOf(emptyList<SessionSnapshots.Saved>()) }
    var remove by remember { mutableStateOf<SessionSnapshots.Saved?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val blocked = s.busy || s.sessionRunning || SessionState.running || SessionState.savingSnapshot
    val compatible = SessionPrefs.nativeUserland(ctx) && !DeviceSupport.vkBridge(ctx)
    LaunchedEffect(blocked, refresh, SessionState.snapshotSaves) {
        enabled = SessionPrefs.sessionSnapshots(ctx)
        slots = withContext(Dispatchers.IO) { SessionSnapshots.all(ctx) }
    }
    HorizonWorkspaceSection("Steam 整机会话快照 · 实验") {
        Text(when {
            !compatible -> "需要开启原生用户空间，并关闭 Vulkan 桥接。仅支持 Steam 会话。"
            blocked -> "请在 Steam 侧栏的「会话」中保存并退出。"
            enabled -> "下次启动 Steam 后，在侧栏「会话」中保存。恢复后原快照失效，请及时存档。"
            else -> "把游戏和 Steam 一起存到本机，稍后继续。仅限当前构建，更新前请先在游戏中存档。"
        })
        SecondaryButton(if (enabled) "关闭快照" else "启用快照", enabled = !blocked && (compatible || enabled)) {
            enabled = !enabled
            SessionPrefs.setSessionSnapshots(ctx, enabled)
        }
        SessionState.snapshotFailure?.let { Text("上次保存失败 · " + it) }
        slots.forEach { slot ->
            key(slot.id) {
                val title = slot.gameTitle ?: slot.gameId?.let { "Steam · " + it } ?: "Steam"
                Text(title + " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(Date(slot.savedAt)) + " · " + Formatter.formatFileSize(ctx, slot.bytes))
                Actions {
                    SecondaryButton("恢复会话", enabled = !blocked && compatible) {
                        if (activity?.restoreSnapshot(slot.id) != true)
                            Toast.makeText(ctx, "暂时无法恢复，请检查运行环境或稍后重试", Toast.LENGTH_SHORT).show()
                    }
                    SecondaryButton("删除快照", enabled = !blocked) { remove = slot }
                }
            }
        }
    }
    remove?.let { slot ->
        SnapshotConfirm("删除这份快照？", "快照中的未存档进度将丢失，游戏文件和游戏内存档会保留。", "删除", { remove = null }) {
            remove = null
            scope.launch {
                val removed = withContext(Dispatchers.IO) { SessionSnapshots.purge(ctx, slot.id) }
                if (!removed) Toast.makeText(ctx, "快照正在使用或删除失败", Toast.LENGTH_SHORT).show()
                refresh++
            }
        }
    }
}
