package com.droiddeck.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.R
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.projecthorizon.library.EntryStatus
import org.projecthorizon.library.Game
import org.projecthorizon.library.GameCore
import org.projecthorizon.library.GameLibrary
import org.projecthorizon.library.GamePlatform
import org.projecthorizon.library.GameRuntime
import org.projecthorizon.library.GameStore
import org.projecthorizon.library.InstallStatus
import org.projecthorizon.library.LaunchEntry

internal const val HORIZON_HOME = "horizon-home"
internal const val HORIZON_LIBRARY = "horizon-library"
internal const val HORIZON_ANDROID_GAMES = "android-games"
internal const val HORIZON_ANDROID_APPS = "android-apps"
internal val LocalGameLibrary = staticCompositionLocalOf<GameLibrary?> { null }

internal enum class LibraryFilter(@StringRes val label: Int, val platform: GamePlatform? = null) {
    ALL(R.string.horizon_game_all),
    SWITCH(R.string.horizon_switch_platform, GamePlatform.SWITCH),
    ANDROID(R.string.horizon_android_platform, GamePlatform.ANDROID),
    PC(R.string.horizon_pc_tab, GamePlatform.PC),
    FAVORITES(R.string.horizon_game_favorites),
}

private enum class GameDialog { GAME, APK, DROIDDECK, REMOVE }

@Composable
internal fun HorizonPlatformHeader(route: String, modifier: Modifier, onSelect: (String) -> Unit) {
    val narrow = LocalNarrowPane.current
    val (title, sections) = when (topLevelPage(route)) {
        "pc" -> R.string.horizon_pc_tab to listOf(
            "pc" to R.string.horizon_tab_games,
            "desktop" to (if (narrow) R.string.horizon_short_runtime else R.string.horizon_tab_desktop_runtime),
            "stores" to (if (narrow) R.string.horizon_short_stores else R.string.rail_stores),
            "recomps" to (if (narrow) R.string.horizon_short_ports else R.string.horizon_ports),
        )
        "switch" -> R.string.horizon_switch_platform to buildList {
            add("switch" to R.string.horizon_tab_games)
            add("switch-tools" to R.string.horizon_switch_runtimes)
        }
        else -> R.string.horizon_android_platform to listOf(
            HORIZON_ANDROID_GAMES to R.string.horizon_tab_games,
            HORIZON_ANDROID_APPS to R.string.horizon_tab_apps,
        )
    }
    val section = if (route.startsWith("emu:") || route.startsWith("rom:") || route.startsWith("user:") ||
        route in setOf("store", "pc-runtime")) "desktop" else route
    val selected = sections.indexOfFirst { it.first == section }.coerceAtLeast(0)
    val enterOnTabs = route in setOf("pc", "switch", HORIZON_ANDROID_GAMES, HORIZON_ANDROID_APPS)
    LibraryHeading(stringResource(title), modifier) {
        if (sections.size > 1) {
            SheetChips(
                sections.map { stringResource(it.second) }, selected, navigation = route == section,
                selectedModifier = if (enterOnTabs) Modifier.paneEntry() else Modifier,
            ) {
                onSelect(sections[it].first)
            }
        }
    }
}

@Composable
internal fun HandheldHints(showMenu: Boolean) {
    val pal = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = paneMargin(), vertical = 4.dp).testTag("handheld-hints"),
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val quickVisible = showMenu && LocalQuickMenu.current != null
        for ((keys, action) in buildList<Pair<String, Int>> {
            if (quickVisible) add("Start" to R.string.hz_quick_menu)
            add("L2 / R2" to R.string.horizon_pad_pages)
            add("L1 / R1" to R.string.horizon_pad_tabs)
            add("A" to R.string.horizon_pad_select)
            add("B" to R.string.horizon_pad_back)
        }) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(keys, color = pal.onBackground, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, Shape12).padding(horizontal = 7.dp, vertical = 2.dp))
                Text(stringResource(action), color = pal.onBackground, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun LibraryHeading(title: String, modifier: Modifier = Modifier, tabs: @Composable () -> Unit) {
    if (LocalShortPane.current || LocalHandheld.current) {
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!LocalNarrowPane.current) Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 1)
            Box(Modifier.weight(1f)) { tabs() }
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Title(title)
            tabs()
        }
    }
}

