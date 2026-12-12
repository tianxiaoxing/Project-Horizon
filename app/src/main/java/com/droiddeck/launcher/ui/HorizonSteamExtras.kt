package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.session.GameLinks
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.ShaderPrecompManager
import com.droiddeck.launcher.session.SteamGuides
import com.droiddeck.launcher.session.SteamLocalConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun HorizonShaders(s: FrontEndState) {
    val ctx = LocalContext.current
    val manager = ShaderPrecompManager
    val state = manager.uiState
    var manual by remember { mutableStateOf(SessionPrefs.shaderPrepManual(ctx)) }
    var scan by remember { mutableIntStateOf(0) }
    LaunchedEffect(s.steamGames, s.sessionRunning, scan) { manager.refreshAsync(ctx, s.steamGames) }
    val count = state.ready.count { !it.prepared }
    HorizonWorkspaceSection("Steam 着色器预编译") {
        Text(when {
            state.running != null -> "正在准备 " + state.running + " · " + state.pipelinesDone + " / " + state.pipelinesTotal
            manager.waiting -> "等待空闲，游戏运行、省电模式和高温时暂停。"
            !state.supported -> "更新后请先启动一次 Steam。此功能需要支持的 Linux Vulkan 驱动。"
            state.failed != null -> "部分游戏准备失败，" + state.failed
            state.ready.isEmpty() -> "暂无可用记录。需要 Steam 下载的着色器和使用 Mesa 单文件缓存的游戏启动记录。"
            else -> "可处理 " + state.ready.size + " 款 · 待准备 $count 款 · 缓存 " + (state.cacheBytes / 1048576) + " MB"
        })
        Actions {
            SecondaryButton(if (manual) "启用空闲自动准备" else "改为手动准备", compact = true) {
                manual = !manual
                SessionPrefs.setShaderPrepManual(ctx, manual)
                if (manual) manager.stop() else manager.request(ctx)
            }
            if (manager.waiting || state.running != null) {
                SecondaryButton("停止并改为手动", compact = true) {
                    manual = true
                    SessionPrefs.setShaderPrepManual(ctx, true)
                    manager.stop()
                }
            } else {
                SecondaryButton("重新扫描", compact = true) { scan++ }
                if (state.supported && count > 0) PrimaryButton("立即准备", compact = true, enabled = !s.busy) {
                    manager.request(ctx, manual = true)
                }
            }
        }
    }
}

@Composable
internal fun HorizonGuides(id: Long, title: String, inSession: Boolean = false) = key(id) {
    val ctx = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var filter by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    var links by remember { mutableStateOf(emptyList<GameLinks.Link>()) }
    var tier by remember { mutableStateOf<String?>(null) }
    var stats by remember { mutableStateOf<SteamLocalConfig.AppStats?>(null) }
    var guides by remember { mutableStateOf<List<SteamGuides.Guide>?>(null) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(if (expanded) "收起攻略" else "Steam 攻略与兼容性", compact = true) { expanded = !expanded }
        if (!expanded) return@Column
        val tag = SteamGuides.TAGS.getOrNull(filter - 1)
        LaunchedEffect(filter, retry) {
            loaded = false
            guides = withContext(Dispatchers.IO) { SteamGuides.list(id, null, tag) }
            loaded = true
        }
        LaunchedEffect(retry) {
            stats = withContext(Dispatchers.IO) { SteamLocalConfig.appStats(SessionPrefs.activeSteamRoot(ctx), id.toInt()) }
            tier = withContext(Dispatchers.IO) { GameLinks.protonTier(id) }
        }
        LaunchedEffect(retry) { links = withContext(Dispatchers.IO) { GameLinks.links(ctx, id) } }
        stats?.let { if (it.playtimeMinutes > 0) Text("Steam 记录 · " + it.playtimeMinutes + " 分钟") }
        if (inSession) Text(title, style = MaterialTheme.typography.titleSmall)
        Text("ProtonDB 评级仅供参考，移动设备的兼容性可能不同。", style = MaterialTheme.typography.bodySmall)
        Actions {
            SecondaryButton("ProtonDB" + (tier?.let { " · $it" } ?: ""), compact = true) {
                openGameSite(ctx, "https://www.protondb.com/app/$id")
            }
            for (link in links) SecondaryButton(link.kind.name, compact = true) { openGameSite(ctx, link.url) }
            SecondaryButton("社区指南", compact = true) { openGameSite(ctx, SteamGuides.listUrl(id, tag)) }
        }
        SheetChips(listOf("热门", "流程", "成就", "秘密", "地图"), filter) { filter = it }
        when {
            !loaded -> Text("正在读取指南…")
            guides == null -> SecondaryButton("指南加载失败，重试", compact = true) { retry++ }
            guides.isNullOrEmpty() -> Text("此分类暂无公开指南")
            else -> for (g in guides.orEmpty().take(6)) {
                SecondaryButton(g.title, compact = true) { openGameSite(ctx, g.url) }
            }
        }
    }
}
