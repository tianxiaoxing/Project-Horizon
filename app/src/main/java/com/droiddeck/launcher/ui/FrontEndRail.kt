package com.droiddeck.launcher.ui

import androidx.compose.ui.platform.testTag
import com.droiddeck.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.LaptopWindows
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.droiddeck.launcher.session.SessionPrefs
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import com.droiddeck.launcher.core.PhantomProcessLimit


internal val AttentionAmber = Color(0xFFFFB547)

@Composable
internal fun BottomBar(
    s: FrontEndState, selected: String,
    onSelect: (String) -> Unit, onFocusSelect: (String) -> Unit, a: FrontEndActions, modifier: Modifier,
) {
    val shown = Hops.railPreview?.let(::topLevelPage) ?: selected
    val keys = navigationKeys(s)
    val bounds = remember { androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    val tint = androidx.compose.runtime.rememberUpdatedState(LocalPalette.current.signal)
    val content = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val barContext = LocalContext.current
    remember { RailLabels.load(barContext) }
    val iconOnly = !RailLabels.shown
    Row(modifier.fillMaxWidth().background(navigationSurface()), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val itemWidth = with(LocalDensity.current) {
                (constraints.maxWidth / keys.size).toDp().coerceIn(48.dp, 88.dp)
            }
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).onPlaced { content[0] = it }) {
                if (shown in keys) ChipGlide(keys.indexOf(shown), bounds[shown], tint, GlideAxis.Horizontal, corner = 14.dp, fill = 0.14f, outline = 0f)
                Row(Modifier.selectableGroup().padding(vertical = 4.dp), horizontalArrangement = Arrangement.Center) {
                    NavigationItems(s, shown, compact = true, iconOnly = iconOnly, height = if (iconOnly) 48.dp else 56.dp, width = itemWidth,
                        place = { key -> Modifier.onGloballyPositioned { item -> content[0]?.let { bounds[key] = it.localBoundingBoxOf(item) }; Hops.railBounds[key] = item.boundsInRoot() } },
                        onSelect = onSelect, onFocusSelect = onFocusSelect)
                }
            }
        }
        if (s.running != null) ResumeRailItem(s.running, compact = true, iconOnly = true, a.onResume)
    }
}

internal fun navigationKeys(s: FrontEndState) = NavTabs.bar(s)

@Composable
private fun navigationSurface(): Color {
    val surface = MaterialTheme.colorScheme.surface
    return if (LocalLauncherWallpaperVisible.current) surface.copy(alpha = 0.40f) else surface
}

internal object RailLabels {
    var shown by mutableStateOf(true)
        private set

    fun load(context: android.content.Context) {
        shown = SessionPrefs.railLabels(context)
    }

    fun set(context: android.content.Context, show: Boolean) {
        shown = show
        SessionPrefs.setRailLabels(context, show)
    }
}

@Composable
internal fun SideRail(
    s: FrontEndState, selected: String,
    onSelect: (String) -> Unit, onFocusSelect: (String) -> Unit, a: FrontEndActions, modifier: Modifier,
) {
    val railContext = LocalContext.current
    remember { RailLabels.load(railContext) }
    BoxWithConstraints(modifier) {
        val count = navigationKeys(s).size
        val compact = maxHeight < 460.dp || LocalHandheld.current
        val gap = if (compact) 2.dp else 4.dp
        val crowded = maxHeight < 8.dp + 48.dp * count + gap * (count - 1)
        val iconOnly = isNarrowScreen() || !RailLabels.shown || (compact && crowded)
        val railWidth = if (iconOnly) 60.dp else if (compact) 72.dp else 92.dp
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxHeight().width(railWidth).background(navigationSurface()).padding(vertical = if (compact) 4.dp else 12.dp),
        ) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val fit = with(LocalDensity.current) {
                    val available = constraints.maxHeight - gap.roundToPx() * (count - 1)
                    (available / count).toDp().coerceIn(44.dp, if (iconOnly) 48.dp else if (compact) 52.dp else 60.dp)
                }
                val shown = Hops.railPreview?.let(::topLevelPage) ?: selected
                val keys = navigationKeys(s)
                val bounds = remember { androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
                val tint = androidx.compose.runtime.rememberUpdatedState(LocalPalette.current.signal)
                val content = remember { arrayOfNulls<LayoutCoordinates>(1) }
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).onPlaced { content[0] = it }) {
                    if (shown in keys) ChipGlide(keys.indexOf(shown), bounds[shown], tint, GlideAxis.Vertical, corner = 14.dp, fill = 0.14f, outline = 0f)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(gap),
                        modifier = Modifier.fillMaxWidth().selectableGroup(),
                    ) {
                        val place: (String) -> Modifier = { key ->
                            Modifier.onGloballyPositioned { item ->
                                content[0]?.let { bounds[key] = it.localBoundingBoxOf(item) }
                                Hops.railBounds[key] = item.boundsInRoot()
                            }
                        }
                        NavigationItems(s, shown, compact, iconOnly, fit, railWidth - 10.dp, place, onSelect, onFocusSelect)
                    }
                }
            }
            var lastRunning by remember { mutableStateOf("") }
            if (s.running != null) lastRunning = s.running
            AnimatedVisibility(
                s.running != null,
                enter = expandVertically(Motion.sp(0.75f)) + fadeIn(Motion.tw(300)),
                exit = shrinkVertically(Motion.tw(220)) + fadeOut(Motion.tw(180)),
            ) { ResumeRailItem(lastRunning, compact, iconOnly, a.onResume) }
        }
    }
}

