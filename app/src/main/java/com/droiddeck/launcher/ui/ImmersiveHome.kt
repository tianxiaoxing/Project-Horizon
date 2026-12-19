package com.droiddeck.launcher.ui

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import java.util.Date
import kotlinx.coroutines.delay
import org.projecthorizon.library.*

internal fun homeQueue(games: List<Game>, favorite: (Game) -> Boolean, stars: Boolean): List<Game> {
    val pool = if (stars) games.filter(favorite) else games.filter { it.lastPlayed > 0 }.ifEmpty { games }
    return pool.sortedByDescending { it.lastPlayed }.take(12)
}

@Composable
internal fun ImmersiveHome(
    style: HomePresentation, library: GameLibrary, actions: FrontEndActions, modifier: Modifier,
    open: (Game, String) -> Unit, onSelect: (String) -> Unit,
) {
    HomeIdleEffect(style)
    val pal = LocalPalette.current
    val tabs = remember { LibraryFilter.entries.filterNot { it == LibraryFilter.FAVORITES } }
    val filter = style.platform
    val games = remember(library.games, filter) {
        library.games.filter { filter.platform == null || it.platform == filter.platform }
    }
    val shelf = filter.name + if (style.favorites) ".stars" else ".games"
    val queue by remember(games, style, library) {
        derivedStateOf { homeQueue(games, library::favorite, style.favorites) }
    }
    val game = queue.find { it.id == style.selection[shelf] } ?: queue.firstOrNull()
    val wallpaper = LocalLauncherWallpaperVisible.current
    val art = style.art == 1 || (!wallpaper && style.art == 0)
    val label = remember(games) {
        if (games.any { it.lastPlayed > 0 }) R.string.horizon_game_recent else R.string.horizon_first_games
    }
    BoxWithConstraints(modifier.testTag("home-immersive")) {
        val heightAvailable = maxHeight
        val tight = heightAvailable < 400.dp
        val narrow = maxWidth < 505.dp
        val gap = if (tight) 5.dp else 10.dp
        val cardWidth = minOf(maxWidth / (if (narrow) 3.45f else 5.45f), maxHeight * .29f).coerceIn(74.dp, 184.dp)
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).heightIn(min = maxHeight),
            verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.weight(1f)) {
                    SheetChips(tabs.map { stringResource(it.label) }, tabs.indexOf(filter), navigation = true,
                        selectedModifier = Modifier.paneEntry()) {
                        if (style.platform != tabs[it]) style.tick()
                        style.platform = tabs[it]
                    }
                }
                if (!narrow) HomeStatus()
            }
            LibraryMessage(library)
            if (game != null) {
                val focusKey = "reel:" + game.id
                val details = { open(game, focusKey) }
                val entry = library.default(game)
                val ready = entry != null && library.status(entry) == EntryStatus.READY
                val launch: () -> Unit = {
                    if (entry != null && ready) library.launch(game, entry, actions.onSteamGame)
                    else details()
                }
                val height = (heightAvailable - cardWidth - (if (tight) 130.dp else 164.dp))
                    .coerceAtLeast(if (tight) 116.dp else 150.dp)
                HomeHero(game, library, art, wallpaper, tight, narrow, ready, launch, details, Modifier.fillMaxWidth().height(height))
            } else {
                Column(Modifier.fillMaxWidth().heightIn(min = heightAvailable * .45f).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                    Text(stringResource(when {
                        library.discovery == null && !library.scanFailed -> R.string.horizon_game_scanning
                        style.favorites -> R.string.horizon_game_empty_section
                        else -> R.string.hz_home_no_games
                    }), style = MaterialTheme.typography.titleMedium)
                    SecondaryButton(stringResource(R.string.hz_home_browse), compact = true) { onSelect(HORIZON_LIBRARY) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                HomeSection(stringResource(label), !style.favorites, "home-main") {
                    if (style.favorites) style.tick()
                    style.favorites = false
                }
                HomeSection(stringResource(R.string.horizon_game_favorites), style.favorites, "home-stars") {
                    if (!style.favorites) style.tick()
                    style.favorites = true
                }
                Spacer(Modifier.weight(1f))
                if (game != null) Text(stringResource(R.string.hz_home_count, queue.indexOf(game) + 1, queue.size),
                    color = pal.onSurfaceVariant, fontSize = 12.sp, maxLines = 1)
            }
            key(shelf) {
                val reel = rememberScrollState()
                val density = androidx.compose.ui.platform.LocalDensity.current
                val stride = with(density) { (cardWidth + 10.dp).roundToPx() }
                val idx = queue.indexOf(game)
                LaunchedEffect(idx, stride, reel.maxValue) {
                    if (idx >= 0 && reel.maxValue > 0 && reel.maxValue != Int.MAX_VALUE) {
                        val target = (idx * stride - (reel.viewportSize - stride) / 2).coerceIn(0, reel.maxValue)
                        if (Motion.scale == 0f) reel.scrollTo(target) else reel.animateScrollTo(target, Motion.tw(210))
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(reel).padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    queue.forEach { item ->
                        key(item.id) {
                            val id = "reel:" + item.id
                            val active = item.id == game?.id
                            fun choose() {
                                if (style.selection[shelf] != item.id) {
                                    if (!active) style.tick()
                                    style.selection[shelf] = item.id
                                }
                            }
                            val show = { choose(); open(item, id) }
                            HomeCard(item, library, cardWidth, active, Modifier.paneItem(id)
                                .then(if (active) Modifier.firstTile() else Modifier)
                                .onFocusChanged { if (it.isFocused) choose() },
                                { if (active) show() else choose() }, show)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSection(name: String, active: Boolean, tag: String, pick: () -> Unit) {
    val pal = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focus by source.collectIsFocusedAsState()
    Box(Modifier.testTag(tag).semantics { selected = active }.clip(CircleShape)
        .background(if (active) pal.signal.copy(alpha = .16f) else pal.surface.copy(alpha = .42f))
        .glideBorder(focus, CircleShape, pal.signal)
        .clickable(interactionSource = source, indication = LocalIndication.current, onClick = pick)
        .controllerConfirm(onClick = pick).heightIn(min = 36.dp).padding(horizontal = 15.dp),
        contentAlignment = Alignment.Center) {
        Text(name, color = if (active) pal.onBackground else pal.onSurfaceVariant, maxLines = 1,
            fontSize = 13.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun HomeHero(game: Game, library: GameLibrary, art: Boolean, wallpaper: Boolean,
    tight: Boolean, narrow: Boolean, ready: Boolean, launch: () -> Unit, details: () -> Unit, modifier: Modifier) {
    val pal = LocalPalette.current
    val shape = RoundedCornerShape(if (tight) 18.dp else 24.dp)
    val transparent = wallpaper && !art
    BoxWithConstraints(modifier.clip(shape).border(1.dp, pal.onBackground.copy(alpha = .10f), shape)) {
        val roomy = maxHeight >= 218.dp
        val banner = game.background.takeIf { art }
        val hue = remember(game.title) { hueOf(game.title) }
        val surface = pal.surface
        if (banner != null) {
            AsyncImage(model = banner, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxHeight().fillMaxWidth(.76f).align(Alignment.CenterEnd))
            Box(Modifier.fillMaxSize().background(remember(surface, narrow) {
                Brush.horizontalGradient(0f to surface, .28f to surface,
                    .55f to surface.copy(alpha = .82f), 1f to surface.copy(alpha = if (narrow) .62f else 0f))
            }))
        } else {
            Box(Modifier.fillMaxSize().background(remember(surface, hue, transparent) {
                Brush.horizontalGradient(listOf(
                    surface.copy(alpha = if (transparent) .76f else .96f),
                    if (transparent) Color.Transparent else tint(hue, .63f, .82f).copy(alpha = .30f)
                ))
            }))
            if (art && !narrow) {
                HomeEmblem(game, library, hue, roomy, Modifier.align(Alignment.CenterEnd)
                    .fillMaxWidth(.36f).fillMaxHeight())
            }
        }
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if (narrow) 1f else .66f)
            .padding(horizontal = if (tight || narrow) 14.dp else 26.dp),
            verticalArrangement = Arrangement.spacedBy(if (roomy) 10.dp else 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(7.dp).background(pal.signal, CircleShape))
                Text(stringResource(game.platform.label()), fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp)
                val subtitle = when {
                    game.playedMillis >= 60000L -> stringResource(R.string.horizon_game_playtime, game.playedMillis / 3600000, game.playedMillis / 60000 % 60)
                    game.lastPlayed > 0 -> stringResource(R.string.horizon_game_last_played, DateFormat.getDateFormat(LocalContext.current).format(Date(game.lastPlayed)))
                    else -> null
                }
                if (subtitle != null) Text("·  $subtitle", color = pal.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Text(game.title, Modifier.testTag("home-title"), fontWeight = FontWeight.Bold,
                fontSize = if (roomy) 38.sp else if (tight) 25.sp else 30.sp,
                lineHeight = if (roomy) 44.sp else if (tight) 31.sp else 36.sp,
                maxLines = if (roomy) 2 else 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (ready) PrimaryButton(stringResource(R.string.horizon_game_play), compact = tight || narrow,
                    modifier = Modifier.testTag("home-play").controllerConfirm(onClick = launch),
                    icon = Icons.Filled.PlayArrow, onClick = launch)
                SecondaryButton(stringResource(R.string.hz_home_details), compact = tight || narrow,
                    modifier = Modifier.testTag("home-details"), onClick = details)
            }
        }
    }
}

@Composable
private fun HomeEmblem(game: Game, library: GameLibrary, hue: Float, roomy: Boolean, modifier: Modifier) {
    Box(modifier.drawWithCache {
        val glow = tint(hue, .55f, .95f)
        val radius = size.minDimension * .50f
        val wash = Brush.radialGradient(listOf(glow.copy(alpha = .35f), Color.Transparent), radius = radius)
        val line = 1.dp.toPx()
        onDrawBehind {
            drawCircle(wash, radius)
            drawCircle(glow.copy(alpha = .14f), radius * .86f, style = Stroke(line))
            drawCircle(glow.copy(alpha = .25f), radius * .66f, style = Stroke(line))
        }
    }, contentAlignment = Alignment.Center) {
        val icon = game.icon(library)
        val mark = Modifier.sizeIn(maxWidth = 180.dp, maxHeight = 180.dp)
            .fillMaxHeight(.72f).aspectRatio(1f)
        when {
            game.cover != null || icon != null -> Box(mark.clip(RoundedCornerShape(26))
                .background(Color.White.copy(alpha = .08f))
                .border(1.dp, Color.White.copy(alpha = .15f), RoundedCornerShape(26)).padding(6.dp),
                contentAlignment = Alignment.Center) {
                if (game.cover != null) {
                    AsyncImage(model = game.cover, contentDescription = null,
                        contentScale = ContentScale.Inside, modifier = Modifier.fillMaxSize().clip(Shape12))
                } else if (icon != null) {
                    Image(icon.asImageBitmap(), null, Modifier.size(76.dp).clip(RoundedCornerShape(22)),
                        contentScale = ContentScale.Inside)
                }
            }
            else -> Box(mark.clip(RoundedCornerShape(22)).background(artBrush(hue)),
                contentAlignment = Alignment.Center) {
                val title = game.title.trimStart().ifEmpty { "?" }
                Text(title.substring(0, title.offsetByCodePoints(0, 1)).uppercase(),
                    color = Color.White, fontWeight = FontWeight.Black, fontSize = if (roomy) 54.sp else 36.sp)
            }
        }
    }
}

@Composable
private fun HomeCard(game: Game, library: GameLibrary, width: Dp, active: Boolean, modifier: Modifier,
    tap: () -> Unit, confirm: () -> Unit) {
    val pal = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focus by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focus) 1.035f else 1f, Motion.tw(165), label = "homeFocus")
    Column(modifier.width(width).graphicsLayer { scaleX = scale; scaleY = scale }
        .testTag("home-game-" + game.id).semantics { selected = active }
        .clip(Shape12).background(pal.surface.wallpaperPanelTint())
        .glideBorder(focus, Shape12, pal.signal, if (active) pal.signal.copy(alpha = .7f) else pal.line,
            hotWidth = 3.dp, restWidth = if (active) 2.dp else 1.dp)
        .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = tap)
        .controllerConfirm(onClick = confirm)) {
        Box {
            GameArtwork(game.cover, null, game.title, Modifier.fillMaxWidth(), game.icon(library))
            if (library.favorite(game)) Icon(Icons.Filled.Star, stringResource(R.string.horizon_game_favorites),
                tint = Color(0xFFFFD274), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(19.dp)
                    .background(Color.Black.copy(alpha = .6f), CircleShape).padding(2.dp))
        }
        Text(game.title, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
            fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun HomeStatus() {
    val context = LocalContext.current
    val pads = connectedPads().size
    val pal = LocalPalette.current
    var time by remember { mutableStateOf("") }
    var charge by remember { mutableIntStateOf(-1) }
    var online by remember { mutableStateOf(false) }
    val active = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(context, active) {
        val battery = context.getSystemService(BatteryManager::class.java)
        val network = context.getSystemService(ConnectivityManager::class.java)
        val clock = DateFormat.getTimeFormat(context)
        do {
            time = clock.format(Date())
            charge = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            online = network?.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            if (active) delay(15000)
        } while (active)
    }
    Row(Modifier.background(pal.surface.copy(alpha = .5f), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.SportsEsports, stringResource(R.string.hz_home_pad_count, pads),
            tint = if (pads > 0) pal.good else pal.onSurfaceVariant, modifier = Modifier.size(17.dp))
        Icon(if (online) Icons.Filled.Language else Icons.Filled.CloudOff,
            stringResource(if (online) R.string.hz_home_online else R.string.hz_home_offline),
            tint = pal.onSurfaceVariant, modifier = Modifier.size(15.dp))
        if (charge in 0..100) Text("$charge%", fontSize = 12.sp, maxLines = 1,
            color = if (charge < 15) pal.error else pal.onBackground)
        Text(time, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
    }
}
