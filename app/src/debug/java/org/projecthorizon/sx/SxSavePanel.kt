package org.projecthorizon.sx

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.ui.PrimaryButton
import com.droiddeck.launcher.ui.SecondaryButton
import com.nx.android.domain.Ported
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.net.ssl.SSLException

internal class SxSavePanel(private val activity: ComponentActivity) {
    private var pack by mutableStateOf<Ported?>(null)
    private var list by mutableStateOf<List<SxSaveStore.Snapshot>>(emptyList())
    private var confirm by mutableStateOf<SxSaveStore.Snapshot?>(null)
    private var info by mutableStateOf("")
    private var working by mutableStateOf(false)
    private var cloud by mutableStateOf(false)
    private var configuring by mutableStateOf(false)
    private var remote by mutableStateOf<List<SxWebDav.Remote>>(emptyList())
    private var autoEnabled by mutableStateOf(false)
    private var autoAvailable by mutableStateOf(false)
    private var queued by mutableStateOf(0)
    private val davSettings by lazy { SxDavSettings(activity.applicationContext) }

    private class Outcome(
        val local: List<SxSaveStore.Snapshot>,
        val message: String,
        val cloud: List<SxWebDav.Remote>? = null,
        val auto: Pair<Boolean, Int>? = null,
    )

    fun open(game: Ported) {
        if (working || pack != null) return
        pack = game
        list = emptyList()
        info = ""
        run("正在读取备份…", "无法读取存档备份") { Outcome(snapshots(), "") }
    }