// Solid icons in the Steam Deck menu's style; where Steam has the same place (Library, Store, Downloads, Settings) its glyph is used.
internal fun railLabelIcon(key: String): Pair<Int, ImageVector> = when (key) {
    HORIZON_HOME -> R.string.horizon_game_home to Icons.Filled.Home
    HORIZON_LIBRARY -> R.string.rail_games to Icons.Filled.GridView
    HORIZON_ANDROID_GAMES -> R.string.horizon_android_platform to Icons.Filled.Apps
    "steam" -> R.string.rail_steam to Icons.Filled.SportsEsports
    "games" -> R.string.horizon_game_legacy_pc_library to Icons.Filled.GridView
    "soundtracks" -> R.string.rail_music to SoundtrackIcon
    "stores" -> R.string.rail_stores to Icons.Filled.LocalOffer
    "downloads" -> R.string.stores_tab_downloads to Icons.Filled.Download
    "desktop" -> R.string.rail_desktop to Icons.Filled.DesktopWindows
    "components" -> R.string.rail_components to Icons.Filled.Layers
    "agent" -> R.string.rail_agent to Icons.Filled.Terminal
    "pc" -> R.string.horizon_pc_tab to Icons.Filled.LaptopWindows
    "switch" -> R.string.horizon_switch_platform to Icons.Filled.VideogameAsset
    "android-apps" -> R.string.content_android_apps to Icons.Filled.Apps
    "setup" -> R.string.rail_setup to Icons.Filled.Settings
    "storage" -> R.string.rail_storage to Icons.Filled.SdStorage
    "sync" -> R.string.rail_sync to Icons.Filled.Sync
    "decky" -> R.string.rail_decky to DeckyIcon
    "boot-movies" -> R.string.rail_boot_movies to Icons.Filled.Movie
    NavTabs.MORE -> R.string.rail_more to Icons.Filled.MoreHoriz
    else -> R.string.rail_updates to updatesIcon(RunningBuild.kind())
}

internal fun setupNeedsAttention(s: FrontEndState): Boolean = !s.ready || (s.available != null && s.available != s.installed) ||
    PhantomProcessLimit.blocksSteam(s.phantomProcessStatus)

internal fun railBadge(s: FrontEndState, key: String, setupNeedsAttention: Boolean = setupNeedsAttention(s)): Boolean = when (key) {
    "setup" -> setupNeedsAttention
    "sync" -> com.droiddeck.launcher.sync.Syncthing.needsAttention
    "updates" -> s.updates.hasUpdate
    NavTabs.MORE -> NavTabs.more(s).any { it != NavTabs.MORE && railBadge(s, it, setupNeedsAttention) }
    else -> false
}

internal fun railCount(s: FrontEndState, key: String): Int = when (key) {
    "downloads" -> s.storeDownloadsActive
    NavTabs.MORE -> if ("downloads" in NavTabs.more(s)) s.storeDownloadsActive else 0
    else -> 0
}