@Composable
internal fun HorizonGamePage(route: String, s: FrontEndState, a: FrontEndActions, modifier: Modifier, onSelect: (String) -> Unit) {
    val library = LocalGameLibrary.current ?: return
    val fixedFilter = when (route) {
        "switch" -> LibraryFilter.SWITCH
        "pc" -> LibraryFilter.PC
        HORIZON_ANDROID_GAMES -> LibraryFilter.ANDROID
        else -> null
    }
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var gameId by rememberSaveable { mutableStateOf<String?>(null) }
    var dialog by rememberSaveable { mutableStateOf<GameDialog?>(null) }
    var cardToRestore by rememberSaveable { mutableStateOf<String?>(null) }
    val game = library.games.firstOrNull { it.id == gameId }
    val grid = rememberLazyGridState()
    val gridScope = rememberCoroutineScope()
    val compact = compactLibrary()
    var managing by rememberSaveable { mutableStateOf(false) }
    val homeScroll = rememberScrollState()
    val presentation = LocalHomePresentation.current
    val focus = LocalFrontFocus.current
    val keyboardMode = LocalInputModeManager.current.inputMode != InputMode.Touch
    fun back() {
        library.clearMessage()
        gameId = null
    }
    val open: (Game, String) -> Unit = { item, focusKey ->
        cardToRestore = focusKey
        library.clearMessage()
        gameId = item.id
    }
    LaunchedEffect(gameId, cardToRestore) {
        val key = cardToRestore ?: return@LaunchedEffect
        if (gameId == null) {
            if (keyboardMode && focus != null) {
                if (key.startsWith("reel:")) {
                    focusSoon {
                        when {
                            (focus.attached[key] ?: 0) > 0 -> {
                                // The focus group consults paneEntry() when returning from the detail page.
                                focus.last = key
                                focus.items.getValue(key)
                            }
                            focus.firstTileAttached > 0 -> focus.firstTile
                            else -> focus.primary
                        }
                    }
                } else {
                    focusWithinFrames(done = { focus.last == key }, target = { focus.items[key] ?: FocusRequester.Default })
                }
            }
            cardToRestore = null
        }
    }

    BackHandler(gameId != null && dialog == null) { back() }
    val content = modifier.backButton(gameId != null && dialog == null, ::back)
    if (gameId != null) {
        if (game != null) HorizonGameDetail(game, library, a, content, ::back) { dialog = it }
        else Column(content, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton(stringResource(R.string.horizon_game_back), onClick = ::back)
            Text(stringResource(if (library.discovery == null && !library.scanFailed) R.string.horizon_game_scanning else R.string.horizon_game_missing))
        }
    } else if (route == HORIZON_HOME && presentation?.immersive == true) {
        ImmersiveHome(presentation, library, a.onSteamGame, content, open, onSelect)
    } else if (route == HORIZON_HOME) {
        Column(content.verticalScroll(homeScroll), verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp)) {
            val platforms = LibraryFilter.entries.filter { it != LibraryFilter.FAVORITES }
            LibraryHeading(stringResource(R.string.horizon_game_home)) {
                SheetChips(platforms.map { stringResource(it.label) }, platforms.indexOf(filter).coerceAtLeast(0),
                    navigation = true, selectedModifier = Modifier.paneEntry()) { filter = platforms[it] }
            }
            val games = library.games.filter { filter.platform == null || it.platform == filter.platform }
            val recent = games.filter { it.lastPlayed > 0 }.sortedByDescending { it.lastPlayed }.take(6)
            val quick = recent.firstOrNull { library.playable(it).isNotEmpty() }
            LibraryMessage(library)
            val favorites = games.filter(library::favorite).take(8)
            if (compact && recent.isEmpty() && favorites.isEmpty() && games.isNotEmpty()) {
                HomeGames(R.string.horizon_first_games, "library", games.take(6), library, open) {
                    Text(stringResource(R.string.horizon_first_games_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                HomeGames(R.string.horizon_game_recent, "recent", recent, library, open) {
                    if (quick != null) SecondaryButton(stringResource(R.string.hz_home_launch, quick.title)) {
                        val entry = library.default(quick)
                        if (entry != null) library.launch(quick, entry, a.onSteamGame)
                        else open(quick, "tile:recent:${quick.id}")
                    }
                }
                HomeGames(R.string.horizon_game_favorites, "favorites", favorites, library, open)
            }
        }
    } else {
        val shownFilter = fixedFilter ?: filter
        val games = library.games.filter { row ->
            (shownFilter.platform == null || row.platform == shownFilter.platform) &&
                (shownFilter != LibraryFilter.FAVORITES || library.favorite(row)) &&
                (query.isBlank() || row.title.contains(query.trim(), true) || row.platformId?.contains(query.trim(), true) == true)
        }
        Column(content, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
            if (fixedFilter == null) {
                LibraryHeading(stringResource(R.string.horizon_game_library)) {
                    val views = LibraryFilter.entries
                    SheetChips(views.map { stringResource(it.label) }, views.indexOf(shownFilter),
                        navigation = true, selectedModifier = Modifier.paneEntry()) {
                        filter = views[it]
                        gridScope.launch { grid.scrollToItem(0) }
                    }
                }
            }
            val pc = fixedFilter == LibraryFilter.PC
            val gap = if (compact) 8.dp else 12.dp
            LazyVerticalGrid(GridCells.Adaptive(libraryTileSize()), state = grid,
                modifier = Modifier.weight(1f).testTag("horizon-games"),
                verticalArrangement = Arrangement.spacedBy(gap), horizontalArrangement = Arrangement.spacedBy(gap)) {
                item(key = "toolbar", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        Actions {
                            if (pc) {
                                PrimaryButton(
                                    stringResource(R.string.games_play_steam), enabled = !s.busy, compact = compact,
                                    icon = Icons.Filled.PlayArrow,
                                    modifier = Modifier.testTag("pc-play-steam").controllerConfirm(!s.busy, a.onPlay),
                                    onClick = a.onPlay,
                                )
                            }
                            SearchFilterButton(query, {
                                query = it
                                gridScope.launch { grid.scrollToItem(0) }
                            }, stringResource(R.string.horizon_game_search))
                            if (compact) {
                                SecondaryButton(stringResource(if (managing) R.string.horizon_hide_tools else R.string.horizon_manage),
                                    compact = true, modifier = Modifier.testTag("horizon-manage")) { managing = !managing }
                            }
                            if (!compact || managing || pc && s.pcFolderImporting) {
                                SecondaryButton(stringResource(R.string.horizon_game_add), compact = compact,
                                    modifier = Modifier.paneItem("horizon:add")) { dialog = GameDialog.GAME }
                                if (pc) {
                                    SecondaryButton(stringResource(R.string.horizon_pc_steam_page), compact = compact) { onSelect("steam") }
                                    PcGameImportActions(s, a)
                                    SecondaryButton(stringResource(R.string.horizon_pc_manage_games), compact = compact) { onSelect("games") }
                                    if (library.discovery?.droidDeck != null) SecondaryButton(stringResource(R.string.horizon_game_open_droiddeck), onClick = library::openDroidDeck)
                                } else SecondaryButton(stringResource(R.string.horizon_game_bind_apk), compact = compact) { dialog = GameDialog.APK }
                            }
                        }
                        LibraryMessage(library)
                        if (games.isEmpty()) Text(stringResource(when {
                            library.discovery == null && !library.scanFailed -> R.string.horizon_game_scanning
                            query.isNotBlank() -> R.string.horizon_game_no_results
                            else -> R.string.horizon_game_empty
                        }), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(games, key = { "game:${it.id}" }) { row ->
                    GameCard(row, library, showPlatform = fixedFilter == null) { open(row, "horizon:grid:${row.id}") }
                }
            }
        }
    }

    fun setGame(id: String?) {
        if (id != null) {
            gameId = id
            dialog = null
        }
    }
    when (dialog) {
        GameDialog.GAME -> MetadataDialog(game, fixedFilter?.platform ?: filter.platform, library, { dialog = null }, ::setGame)
        GameDialog.APK -> ApkBindingDialog(game, (fixedFilter ?: filter) == LibraryFilter.SWITCH, library, { dialog = null }, ::setGame)
        GameDialog.DROIDDECK -> if (game != null) DroidDeckBindingDialog(game, library, { dialog = null }, ::setGame)
        GameDialog.REMOVE -> if (game != null) LibraryDialog(
            stringResource(R.string.horizon_game_remove), { dialog = null },
            text = { Text(stringResource(R.string.horizon_game_remove_confirm)) },
        ) {
            SecondaryButton(stringResource(R.string.horizon_game_remove)) {
                if (library.remove(game)) {
                    dialog = null
                    back()
                }
            }
        }
        null -> Unit
    }
}

@Composable
private fun HomeGames(
    @StringRes title: Int,
    row: String,
    games: List<Game>,
    library: GameLibrary,
    open: (Game, String) -> Unit,
    action: @Composable () -> Unit = {},
) {
    HorizonWorkspaceSection(stringResource(title)) {
        action()
        if (games.isEmpty()) Text(stringResource(R.string.horizon_game_empty_section), style = MaterialTheme.typography.bodyMedium)
        else ArtGrid(games.map { game ->
            val key = "$row:${game.id}"
            Tile(game.title, stringResource(game.platform.label()), game.cover, key, iconBitmap = game.icon(library)) { open(game, "tile:$key") }
        })
    }
}

@Composable
private fun GameCard(game: Game, library: GameLibrary, showPlatform: Boolean, open: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hot = rememberHot(src)
    val pal = LocalPalette.current
    val compact = compactLibrary()
    Column(Modifier.fillMaxWidth().paneItem("horizon:grid:${game.id}").glideBorder(hot, Shape12, pal.signal)
        .background(pal.surface.wallpaperPanelTint(), Shape12)
        .clickable(interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current, onClick = open)
        .controllerConfirm(onClick = open).padding(if (compact) 7.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp)) {
        GameArtwork(game.cover, null, game.title, Modifier.fillMaxWidth(), game.icon(library))
        Text(game.title, style = MaterialTheme.typography.titleSmall, color = pal.onBackground, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (showPlatform) Text(stringResource(game.platform.label()), style = MaterialTheme.typography.labelMedium, color = pal.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HorizonGameDetail(game: Game, library: GameLibrary, a: FrontEndActions, modifier: Modifier, back: () -> Unit, open: (GameDialog) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val latestGame by rememberUpdatedState(game)
    var background by rememberSaveable { mutableStateOf(false) }
    var imageProblem by remember(game.id) { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val importArt = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            val isBackground = background
            scope.launch {
                try {
                    val file = withContext(Dispatchers.IO) { importImage(context, uri, if (isBackground) 1440 else 800) }
                    val current = latestGame
                    val before = if (isBackground) current.background else current.cover
                    val updated = if (isBackground) current.copy(background = file) else current.copy(cover = file)
                    if (library.save(updated)) {
                        if (before?.parentFile == file.parentFile && library.games.none { it.cover == before || it.background == before }) before?.delete()
                    } else file.delete()
                    imageProblem = false
                } catch (_: IOException) {
                    imageProblem = true
                } catch (_: SecurityException) {
                    imageProblem = true
                } finally {
                    importing = false
                }
            }
        }
    }
    val chosen = library.default(game)
    val play = gamePlayAction(game, library, chosen) { library.launch(game, it, a.onSteamGame) }
    val playable = play != null
    val playFocus = remember(game.id, playable) { FocusRequester() }
    var focused by remember(game.id, playable) { mutableStateOf(false) }
    val requestPlayFocus = Modifier.focusRequester(playFocus).onFocusChanged { focused = it.isFocused }
    val keyboardMode = LocalInputModeManager.current.inputMode != InputMode.Touch
    LaunchedEffect(playFocus) { if (keyboardMode) focusWithinFrames(done = { focused }) { playFocus } }
    Box(modifier) {
        game.background?.let { CoverImage(it, Modifier.fillMaxSize().alpha(0.16f)) }
        HorizonWorkspace(game.title, Modifier.fillMaxSize(), stringResource(game.platform.label())) {
            Actions {
                PrimaryButton(stringResource(R.string.horizon_game_play), enabled = playable, main = true,
                    modifier = Modifier.testTag("horizon-play").then(if (playable) requestPlayFocus else Modifier)
                        .controllerConfirm(playable) { play?.invoke() }) { play?.invoke() }
                SecondaryButton(stringResource(R.string.horizon_game_back), modifier = if (!playable) requestPlayFocus else Modifier, onClick = back)
                SecondaryButton(stringResource(if (library.favorite(game)) R.string.horizon_game_unfavorite else R.string.horizon_game_favorite)) { library.toggleFavorite(game) }
                SecondaryButton(stringResource(R.string.horizon_game_edit)) { open(GameDialog.GAME) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                GameArtwork(game.cover, null, game.title, Modifier.size(96.dp), game.icon(library))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    game.platformId?.let { Text(stringResource(R.string.horizon_game_original_id, it), color = colors.onSurfaceVariant) }
                    Text(stringResource(when (library.installation(game)) {
                        InstallStatus.INSTALLED -> R.string.horizon_game_installed
                        InstallStatus.UNKNOWN -> R.string.horizon_game_installation_external
                        InstallStatus.MISSING -> R.string.horizon_game_not_installed
                    }), color = colors.onBackground)
                    val recent = game.lastPlayed.takeIf { it > 0 }?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) }
                    Text(recent?.let { stringResource(R.string.horizon_game_last_played, it) } ?: stringResource(R.string.horizon_game_never_played),
                        color = colors.onSurfaceVariant)
                    Text(stringResource(R.string.horizon_game_playtime, game.playedMillis / 3_600_000, game.playedMillis / 60_000 % 60),
                        color = colors.onSurfaceVariant)
                }
            }
            if (game.description.isNotBlank()) Text(game.description, color = colors.onBackground)
            LibraryMessage(library)
            if (game.platform == GamePlatform.PC && game.platformId?.startsWith("steam:") == true) {
                game.platformId.substringAfter(':').toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.let {
                    HorizonGuides(it, game.title)
                }
            }
            HorizonWorkspaceSection(stringResource(R.string.horizon_game_entries)) {
                if (game.entries.isEmpty()) Text(stringResource(R.string.horizon_game_no_entries))
                for (entry in game.entries) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        val runtime = launchEntryLabel(game, entry, library)
                        Text(if (entry.id == game.defaultEntryId) stringResource(R.string.horizon_game_default, runtime) else runtime,
                            style = MaterialTheme.typography.titleSmall)
                        LaunchEntryBuildTime(game, entry, library)
                        if (game.platform != GamePlatform.SWITCH && (entry.runtime.isApk || entry.runtime.usesDroidDeck)) {
                            Text(library.entrySource(entry), style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                        }
                        val status = library.status(entry)
                        Text(stringResource(status.label(entry.runtime)), style = MaterialTheme.typography.bodyMedium)
                        if (entry.runtime == GameRuntime.PEANUTS_NATIVE && status == EntryStatus.READY) {
                            val marker = library.peanuts(entry)?.frontend == true
                            Text(stringResource(if (marker) R.string.horizon_peanuts_marker else R.string.horizon_peanuts_nup),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Actions {
                            if (game.entries.size > 1 && entry.id != game.defaultEntryId) {
                                SecondaryButton(stringResource(R.string.horizon_game_set_default)) { library.chooseDefault(game, entry) }
                            }
                            if (game.platform == GamePlatform.SWITCH && game.defaultEntryId == entry.id) {
                                SecondaryButton(stringResource(R.string.horizon_switch_clear_default)) { library.clearDefault(game) }
                            }
                            if (entry.id != chosen?.id && status == EntryStatus.READY) {
                                SecondaryButton(stringResource(R.string.horizon_game_play_once)) { library.launch(game, entry, a.onSteamGame) }
                            }
                            if (entry.runtime.usesDroidDeck) SecondaryButton(stringResource(R.string.horizon_game_unbind)) { library.unbind(game, entry) }
                        }
                    }
                }
                if (game.platform == GamePlatform.SWITCH) {
                    EdenEntryButton(game, library.discovery?.ports.orEmpty())
                }
                Actions {
                    SecondaryButton(stringResource(R.string.horizon_game_bind_apk)) { open(GameDialog.APK) }
                    SecondaryButton(stringResource(R.string.horizon_game_bind_droiddeck)) { open(GameDialog.DROIDDECK) }
                    if (game.entries.any { it.runtime.usesDroidDeck } && library.discovery?.droidDeck != null) {
                        SecondaryButton(stringResource(R.string.horizon_game_open_droiddeck), onClick = library::openDroidDeck)
                    }
                }
            }
            Actions {
                SecondaryButton(stringResource(R.string.horizon_game_cover), enabled = !importing) { background = false; importArt.launch(arrayOf("image/*")) }
                SecondaryButton(stringResource(R.string.horizon_game_background), enabled = !importing) { background = true; importArt.launch(arrayOf("image/*")) }
                if (GameStore.records.any { it.id == game.id }) SecondaryButton(stringResource(R.string.horizon_game_remove)) { open(GameDialog.REMOVE) }
            }
            if (imageProblem) Text(stringResource(R.string.horizon_game_image_error), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun gamePlayAction(
    game: Game, library: GameLibrary, chosen: LaunchEntry?, launch: (LaunchEntry) -> Unit,
): (() -> Unit)? {
    if (chosen != null) {
        if (library.status(chosen) != EntryStatus.READY) return null
        return { launch(chosen) }
    }
    if (game.platform != GamePlatform.SWITCH) return null
    val available = library.playable(game)
    if (available.size < 2) return null
    var picking by rememberSaveable(game.id) { mutableStateOf(false) }
    if (picking) {
        val first = remember { FocusRequester() }
        val keyboardMode = LocalInputModeManager.current.inputMode != InputMode.Touch
        val close = { picking = false }
        AlertDialog(
            modifier = Modifier.backButton(true, close).testTag("switch-entry-picker"),
            onDismissRequest = close,
            title = { Text(stringResource(R.string.horizon_switch_pick)) },
            text = {
                LaunchedEffect(first) { if (keyboardMode) focusSoon { first } }
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    available.forEachIndexed { index, entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            SecondaryButton(launchEntryLabel(game, entry, library),
                                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier) {
                                close()
                                launch(entry)
                            }
                            LaunchEntryBuildTime(game, entry, library)
                        }
                    }
                }
            },
            confirmButton = { SecondaryButton(stringResource(R.string.horizon_game_back), onClick = close) },
        )
    }
    return { picking = true }
}

@Composable
internal fun LibraryMessage(library: GameLibrary) {
    val message = library.message ?: when {
        !GameStore.readable -> R.string.horizon_game_store_error
        library.scanFailed -> R.string.horizon_game_scan_failed
        else -> null
    }
    if (message != null) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun LibraryDialog(title: String, close: () -> Unit, text: @Composable () -> Unit, confirm: @Composable () -> Unit = {}) {
    AlertDialog(onDismissRequest = close, modifier = Modifier.backButton(true, close), title = { Text(title) },
        text = text, confirmButton = confirm, dismissButton = { SecondaryButton(stringResource(R.string.common_cancel), onClick = close) })
}

@Composable
private fun MetadataDialog(game: Game?, initial: GamePlatform?, library: GameLibrary, close: () -> Unit, done: (String?) -> Unit) {
    val confirmedSwitch = game?.entries?.any { library.app(it)?.isNxExport == true } == true
    val choices = if (confirmedSwitch) listOf(GamePlatform.SWITCH) else GamePlatform.entries
    var platform by rememberSaveable { mutableStateOf(game?.platform ?: initial ?: GamePlatform.UNSPECIFIED) }
    var title by rememberSaveable { mutableStateOf(game?.title.orEmpty()) }
    var originalId by rememberSaveable { mutableStateOf(game?.platformId.orEmpty()) }
    var description by rememberSaveable { mutableStateOf(game?.description.orEmpty()) }
    val selectedPlatform = if (confirmedSwitch) GamePlatform.SWITCH else platform
    val invalid = selectedPlatform == GamePlatform.SWITCH && originalId.isNotBlank() && GameCore.platformId(selectedPlatform, originalId) == null
    LibraryDialog(stringResource(if (game == null) R.string.horizon_game_add else R.string.horizon_game_edit), close, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.horizon_game_name)) }, singleLine = true)
            if (confirmedSwitch) Text(stringResource(R.string.horizon_switch_platform))
            else SheetChips(choices.map { stringResource(it.label()) }, choices.indexOf(platform)) {
                val next = choices[it]
                if (platform != next) originalId = ""
                platform = next
            }
            OutlinedTextField(originalId, { originalId = it }, label = {
                Text(stringResource(if (selectedPlatform == GamePlatform.SWITCH) R.string.horizon_game_title_id_field else R.string.horizon_game_id_field))
            }, singleLine = true, isError = invalid)
            if (invalid) Text(stringResource(R.string.horizon_game_bad_title_id), color = MaterialTheme.colorScheme.error)
            OutlinedTextField(description, { description = it }, label = { Text(stringResource(R.string.horizon_game_description)) }, maxLines = 3)
        }
    }) {
        PrimaryButton(stringResource(R.string.horizon_game_save), enabled = title.isNotBlank() && !invalid && GameStore.readable) {
            done(library.edit(game, selectedPlatform, originalId, title, description))
        }
    }
}

@Composable
private fun ApkBindingDialog(game: Game?, switch: Boolean, library: GameLibrary, close: () -> Unit, done: (String?) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var nx by rememberSaveable { mutableStateOf(switch || game?.platform == GamePlatform.SWITCH) }
    val apps = library.discovery?.apps.orEmpty().filter {
        (game == null || game.platform == GamePlatform.SWITCH || !it.isNxExport) &&
            (it.app.label.contains(query.trim(), true) || it.app.packageName.contains(query.trim(), true))
    }
    LibraryDialog(stringResource(R.string.horizon_game_bind_apk), close, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val nativeLabel = stringResource(R.string.horizon_runtime_android)
            val nxLabel = stringResource(if (game == null) R.string.horizon_game_classify_switch_apk else R.string.horizon_runtime_nx_android)
            SheetChips(listOf(nativeLabel, nxLabel), if (nx) 1 else 0) { nx = it == 1 }
            SearchFilterButton(query, { query = it }, stringResource(R.string.horizon_game_apk_search))
            if (game != null) Text(stringResource(R.string.horizon_game_move_binding), style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(apps, key = { it.target }) { item ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = GameStore.readable) {
                        val useNx = nx || item.isNxExport
                        done(library.bind(game, LaunchEntry(if (useNx) GameRuntime.NX2ARM_ANDROID else GameRuntime.ANDROID_NATIVE, item.target), game == null && useNx))
                    }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppIcon(item.app, 32.dp)
                        Column {
                            Text(item.app.label, style = MaterialTheme.typography.titleSmall)
                            Text(item.app.packageName, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (apps.isEmpty()) Text(stringResource(R.string.horizon_game_no_results))
        }
    })
}

@Composable
private fun DroidDeckBindingDialog(game: Game, library: GameLibrary, close: () -> Unit, done: (String?) -> Unit) {
    var target by rememberSaveable { mutableStateOf("") }
    var linux by rememberSaveable { mutableStateOf(false) }
    val id = GameCore.droidDeckId(target)
    LibraryDialog(stringResource(R.string.horizon_game_bind_droiddeck), close, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetChips(listOf(stringResource(R.string.horizon_runtime_droiddeck), stringResource(R.string.horizon_runtime_nx_linux)), if (linux) 1 else 0) {
                linux = it == 1
            }
            Text(stringResource(if (linux) R.string.horizon_game_bind_linux_hint else R.string.horizon_game_bind_deck_hint))
            OutlinedTextField(target, { target = it }, label = { Text(stringResource(R.string.horizon_game_deck_id)) }, singleLine = true,
                isError = target.isNotBlank() && id == null)
            Text(stringResource(R.string.horizon_game_move_binding), style = MaterialTheme.typography.bodySmall)
        }
    }) {
        PrimaryButton(stringResource(R.string.horizon_game_save), enabled = id != null && GameStore.readable) {
            id?.let { done(library.bind(game, LaunchEntry(if (linux) GameRuntime.NX2ARM_LINUX else GameRuntime.DROIDDECK, it))) }
        }
    }
}

private fun Modifier.backButton(enabled: Boolean, back: () -> Unit) = if (!enabled) this else onPreviewKeyEvent {
    val event = it.nativeKeyEvent
    if (event.keyCode != KeyEvent.KEYCODE_BUTTON_B) false else {
        if (event.action == KeyEvent.ACTION_UP) back()
        true
    }
}

internal fun Game.icon(library: GameLibrary): Bitmap? = entries.firstNotNullOfOrNull { library.app(it)?.app?.icon }

@StringRes
internal fun GamePlatform.label(): Int = when (this) {
    GamePlatform.SWITCH -> R.string.horizon_switch_platform
    GamePlatform.PC -> R.string.horizon_pc_tab
    GamePlatform.ANDROID -> R.string.horizon_android_platform
    GamePlatform.UNSPECIFIED -> R.string.horizon_game_unspecified_platform
}

@Composable
private fun launchEntryLabel(game: Game, entry: LaunchEntry, library: GameLibrary): String {
    val name = if (entry.runtime == GameRuntime.EMBEDDED_SWITCH) {
        if (library.edgePort(entry)) "nx2Arm Edge" else stringResource(R.string.horizon_nx_base)
    } else stringResource(entry.runtime.label())
    if (game.platform != GamePlatform.SWITCH) return name
    val sameRuntime = game.entries.filter { it.runtime == entry.runtime }
    if (sameRuntime.size <= 1) return name
    return stringResource(R.string.horizon_switch_numbered_entry, name, sameRuntime.indexOf(entry) + 1)
}

@Composable
private fun LaunchEntryBuildTime(game: Game, entry: LaunchEntry, library: GameLibrary) {
    if (entry.runtime != GameRuntime.EMBEDDED_SWITCH || game.entries.count { it.runtime == entry.runtime } <= 1) return
    val timestamp = library.portBuildTime(entry) ?: return
    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestamp))
    Text(stringResource(R.string.horizon_switch_built_at, date), style = MaterialTheme.typography.bodySmall)
}