    fun beforePlay(game: Ported, launchGame: () -> Unit, failure: (String) -> Unit) {
        if (working || SxSessionState.busy(activity) || SessionState.running) return
        working = true
        SxSessionState.saving = true
        activity.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO + NonCancellable) {
                    SxSaveStore(SxGuest.scope(activity), game.titleId).recover()
                    try {
                        SxCompact.prepare(game)
                    } catch (e: Exception) {
                        SxCompact.trim(game)
                        throw e
                    }
                }
                if (!activity.isFinishing && !activity.isDestroyed) launchGame()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                failure(e.message ?: "请检查存档、固定目录和可用空间")
            } finally {
                SxSessionState.saving = false
                working = false
            }
        }
    }

    fun onLibraryResume() {
        activity.lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val config = davSettings.load() ?: return@runCatching
                if (SxAutoSave.titles(SxGuest.scope(activity), config.account).isNotEmpty()) SxSaveSyncJob.schedule(activity)
            }
        }
    }

    fun onPlayerStopped(path: String, title: String, backup: Boolean, onDone: () -> Unit = {}, report: (String) -> Unit) {
        if (working || SxSessionState.saving) {
            onDone()
            return
        }
        working = true
        SxSessionState.saving = true
        activity.lifecycleScope.launch {
            try {
                for (attempt in 1..25) {
                    if (!SxSessionState.playing(activity)) break
                    delay(100)
                }
                if (SxSessionState.playing(activity)) {
                    report("播放器尚未退出。本次可在存档页手动备份。")
                    return@launch
                }
                val (auto, scope) = withContext(Dispatchers.IO + NonCancellable) {
                    val game = SxLibrary.resolve(activity, path, title) ?: return@withContext null
                    try {
                        SxCompact.trim(game)
                    } catch (e: Exception) {
                        android.util.Log.w("Horizon", "Cannot reclaim temporary game files", e)
                        withContext(Dispatchers.Main) { report("临时文件未完全回收，可在游戏卡片点「精简占用」。") }
                    }
                    if (!backup) return@withContext null
                    val config = davSettings.load() ?: return@withContext null
                    val scope = SxGuest.scope(activity)
                    if (!usesStandardSave(game)) return@withContext null
                    val auto = SxAutoSave(scope, config.account, game.titleId)
                    if (auto.enabled) auto to scope else null
                } ?: return@launch
                val captured = withContext(Dispatchers.IO + NonCancellable) {
                    auto.capture(SxSaveStore(scope, title)).also { SxSaveSyncJob.schedule(activity) }
                }
                if (captured) report("已保存本地备份。连接网络后会尝试上传。")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                report("自动备份未完成，可在存档页重试。")
            } finally {
                SxSessionState.saving = false
                working = false
                onDone()
            }
        }
    }

    @Composable
    fun Content() {
        val game = pack ?: return
        if (configuring) {
            ConfigDialog(game)
            return
        }
        if (cloud) {
            CloudDialog(game)
            return
        }
        val pending = confirm
        AlertDialog(
            onDismissRequest = { if (!working) close() },
            title = { Text("${game.name.ifBlank { game.titleId }} · 存档") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (info.isNotEmpty()) Text(info)
                    SecondaryButton("云端存档", enabled = !working && pending == null, compact = true) {
                        cloud = true
                        info = ""
                        remote = emptyList()
                        refresh(game)
                    }
                    if (list.isEmpty() && !working) Text("还没有本地备份。")
                    LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(list, key = { it.name }) { snapshot ->
                            val date = DateFormat.getDateTimeInstance().format(Date(snapshot.time))
                            val size = android.text.format.Formatter.formatShortFileSize(activity, snapshot.bytes)
                            SecondaryButton("$date · $size", enabled = !working && pending == null) { confirm = snapshot }
                        }
                    }
                }
            },
            confirmButton = {
                PrimaryButton("备份当前存档", enabled = !working && pending == null, compact = true) {
                    run("正在备份…", "无法创建备份，请检查存档状态") {
                        val saved = backup()
                        Outcome(snapshots(), if (saved != null) "已创建本地备份。" else "游戏尚无已保存的进度。")
                    }
                }
            },
            dismissButton = { SecondaryButton("关闭", enabled = !working, compact = true, onClick = ::close) },
        )
        if (pending != null) AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("使用这个存档版本") },
            text = { Text("恢复前会先保留一份当前进度。上传会将选中的备份保存到你的 WebDAV。") },
            confirmButton = {
                PrimaryButton("恢复", compact = true) {
                    confirm = null
                    run("正在恢复…", "恢复失败，请检查本地备份") {
                        restore(pending.name)
                        Outcome(snapshots(), "已恢复。启动游戏可继续该版本的进度。")
                    }
                }
            },
            dismissButton = {
                SecondaryButton("取消", compact = true) { confirm = null }
                SecondaryButton("上传", compact = true) {
                    confirm = null
                    run("正在上传此版本…", "上传失败，请检查 WebDAV 连接") {
                        val dav = dav(game) ?: return@run Outcome(snapshots(), "请在「云端存档」中配置 WebDAV。")
                        dav.upload(snapshotFile(pending.name))
                        Outcome(snapshots(), "此版本已备份到云端。")
                    }
                }
            },
        )
    }

    @Composable
    private fun CloudDialog(game: Ported) {
        AlertDialog(
            onDismissRequest = { if (!working) closeCloud() },
            title = { Text("云端存档") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("选择云端版本下载到本机，再从本地列表恢复。上传请在本地选择一个版本。")
                    if (info.isNotEmpty()) Text(info)
                    SecondaryButton("设置 WebDAV", enabled = !working, compact = true) {
                        info = ""
                        configuring = true
                    }
                    if (autoAvailable) {
                        Text(if (autoEnabled) "退出后备份，联网后上传。其他设备的版本会下载到历史列表，恢复由你确认。"
                        else "可为这款游戏开启自动备份和云端检查。")
                        if (queued > 0) Text("待上传 $queued 份")
                        SecondaryButton(if (autoEnabled) "暂停自动同步" else "启用自动同步",
                            enabled = !working, compact = true) { setAuto(game, !autoEnabled) }
                    }
                    LazyColumn(Modifier.heightIn(max = 250.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(remote, key = { it.pathName }) { entry ->
                            val whenSaved = DateFormat.getDateTimeInstance().format(Date(entry.time))
                            SecondaryButton("$whenSaved · 下载", enabled = !working) {
                                run("正在下载并验证…", "下载失败或存档校验未通过") {
                                    val dav = dav(game) ?: return@run Outcome(snapshots(), "请先配置 WebDAV。")
                                    dav.download(entry) { receive(entry.snapshot, entry.sha256, it) }
                                    Outcome(snapshots(), "已下载到本地备份，可返回选择恢复。")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { PrimaryButton("刷新云端列表", enabled = !working, compact = true) { refresh(game) } },
            dismissButton = { SecondaryButton("返回存档", enabled = !working, compact = true, onClick = ::closeCloud) },
        )
    }

    @Composable
    private fun ConfigDialog(game: Ported) {
        var address by remember { mutableStateOf("") }
        var user by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        val enabled = !working && address.isNotBlank() && user.isNotBlank() && password.isNotBlank()
        AlertDialog(
            onDismissRequest = { if (!working) configuring = false },
            title = { Text("WebDAV 连接") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("填入已有目录的 HTTPS 地址。建议使用该服务生成的应用密码。")
                    OutlinedTextField(address, { address = it }, enabled = !working, singleLine = true,
                        label = { Text("HTTPS 目录地址") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    OutlinedTextField(user, { user = it }, enabled = !working, singleLine = true,
                        label = { Text("用户名") })
                    OutlinedTextField(password, { password = it }, enabled = !working, singleLine = true,
                        label = { Text("应用密码") }, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    if (info.isNotEmpty()) Text(info)
                }
            },
            confirmButton = {
                PrimaryButton("测试并保存", enabled = enabled, compact = true) {
                    val config = runCatching { SxWebDav.Config(address, user.trim(), password) }.getOrElse {
                        info = "请检查 HTTPS 地址、用户名和应用密码。"
                        return@PrimaryButton
                    }
                    run("正在检查目录…", "无法验证 WebDAV 目录", onSuccess = { configuring = false }) {
                        val dav = SxWebDav(config, game.titleId)
                        dav.verify()
                        val cloudVersions = dav.list()
                        davSettings.save(config)
                        Outcome(snapshots(), "连接已保存。", cloudVersions, status(game, config))
                    }
                }
            },
            dismissButton = { SecondaryButton("取消", enabled = !working, compact = true) { configuring = false } },
        )
    }

    private fun dav(game: Ported) = davSettings.load()?.let { SxWebDav(it, game.titleId) }

    private fun refresh(game: Ported) {
        run("正在读取云端版本…", "无法读取 WebDAV 目录") {
            val config = davSettings.load() ?: return@run Outcome(snapshots(), "请先配置 WebDAV。", emptyList())
            val auto = status(game, config)
            if (auto.first) SxSaveSyncJob.schedule(activity)
            val versions = try {
                SxWebDav(config, game.titleId).list()
            } catch (_: java.io.IOException) {
                return@run Outcome(snapshots(), "暂时无法读取云端版本，可继续使用本地备份。", null, auto)
            }
            Outcome(snapshots(), if (versions.isEmpty()) "这个游戏还没有云端备份。" else "", versions, auto)
        }
    }

    private fun setAuto(game: Ported, enabled: Boolean) {
        run("正在保存同步设置…", "无法保存同步设置") {
            val config = davSettings.load() ?: return@run Outcome(snapshots(), "请先配置 WebDAV。")
            val auto = SxAutoSave(SxGuest.scope(activity), config.account, game.titleId)
            auto.enable(enabled)
            if (enabled) SxSaveSyncJob.schedule(activity)
            Outcome(snapshots(), if (enabled) "这款游戏已开启自动同步。" else "这款游戏的自动同步已暂停。",
                null, auto.enabled to auto.pending())
        }
    }

    private fun status(game: Ported, config: SxWebDav.Config): Pair<Boolean, Int> {
        val auto = SxAutoSave(SxGuest.scope(activity), config.account, game.titleId)
        return auto.enabled to auto.pending()
    }

    private fun usesStandardSave(game: Ported): Boolean {
        val env = java.io.File(game.pack, "env.txt")
        return !env.isFile || env.useLines { lines -> lines.none { it.startsWith("DM_SAVE=") } }
    }

    private fun closeCloud() {
        cloud = false
        remote = emptyList()
        autoAvailable = false
        autoEnabled = false
        queued = 0
        info = ""
    }

    private fun close() {
        confirm = null
        closeCloud()
        pack = null
    }

    private fun run(
        progress: String,
        error: String,
        onSuccess: () -> Unit = {},
        action: SxSaveStore.() -> Outcome,
    ) {
        val game = pack ?: return
        if (working || SxSessionState.busy(activity) || SessionState.running) {
            info = "请先结束正在运行的游戏或转换任务。"
            return
        }
        working = true
        SxSessionState.saving = true
        info = progress
        activity.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO + NonCancellable) {
                    if (!usesStandardSave(game)) {
                        return@withContext Outcome(emptyList(), "此游戏使用自定义存档路径。")
                    }
                    SxSaveStore(SxGuest.scope(activity), game.titleId).action()
                }
                list = result.local
                info = result.message
                result.cloud?.let { remote = it }
                result.auto?.let { (enabled, pending) ->
                    autoAvailable = true
                    autoEnabled = enabled
                    queued = pending
                }
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                info = when (failure) {
                    is SxWebDav.Rejected -> when (failure.status) {
                        401, 403 -> "WebDAV 拒绝访问，请检查应用密码及目录权限。"
                        404 -> "找不到这个 WebDAV 目录或存档。"
                        in 300..399 -> "服务器要求跳转，请填写最终 HTTPS 目录地址。"
                        else -> "$error（服务器状态 ${failure.status}）"
                    }
                    is SSLException -> "无法验证服务器的 HTTPS 证书。"
                    else -> error
                }
            } finally {
                SxSessionState.saving = false
                working = false
            }
        }
    }
}
