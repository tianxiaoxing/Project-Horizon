package org.projecthorizon.sx

import android.content.Intent
import android.content.ClipData
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.core.os.BundleCompat
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.core.AppUiPrefs
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.ui.DroidDeckTheme
import com.droiddeck.launcher.ui.LocalPalette
import com.droiddeck.launcher.ui.PrimaryButton
import com.droiddeck.launcher.ui.SecondaryButton
import com.droiddeck.launcher.ui.Shape12
import com.droiddeck.launcher.ui.Shape16
import com.droiddeck.launcher.ui.Title
import com.droiddeck.launcher.R
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.Env
import com.nx.android.domain.Ported
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SxBuildActivity : ComponentActivity() {
    private enum class Page { LIBRARY, IMPORT, SETTINGS }

    private var page by mutableStateOf(Page.LIBRARY)
    private var settingsBack by mutableStateOf(Page.LIBRARY)
    private var game by mutableStateOf<TransferDocument?>(null)
    private var submittedGame: Uri? = null
    private var keys by mutableStateOf<Uri?>(null)
    private var firmware by mutableStateOf<Uri?>(null)
    private var scanningFolder by mutableStateOf(false)
    private var folderGames by mutableStateOf<List<TransferDocument>>(emptyList())
    private var showOptions by mutableStateOf(false)
    private var edge by mutableStateOf(false)
    private var experimental by mutableStateOf(false)
    private var selection by mutableStateOf("")
    private var revision by mutableStateOf(0)
    private var packs by mutableStateOf<List<GameCard>>(emptyList())
    private var profiles by mutableStateOf<SxProfileSlots.Status?>(null)
    private var libraryLoaded by mutableStateOf(false)
    private val savePanel = SxSavePanel(this)
    private val libraryPort by lazy { intent.getStringExtra("horizon.port") }
    private var libraryPlayStarted = 0L
    private val player = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        val details = result.data
        if (result.resultCode == RESULT_OK && details != null) {
            if (libraryPort != null) {
                val duration = if (libraryPlayStarted > 0) android.os.SystemClock.elapsedRealtime() - libraryPlayStarted else 0L
                setResult(RESULT_OK, Intent().putExtra("horizon.playedMillis", duration.coerceAtLeast(0L)))
            }
            savePanel.onPlayerStopped(details.getStringExtra("pack").orEmpty(), details.getStringExtra("title").orEmpty(),
                onDone = { if (libraryPort != null) finish() }) {
                selection = it
                if (libraryPort != null) android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show()
            }
        } else if (libraryPort != null) {
            finishLibraryLaunchFailure()
        }
    }

    private val chooseGame = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            val name = documentName(uri)
            if (extension(name) in SxBuildService.extensions) {
                game = TransferDocument(uri, name)
                selection = ""
            } else selection = "请选择 XCI、NSP、NSZ 或 XCZ 文件。"
        }
    }
    private val chooseKeys = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            val name = documentName(uri)
            if (name.endsWith(".keys", ignoreCase = true)) {
                keys = uri
                selection = ""
            } else selection = "请选择 prod.keys 或其他 .keys 文件。"
        }
    }
    private val chooseFirmware = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            if (documentName(uri).endsWith(".zip", ignoreCase = true)) {
                firmware = uri
                selection = ""
            } else selection = "请选择固件 ZIP。"
        }
    }
    private val chooseTransferFolder = registerForActivityResult(OpenDocumentTree()) { uri ->
        if (uri != null) {
            scanningFolder = true
            lifecycleScope.launch {
                try {
                    val documents = withContext(Dispatchers.IO) { readTransferFolder(uri) }
                    val games = documents.filter { extension(it.name) in SxBuildService.extensions }
                        .sortedBy { it.name.lowercase() }
                    documents.singleOrNull { it.name.equals("prod.keys", ignoreCase = true) }?.let { keys = it.uri }
                    documents.singleOrNull {
                        it.name.endsWith(".zip", ignoreCase = true) &&
                            (it.name.contains("firmware", ignoreCase = true) || "固件" in it.name)
                    }?.let { firmware = it.uri }
                    if (games.size == 1) game = games.single()
                    if (games.size > 1) folderGames = games
                    selection = when {
                        games.isEmpty() -> "这个文件夹中没有 Switch 游戏。可以另选文件夹或单独选择游戏文件。"
                        keys == null -> "文件夹中未找到 prod.keys，请在第 2 步选择。"
                        else -> ""
                    }
                } catch (_: Exception) {
                    selection = "无法读取选定的文件夹，请重新选择。"
                } finally {
                    scanningFolder = false
                }
            }
        }
    }
    private val chooseProfiles = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            val action = Intent(this, SxBuildService::class.java).setAction("profiles")
                .putExtra("profiles", uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            action.clipData = android.content.ClipData.newRawUri("profiles", uri)
            runCatching { startForegroundService(action) }.onFailure { selection = "无法启动 Profile 导入" }
        }
    }

    override fun onResume() {
        super.onResume()
        revision++
        savePanel.onLibraryResume()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        libraryPlayStarted = savedInstanceState?.getLong("horizon.playStarted") ?: 0L
        libraryPort?.let { path ->
            if (libraryPlayStarted == 0L) lifecycleScope.launch {
                val pack = withContext(Dispatchers.IO) {
                    SxLibrary.resolve(this@SxBuildActivity, path, intent.getStringExtra("horizon.titleId").orEmpty())
                        ?.takeIf { SxLibrary.host(this@SxBuildActivity, it) != null }
                }
                if (pack == null) finishLibraryLaunchFailure() else play(pack)
            }
            setContent {
                DroidDeckTheme(appScale = AppUiPrefs.scale(this)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(androidx.compose.ui.res.stringResource(R.string.horizon_game_preparing_switch))
                    }
                }
            }
            return
        }
        val openDiagnostics = savedInstanceState == null && intent.getBooleanExtra("openDiagnostics", false)
        if (openDiagnostics || intent.getBooleanExtra("openProfiles", false)) page = Page.SETTINGS
        else if (intent.getBooleanExtra("openImport", false)) page = Page.IMPORT
        savedInstanceState?.let {
            game = BundleCompat.getParcelable(it, "game", Uri::class.java)?.let { uri ->
                TransferDocument(uri, it.getString("displayName").orEmpty())
            }
            submittedGame = BundleCompat.getParcelable(it, "submittedGame", Uri::class.java)
            keys = BundleCompat.getParcelable(it, "keys", Uri::class.java)
            firmware = BundleCompat.getParcelable(it, "firmware", Uri::class.java)
            edge = it.getBoolean("edge")
            experimental = it.getBoolean("experimental")
            showOptions = it.getBoolean("showOptions")
            page = runCatching { Page.valueOf(it.getString("page").orEmpty()) }.getOrDefault(Page.LIBRARY)
            settingsBack = runCatching { Page.valueOf(it.getString("settingsBack").orEmpty()) }.getOrDefault(Page.LIBRARY)
        }
        setContent {
            DroidDeckTheme(appScale = AppUiPrefs.scale(this)) {
                val state by SxBuildService.state.collectAsState()
                LaunchedEffect(Unit) {
                    if (openDiagnostics && !state.running) request("prepare")
                }
                LaunchedEffect(state) {
                    if (!state.running && state.operation == "build" && state.succeeded &&
                        submittedGame != null && game?.uri == submittedGame) {
                        edge = false
                        game = null
                        submittedGame = null
                    }
                }
                LaunchedEffect(revision, state.running) {
                    val snapshot = withContext(Dispatchers.IO) {
                        SxLibrary.packs(this@SxBuildActivity).map {
                            GameCard(it, SxLibrary.host(this@SxBuildActivity, it) != null)
                        } to readProfiles()
                    }
                    packs = snapshot.first
                    profiles = snapshot.second
                    libraryLoaded = true
                }
                BackHandler(page != Page.LIBRARY) { navigateBack() }
                Screen(state)
                if (folderGames.isNotEmpty()) FolderGamePicker()
                savePanel.Content()
            }
        }
    }

    @Composable
    private fun Screen(state: SxBuildService.State) {
        val colors = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 1060.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        if (maxWidth >= 540.dp) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { Title(pageTitle()) }
                                HeaderActions()
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Title(pageTitle())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { HeaderActions() }
                            }
                        }
                    }
                    if (selection.isNotEmpty()) Text(selection, color = colors.primary)
                    when (page) {
                        Page.LIBRARY -> LibraryPage(state, Modifier.weight(1f))
                        Page.IMPORT -> ImportPage(state, Modifier.weight(1f))
                        Page.SETTINGS -> SettingsPage(state, Modifier.weight(1f))
                    }
                }
            }
        }
    }

    private fun pageTitle() = when (page) {
        Page.LIBRARY -> "Switch 游戏库"
        Page.IMPORT -> "导入 Switch 游戏"
        Page.SETTINGS -> "Switch 环境设置"
    }

    @Composable
    private fun HeaderActions() {
        if (page != Page.SETTINGS) SecondaryButton("环境设置", compact = true, onClick = {
            settingsBack = page
            selection = ""
            page = Page.SETTINGS
        })
        SecondaryButton(if (page == Page.LIBRARY) "返回 Horizon" else "返回", compact = true, onClick = ::navigateBack)
    }

    @Composable
    private fun LibraryPage(state: SxBuildService.State, modifier: Modifier) {
        val importFocus = remember { FocusRequester() }
        PrimaryButton(if (state.running && state.operation == "build") "查看转换进度" else "导入游戏",
            modifier = Modifier.focusRequester(importFocus)) {
            selection = ""
            page = Page.IMPORT
        }
        LaunchedEffect(Unit) { importFocus.requestFocus() }
        if (state.operation != "build" && state.running) TaskStatus(state)
        LazyVerticalGrid(GridCells.Adaptive(304.dp), modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            when {
                !libraryLoaded -> item(span = { GridItemSpan(maxLineSpan) }) { Text("正在读取游戏库…") }
                packs.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Panel(title = "游戏库还没有游戏") {
                        Text("选择 XCI、NSP、NSZ 或 XCZ。转换完成后，游戏会自动出现在这里。")
                    }
                }
                else -> items(packs, key = { it.pack.pack.path }) { entry ->
                    val pack = entry.pack
                    Panel {
                        val detail = listOf(pack.display.takeIf(String::isNotBlank)?.let { "版本 $it" },
                            if (pack.edge) "nx2Arm Edge" else "nx2Arm 基础版",
                            if (pack.status == "experimental") "实验性移植" else null,
                            if (entry.canPlay) "已转换" else "需要重新转换").filterNotNull()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            GameThumbnail(pack)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(pack.name.ifBlank { pack.titleId }, style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(detail.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton("开始游戏", enabled = entry.canPlay && !state.running, compact = true) { play(pack) }
                            SecondaryButton("存档", enabled = !state.running, compact = true) { savePanel.open(pack) }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun GameThumbnail(pack: Ported) {
        val image by produceState<ImageBitmap?>(null, pack.icon) {
            value = withContext(Dispatchers.IO) {
                val icon = pack.icon?.let { runCatching { it.canonicalFile }.getOrNull() } ?: return@withContext null
                if (icon.parentFile != pack.pack || icon.name != "icon.png" ||
                    icon.length() !in 1L..4_194_304L) return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(icon.path, bounds)
                val size = maxOf(bounds.outWidth, bounds.outHeight)
                if (size !in 1..4096) return@withContext null
                val options = BitmapFactory.Options().apply { inSampleSize = (size / 192).coerceAtLeast(1) }
                BitmapFactory.decodeFile(icon.path, options)?.asImageBitmap()
            }
        }
        image?.let {
            Image(it, contentDescription = null, modifier = Modifier.size(72.dp).clip(Shape12),
                contentScale = ContentScale.Crop)
        }
    }

    @Composable
    private fun ImportPage(state: SxBuildService.State, modifier: Modifier) {
        val canChoose = !state.running && !scanningFolder
        val needsProfiles = profiles?.count == 0 && !experimental
        val canBuild = canChoose && game != null && keys != null && profiles != null && !needsProfiles
        val buildLabel = if (state.operation == "build" && !state.succeeded && state.text.isNotEmpty()) "重试转换" else "开始转换"
        val fileFocus = remember { FocusRequester() }
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 720.dp) {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            GameFilePanel(Modifier.weight(1f), fileFocus, canChoose)
                            KeyFilePanel(Modifier.weight(1f), canChoose)
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            GameFilePanel(Modifier.fillMaxWidth(), fileFocus, canChoose)
                            KeyFilePanel(Modifier.fillMaxWidth(), canChoose)
                        }
                    }
                }
                Panel(title = "本次转换使用的环境") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for ((isEdge, label) in listOf(false to "基础版", true to "Edge")) {
                            if (edge == isEdge) PrimaryButton("✓ $label", compact = true, enabled = canChoose) {}
                            else SecondaryButton(label, compact = true, enabled = canChoose) { edge = isEdge }
                        }
                    }
                    Text(if (edge) "尝试新游戏支持和图形修正。转换失败可以换回基础版，已转换的游戏保留。"
                         else "使用内置 nx2Arm。兼容配置和实验性移植可单独选择。",
                         style = MaterialTheme.typography.bodySmall)
                }
                SecondaryButton(
                    when {
                        showOptions -> "收起可选设置"
                        firmware != null -> "固件与实验选项 · 已选固件"
                        else -> "固件与实验选项"
                    }, compact = true,
                ) { showOptions = !showOptions }
                if (showOptions) Panel(title = "可选设置") {
                    if (firmware != null) Text("已选择固件 ZIP")
                    SecondaryButton(if (firmware == null) "选择固件 ZIP" else "更换固件 ZIP", enabled = canChoose) {
                        chooseFirmware.launch(arrayOf("application/zip", "application/octet-stream"))
                    }
                    if (firmware != null) SecondaryButton("移除本次固件", enabled = canChoose) { firmware = null }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(experimental, { experimental = it }, enabled = canChoose)
                        Text("允许实验性移植")
                    }
                }
            }
            Panel {
                if (state.text.isNotEmpty()) TaskStatus(state)
                if (state.running) {
                    Text("返回游戏库后，任务仍会继续。", style = MaterialTheme.typography.bodySmall)
                } else if (state.operation == "build" && state.succeeded && game == null) {
                    PrimaryButton("查看游戏库") { page = Page.LIBRARY }
                } else {
                    val guidance = when {
                        game == null -> "先选择游戏文件"
                        keys == null -> "还需要选择本地密钥"
                        profiles == null -> "正在检查兼容配置…"
                        needsProfiles -> "首次转换需要导入兼容配置 ZIP。"
                        else -> "准备就绪 · 转换完成后自动加入游戏库"
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        if (maxWidth >= 480.dp) {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(guidance, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                if (needsProfiles && game != null && keys != null) {
                                    PrimaryButton("导入兼容配置 ZIP", enabled = canChoose, onClick = ::pickProfiles)
                                } else {
                                    PrimaryButton(buildLabel, enabled = canBuild) { request("build") }
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(guidance, style = MaterialTheme.typography.bodyMedium)
                                if (needsProfiles && game != null && keys != null) {
                                    PrimaryButton("导入兼容配置 ZIP", enabled = canChoose, onClick = ::pickProfiles)
                                } else {
                                    PrimaryButton(buildLabel, enabled = canBuild) { request("build") }
                                }
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { if (canChoose) fileFocus.requestFocus() }
    }

    @Composable
    private fun GameFilePanel(modifier: Modifier, fileFocus: FocusRequester, canChoose: Boolean) {
        Panel(modifier, "1. 选择游戏") {
            Text(game?.name ?: "支持 XCI、NSP、NSZ、XCZ。", maxLines = 2, overflow = TextOverflow.Ellipsis)
            PrimaryButton(if (game == null) "选择游戏文件" else "更换游戏文件",
                modifier = Modifier.focusRequester(fileFocus), enabled = canChoose) { chooseGame.launch(arrayOf("*/*")) }
            SecondaryButton(if (scanningFolder) "正在读取文件夹…" else "从 OPPO 互传或其他文件夹导入",
                enabled = canChoose, compact = true) { chooseTransferFolder.launch(null) }
            Text("游戏和 prod.keys 在同一个文件夹时，可以一次选好。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    private fun KeyFilePanel(modifier: Modifier, canChoose: Boolean) {
        Panel(modifier, "2. 选择本地密钥") {
            Text(if (keys == null) "请选择你已有的 prod.keys 文件。" else "已选择密钥文件")
            SecondaryButton(if (keys == null) "选择 prod.keys" else "更换密钥", enabled = canChoose) {
                chooseKeys.launch(arrayOf("*/*"))
            }
        }
    }

    @Composable
    private fun SettingsPage(state: SxBuildService.State, modifier: Modifier) {
        Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Panel(title = "兼容配置") {
                val installed = profiles
                Text(when {
                    installed == null -> "正在检查兼容配置…"
                    installed.count == 0 -> "尚未启用兼容配置。可使用内置配置或导入对应版本的官方 ZIP。"
                    else -> "正在使用 ${installed.count} 项兼容配置。导入后可以切回上一份。"
                })
                if (remember { SxBuildService.bundled(this@SxBuildActivity) }) {
                    val current = installed?.sha256 == SxBuildService.PROFILE_SHA256
                    PrimaryButton(if (current) "已启用内置配置" else "启用内置配置 · 219 项",
                        enabled = installed != null && !state.running && !current) { request(SxBuildService.BUNDLED_PROFILES) }
                }
                PrimaryButton(
                    "导入官方兼容配置 ZIP",
                    enabled = !state.running, onClick = ::pickProfiles,
                )
                SecondaryButton("打开 nx2Arm 发布页") {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SxBuildService.PROFILE_RELEASE))) }
                        .onFailure { selection = "无法打开浏览器，请访问 nx2Arm 官方发布页。" }
                }
                if (installed?.hasPrevious == true) {
                    SecondaryButton("切回上一份兼容配置", enabled = !state.running) {
                        request(SxBuildService.RESTORE_PROFILES)
                    }
                }
            }
            Panel(title = "当前设备") {
                val gpu = remember { com.droiddeck.launcher.gpu.GpuInfo.detect() }
                Text(listOf(gpu.soc, gpu.name).filter(String::isNotBlank).distinct().joinToString(" · "))
                val page = SxHostElf.pageSize
                if (page > 0) Text("Android 内存页 ${page / 1024} KiB")
            }
            Panel(title = "转换环境") {
                Text("nx2Arm ${Env.VERSION} · 基础工具链")
                SecondaryButton("检查转换环境", enabled = !state.running) { request("prepare") }
            }
            if (state.text.isNotEmpty()) TaskStatus(state)
            Text("Project Horizon · ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    private fun FolderGamePicker() {
        AlertDialog(
            onDismissRequest = { folderGames = emptyList() },
            shape = Shape16,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("选择这个文件夹中的游戏") },
            text = {
                LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(folderGames, key = { it.uri.toString() }) { candidate ->
                        SecondaryButton(candidate.name, modifier = Modifier.fillMaxWidth(), onClick = {
                            game = candidate
                            folderGames = emptyList()
                            selection = ""
                        })
                    }
                }
            },
            confirmButton = { SecondaryButton("取消", compact = true) { folderGames = emptyList() } },
        )
    }

    @Composable
    private fun TaskStatus(state: SxBuildService.State) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(state.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (state.running) SecondaryButton("取消任务", compact = true) {
                startService(Intent(this@SxBuildActivity, SxBuildService::class.java).setAction("cancel"))
            }
        }
        if (state.running) {
            val percent = state.percent
            val palette = LocalPalette.current
            if (percent == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = palette.signal, trackColor = palette.line)
            else LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(),
                color = palette.signal, trackColor = palette.line)
        }
    }

    @Composable
    private fun Panel(modifier: Modifier = Modifier.fillMaxWidth(), title: String? = null, content: @Composable () -> Unit) {
        val colors = MaterialTheme.colorScheme
        Surface(modifier.border(1.dp, LocalPalette.current.line, Shape16), shape = Shape16,
            color = colors.surface, contentColor = colors.onSurface) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
                content()
            }
        }
    }

    private fun navigateBack() {
        selection = ""
        when (page) {
            Page.IMPORT -> page = Page.LIBRARY
            Page.SETTINGS -> page = settingsBack
            Page.LIBRARY -> finish()
        }
    }

    private fun pickProfiles() = chooseProfiles.launch(arrayOf("application/zip", "application/octet-stream"))

    private fun readProfiles() = SxProfileSlots(AppPaths(this).nxHome).read()

    private fun play(pack: Ported) {
        if (SessionState.running || SxSessionState.busy(this)) {
            selection = "请先结束当前运行会话。"
            if (libraryPort != null) finishLibraryLaunchFailure()
            return
        }
        selection = ""
        savePanel.beforePlay(pack, launchGame = {
            player.launch(Intent(this, SxPlayActivity::class.java)
                .putExtra("pack", pack.pack.canonicalPath)
                .putExtra("title", pack.titleId))
            if (libraryPort != null) libraryPlayStarted = android.os.SystemClock.elapsedRealtime()
        }, failure = {
            selection = "当前存档恢复未完成，请打开存档检查本地备份。"
            if (libraryPort != null) finishLibraryLaunchFailure()
        })
    }

    private fun finishLibraryLaunchFailure() {
        setResult(RESULT_CANCELED, Intent().putExtra("horizon.launchFailed", true))
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("horizon.playStarted", libraryPlayStarted)
        outState.putParcelable("game", game?.uri)
        outState.putParcelable("submittedGame", submittedGame)
        outState.putParcelable("keys", keys)
        outState.putParcelable("firmware", firmware)
        outState.putString("displayName", game?.name)
        outState.putBoolean("edge", edge)
        outState.putBoolean("experimental", experimental)
        outState.putBoolean("showOptions", showOptions)
        outState.putString("page", page.name)
        outState.putString("settingsBack", settingsBack.name)
        super.onSaveInstanceState(outState)
    }

    private fun documentName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
    }.getOrDefault("")

    private data class TransferDocument(val uri: Uri, val name: String)
    private data class GameCard(val pack: Ported, val canPlay: Boolean)
    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    private fun readTransferFolder(tree: Uri): List<TransferDocument> {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        return contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    if (cursor.getString(2) != DocumentsContract.Document.MIME_TYPE_DIR) {
                        add(TransferDocument(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)),
                            cursor.getString(1).orEmpty()))
                    }
                }
            }
        } ?: error("文件夹未授权")
    }

    private fun request(action: String) {
        val intent = Intent(this, SxBuildService::class.java).setAction(action)
        if (action == "build") {
            val first = game ?: return
            val second = keys ?: return
            intent.putExtra("game", first.uri).putExtra("keys", second).putExtra("extension", extension(first.name))
                .putExtra("edge", edge)
                .putExtra("experiment", experimental).putExtra("firmware", firmware)
            intent.clipData = ClipData.newRawUri("game", first.uri).apply {
                addItem(ClipData.Item(second))
                firmware?.let { addItem(ClipData.Item(it)) }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        selection = ""
        runCatching { startForegroundService(intent) }
            .onSuccess { if (action == "build") submittedGame = game?.uri }
            .onFailure { selection = "无法启动转换后台任务" }
    }
}