@StringRes
private fun GameRuntime.label(): Int = when (this) {
    GameRuntime.ANDROID_NATIVE -> R.string.horizon_runtime_android
    GameRuntime.NX2ARM_ANDROID -> R.string.horizon_runtime_nx_android
    GameRuntime.NX2ARM_LINUX -> R.string.horizon_runtime_nx_linux
    GameRuntime.DROIDDECK -> R.string.horizon_runtime_droiddeck
    GameRuntime.EMBEDDED_SWITCH -> R.string.horizon_game_embedded_switch
    GameRuntime.EMBEDDED_PC -> R.string.horizon_game_embedded_pc
    GameRuntime.HNR -> R.string.horizon_runtime_hnr
    GameRuntime.PROJECT_ANYWHERE -> R.string.horizon_runtime_anywhere
    GameRuntime.PEANUTS_NATIVE -> R.string.horizon_peanuts_name
}

@StringRes
private fun EntryStatus.label(runtime: GameRuntime): Int = when (this) {
    EntryStatus.DISABLED -> R.string.horizon_switch_disabled
    EntryStatus.RUNTIME_MISSING -> R.string.horizon_peanuts_absent
    EntryStatus.READY -> if (runtime.usesDroidDeck) R.string.horizon_game_droiddeck_ready else R.string.horizon_game_entry_ready
    EntryStatus.MISSING -> when {
        runtime == GameRuntime.PEANUTS_NATIVE -> R.string.horizon_peanuts_file_missing
        runtime.usesDroidDeck -> R.string.horizon_game_droiddeck_missing
        else -> R.string.horizon_game_not_installed
    }
    EntryStatus.NEEDS_SETUP -> R.string.horizon_game_entry_setup
    EntryStatus.UNSUPPORTED -> if (runtime.usesDroidDeck) R.string.horizon_game_droiddeck_old else R.string.horizon_game_entry_unsupported
}

private fun importImage(context: Context, uri: Uri, longEdge: Int): File {
    val resolver = context.contentResolver
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    val size = maxOf(options.outWidth, options.outHeight)
    if (size <= 0 || size > 32_768) throw IOException("Unsupported image dimensions")
    options.inJustDecodeBounds = false
    options.inSampleSize = Integer.highestOneBit((size / longEdge).coerceAtLeast(1))
    val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IOException("Image decode failed")
    val ratio = maxOf(bitmap.width, bitmap.height).toFloat() / longEdge
    val scaled = if (ratio > 1) Bitmap.createScaledBitmap(bitmap, (bitmap.width / ratio).toInt().coerceAtLeast(1),
        (bitmap.height / ratio).toInt().coerceAtLeast(1), true) else bitmap
    val directory = File(context.filesDir, "horizon-art")
    val file = File(directory, "${UUID.randomUUID()}.jpg")
    try {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Artwork directory cannot be created")
        file.outputStream().use { if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, it)) throw IOException("Image encode failed") }
        return file
    } catch (e: IOException) {
        file.delete()
        throw e
    } finally {
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
    }
}