@Composable
private fun NavigationItems(
    s: FrontEndState, shown: String, compact: Boolean, iconOnly: Boolean, height: Dp, width: Dp,
    place: (String) -> Modifier, onSelect: (String) -> Unit, onFocusSelect: (String) -> Unit,
) {
    val setupNeedsAttention = setupNeedsAttention(s)
    val downloadsAt = if ("downloads" in NavTabs.more(s)) NavTabs.MORE else "downloads"
    for (key in navigationKeys(s)) {
        val (label, base) = railLabelIcon(key)
        val icon = if (key == NavTabs.MORE && MoreTabs.inside) Icons.AutoMirrored.Outlined.ArrowBack else base
        key(key) {
            RailItem(stringResource(label), icon, key, shown == key, compact, iconOnly, height, width,
                badge = railBadge(s, key, setupNeedsAttention),
                count = railCount(s, key),
                place = { k -> if (k == downloadsAt) place(k).onGloballyPositioned { StoresMotion.downloadsChip = it.boundsInRoot() } else place(k) },
                onFocus = { onFocusSelect(key) }) { onSelect(key) }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun RailItem(
    label: String, icon: ImageVector, key: String, current: Boolean, compact: Boolean, iconOnly: Boolean, height: Dp, width: Dp,
    badge: Boolean = false,
    count: Int = 0,
    place: (String) -> Modifier = { Modifier },
    onFocus: () -> Unit = {}, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val wallpaperVisible = LocalLauncherWallpaperVisible.current
    val pal = LocalPalette.current
    val frontFocus = LocalFrontFocus.current
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val hovered by src.collectIsHoveredAsState()
    val pressed by src.collectIsPressedAsState()
    if (frontFocus != null) LaunchedEffect(focused) {
        if (focused) {
            frontFocus.focusedRail = key
            onFocus()
        }
        else if (frontFocus.focusedRail == key) frontFocus.focusedRail = null
    }
    val fg by animateColorAsState(
        if (current) pal.signal else if (focused || hovered || wallpaperVisible) colors.onBackground else colors.onSurfaceVariant,
        Motion.tw(220), label = "railFg",
    )
    val fill by animateColorAsState(
        if (current) Color.Transparent else if (focused || hovered) Color.White.copy(alpha = 0.05f) else Color.Transparent,
        Motion.tw(220), label = "railFill",
    )
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, Motion.sp(0.5f, Spring.StiffnessMedium), label = "railScale")
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(current) { if (current) bringIntoView.bringIntoView() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .then(if (frontFocus != null) Modifier.focusRequester(frontFocus.railFor(key)) else Modifier)
            .testTag("rail-$key")
            .then(place(key))
            .landingPop(Hops.railLanded[key] ?: 0)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(width = width, height = height)
            .bringIntoViewRequester(bringIntoView)
            .clip(Shape14)
            .background(fill)
            .glideBorder(focused, Shape14, pal.signal)
            .hoverable(src)
            .semantics { selected = current }
            .combinedClickable(interactionSource = src, indication = LocalIndication.current, role = Role.Tab,
                onLongClickLabel = stringResource(R.string.hz_quick_menu), onLongClick = LocalQuickMenu.current, onClick = onClick)
            .then(if (iconOnly) Modifier.semantics { contentDescription = label } else Modifier),
    ) {
        if (iconOnly) androidx.compose.animation.Crossfade(icon, animationSpec = Motion.tw(220), label = "railIcon") { Icon(it, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp)) }
        else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (height < 52.dp) 0.dp else 3.dp)) {
            androidx.compose.animation.Crossfade(icon, animationSpec = Motion.tw(220), label = "railIcon") { Icon(it, contentDescription = null, tint = fg, modifier = Modifier.size(if (height < 56.dp) 20.dp else 22.dp)) }
            FitText(label, maxSize = 12.sp, modifier = Modifier.padding(horizontal = if (width < 60.dp) 1.dp else 4.dp), fontWeight = FontWeight.SemiBold, color = fg)
        }
        if (badge) Box(
            modifier = Modifier.align(Alignment.TopEnd).padding(top = if (iconOnly) 7.dp else 8.dp, end = if (iconOnly) 9.dp else 18.dp)
                .size(8.dp).clip(CircleShape).background(AttentionAmber),
        )
        if (count > 0) Text(
            if (count > 9) "9+" else count.toString(),
            fontSize = 10.sp, fontWeight = FontWeight.Bold, color = pal.onSignal, maxLines = 1,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = if (iconOnly) 4.dp else 6.dp, end = if (iconOnly) 5.dp else 12.dp)
                .landingPop().clip(RoundedCornerShape(8.dp)).background(pal.signal).padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun ResumeRailItem(name: String, compact: Boolean, iconOnly: Boolean, onResume: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val hovered by src.collectIsHoveredAsState()
    val resumeDescription = stringResource(R.string.rail_resume_named, name)
    val pulse = rememberInfiniteTransition(label = "pulse")
    val ringScale by pulse.animateFloat(0.4f, 1.6f, infiniteRepeatable(tween(1600, easing = Motion.Ease), RepeatMode.Restart), label = "ring")
    val still = Motion.scale == 0f
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .padding(top = 6.dp)
            .width(if (iconOnly) 52.dp else 80.dp)
            .clip(Shape14)
            .background(pal.good.copy(alpha = if (focused || hovered) 0.20f else 0.12f))
            .glideBorder(focused, Shape14, pal.signal)
            .hoverable(src)
            .clickable(interactionSource = src, indication = LocalIndication.current, role = Role.Button, onClick = onResume)
            .semantics { contentDescription = resumeDescription }
            .padding(vertical = if (iconOnly) 15.dp else if (compact) 6.dp else 9.dp, horizontal = 4.dp),
    ) {
        Box(modifier = Modifier.size(14.dp), contentAlignment = Alignment.Center) {
            if (!still) Box(modifier = Modifier.size(14.dp).graphicsLayer { scaleX = ringScale; scaleY = ringScale; alpha = (1.6f - ringScale) / 1.2f }.border(1.5.dp, pal.good, CircleShape))
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(pal.good))
        }
        if (!iconOnly) {
            Text(stringResource(R.string.resume_session), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, maxLines = 1, softWrap = false)
            Text(name, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
