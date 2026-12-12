package com.droiddeck.launcher.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.ports.NativePortInstall
import com.droiddeck.launcher.ports.PortMatch
import com.droiddeck.launcher.ports.PortApk
import com.droiddeck.launcher.ports.PortCatalog
import kotlinx.coroutines.*

internal fun openGameSite(context: Context, url: String) {
    val uri = Uri.parse(url)
    if (uri.scheme != "https" || uri.host.isNullOrBlank()) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: android.content.ActivityNotFoundException) {
        Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
    }
}

private data class NativeRow(val port: PortCatalog.Port, val matched: Boolean, val app: PortApk.Installed?) {
    val update get() = app?.trust == PortApk.Trust.OK && app.tag != null &&
        port.apks.any { it.repo == app.repo && it.tag.isNotEmpty() && it.tag != app.tag && app.tag in it.tags && !it.beta }
}

@Composable
internal fun HorizonPorts(s: FrontEndState, modifier: Modifier) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var fetch by remember { mutableIntStateOf(0) }
    var scan by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var notice by remember { mutableStateOf("") }
    var catalog by remember { mutableStateOf(emptyList<PortCatalog.Port>()) }
    var rows by remember { mutableStateOf(emptyList<NativeRow>()) }
    var filter by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()
    val owned = remember(s.steamGames) {
        s.steamGames.filter(Library::fromSteamClient).associate { it.gameIdString to it.name }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) scan++ }
        lifecycle.addObserver(observer)
        PortApk.onChanged = { scan++ }
        PortApk.onFailed = { _, msg -> Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
        onDispose {
            lifecycle.removeObserver(observer)
            PortApk.onChanged = {}
            PortApk.onFailed = { _, _ -> }
        }
    }
    LaunchedEffect(fetch) {
        loading = true
        notice = ""
        try {
            val list = withContext(Dispatchers.IO) { PortCatalog.load(ctx, refresh = fetch > 0, offline = fetch == 0) }
            if (list.isNotEmpty()) catalog = list
            else if (fetch > 0) notice = "目录加载失败，请检查网络后重试。"
        } catch (e: java.io.IOException) { notice = "目录读取失败，" + e.message }
        finally { loading = false }
    }
    LaunchedEffect(catalog, scan, owned) {
        rows = withContext(Dispatchers.IO) {
            val index = PortMatch(owned)
            catalog.map { port ->
                ensureActive()
                NativeRow(port, index.matches(port), PortApk.installed(ctx, port))
            }.sortedWith(compareByDescending<NativeRow> { it.matched || it.app != null }.thenByDescending { it.port.downloads })
        }
    }
    val shown = remember(rows, filter, query) {
        val terms = query.trim().split(Regex("\\s+"))
        rows.filter { row ->
            (when (filter) { 1 -> row.matched; 2 -> row.app != null; 3 -> row.update; else -> true }) &&
                terms.all { term -> row.port.titles.any { it.contains(term, true) } }
        }
    }
    val detail = rows.firstOrNull { it.port.id == selected }
    if (detail != null) {
        BackHandler { selected = null }
        PortDetail(detail, modifier) { selected = null }
        return
    }
    LaunchedEffect(query, filter) { grid.scrollToItem(0) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                SheetChips(listOf("全部", "本机 Steam", "已安装", "可更新"), filter) { filter = it }
            }
            SearchFilterButton(query, { query = it }, "搜索移植游戏")
            SecondaryButton(if (loading) "读取中…" else if (catalog.isEmpty()) "加载目录" else "刷新", enabled = !loading, compact = true) { fetch++ }
        }
        if (notice.isNotBlank()) Text(notice)
        if (catalog.isEmpty()) {
            HorizonWorkspaceSection("在 Android 上直接运行移植版") {
                Text("从 Recompa 和 Decomp Buddy 读取开源移植目录，首次加载需要下载数十 MB 数据。部分移植版需要你提供已购游戏文件。")
            }
        } else if (shown.isEmpty()) Text(if (rows.isEmpty()) "正在匹配本机游戏…" else "没有匹配的游戏")
        else LazyVerticalGrid(GridCells.Adaptive(if (LocalShortPane.current) 116.dp else 148.dp), state = grid,
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 18.dp)) {
            items(shown) { row ->
                val pal = LocalPalette.current
                val src = remember { MutableInteractionSource() }
                val open = { selected = row.port.id }
                Column(Modifier.fillMaxWidth().paneItem("port:" + row.port.id).glideBorder(rememberHot(src), Shape12, pal.signal)
                    .background(pal.surface.wallpaperPanelTint(), Shape12)
                    .clickable(interactionSource = src, indication = LocalIndication.current, onClick = open)
                    .controllerConfirm(onClick = open).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(Shape12).background(pal.signal.copy(alpha = .10f)), contentAlignment = Alignment.Center) {
                        Text(row.port.game.take(2), style = MaterialTheme.typography.headlineMedium, color = pal.signal)
                        row.port.cover?.takeIf { it.startsWith("https://") }?.let {
                            AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    }
                    Text(row.port.game.ifBlank { row.port.name }, style = MaterialTheme.typography.titleSmall,
                        minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(when { row.update -> "可更新"; row.app != null -> "已安装"; row.matched -> "本机 Steam"; else -> row.port.name },
                        style = MaterialTheme.typography.labelMedium, maxLines = 1, color = pal.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PortDetail(row: NativeRow, modifier: Modifier, back: () -> Unit) {
    val port = row.port
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    val fits = (port.minSdk <= Build.VERSION.SDK_INT && (port.abis.isEmpty() || port.abis.any { it in Build.SUPPORTED_ABIS }))
    HorizonWorkspace(port.game.ifBlank { port.name }, modifier, port.name) {
        Actions {
            SecondaryButton("返回目录", compact = true, onClick = back)
            row.app?.let { app ->
                PrimaryButton("启动 " + app.version.orEmpty(), compact = true) {
                    if (!PortApk.launch(ctx, app.pkg)) status = "未找到可用的启动入口"
                }
            }
            if (task != null) SecondaryButton("取消下载", compact = true) { task?.cancel() }
        }
        if (status.isNotEmpty()) Text(status)
        if (!fits) Text("设备与目录要求不匹配，最低 API " + port.minSdk + " · " + port.abis.joinToString())
        if (row.app != null && row.app.trust != PortApk.Trust.OK) Text("现有应用签名未匹配，已停用内置更新。")
        if (port.description.isNotBlank()) Text(port.description)
        if (port.needs.isNotEmpty()) HorizonWorkspaceSection("准备游戏数据") {
            if (row.matched) Text("本机 Steam 游戏库中已找到对应的游戏。")
            for (need in port.needs) Text(listOfNotNull(need.label, need.instructions, need.path, need.fileName)
                .filter(String::isNotBlank).distinct().joinToString("\n"))
        }
        for (build in port.apks) HorizonWorkspaceSection(build.label ?: build.repo) {
            Text(listOf(build.repo, build.tag, build.published.take(10)).filter(String::isNotBlank).joinToString(" · "))
            Actions {
                if (NativePortInstall.verifiedBuild(build) && (row.app == null || row.app.trust == PortApk.Trust.OK)) {
                    PrimaryButton(if (row.update && row.app?.repo == build.repo) "下载更新" else "下载安装",
                        compact = true, enabled = fits && task == null && row.app?.tag != build.tag) {
                        status = "准备下载…"
                        task = scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    NativePortInstall.install(ctx, port, build) { percent ->
                                        status = if (percent < 0) "下载中…" else "正在下载 $percent%"
                                    }
                                }
                                status = "已交给 Android 确认安装"
                            } catch (e: CancellationException) { status = "下载已取消"; throw e }
                            catch (e: Exception) { status = e.message ?: "安装未完成" }
                            finally { task = null }
                        }
                    }
                }
                NativePortInstall.releases(build.repo)?.let { url ->
                    SecondaryButton("查看发布页", compact = true) { openGameSite(ctx, url) }
                }
            }
        }
    }
}
