package com.droiddeck.launcher.ui

import android.view.KeyEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.R

internal val LocalQuickMenu = staticCompositionLocalOf<(() -> Unit)?> { null }
internal enum class QuickPage { MENU, PAD, RUNTIME }

internal fun handleQuickKey(event: KeyEvent, action: (() -> Unit)?): Boolean {
    if (action == null || !event.hasNoModifiers() ||
        (event.keyCode != KeyEvent.KEYCODE_BUTTON_START && event.keyCode != KeyEvent.KEYCODE_F10)) return false
    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) action()
    return true
}

@Composable
internal fun LauncherQuickMenu(
    s: FrontEndState, a: FrontEndActions, show: (QuickPage?) -> Unit, navigate: (String) -> Unit,
) {
    val close = { show(null) }
    val fromKeyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    fun go(key: String) { close(); navigate(key) }
    fun settings(section: SettingsSection) { SetupTabs.openSection = section; go("setup") }
    GlideDialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CaptureDialogStick()
        val pal = LocalPalette.current
        val first = remember { FocusRequester() }
        val view = LocalView.current
        var placed by remember { mutableStateOf(false) }
        val entry = Modifier.focusRequester(first).onGloballyPositioned { placed = true }
        LaunchedEffect(placed) {
            if (!placed) return@LaunchedEffect
            if (fromKeyboard && view.isInTouchMode) view.requestFocusFromTouch()
            first.requestFocus()
        }
        Box(Modifier.fillMaxSize().controllerBack(close).onKeyEvent { handleQuickKey(it.nativeKeyEvent, close) }) {
            Box(Modifier.matchParentSize().tapOutside(close))
            Surface(Modifier.align(Alignment.CenterEnd).widthIn(max = 372.dp).fillMaxWidth().fillMaxHeight()
                .testTag("quick-menu"), color = pal.surface, shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp)) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 6.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.hz_quick_menu), Modifier.weight(1f),
                            fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text("Start  /  F10", color = pal.onSurfaceVariant, fontSize = 12.sp)
                        IconButton(close, modifier = Modifier.controllerConfirm(onClick = close)) {
                            Icon(Icons.Filled.Close, stringResource(R.string.horizon_game_back))
                        }
                    }
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        s.running?.let { name ->
                            QuickRow("resume", Icons.Filled.PlayArrow, stringResource(R.string.rail_resume_named, name),
                                entry) { close(); a.onResume() }
                        }
                        QuickRow("pad", Icons.Filled.SportsEsports, stringResource(R.string.hz_pad_lab),
                            if (s.running == null) entry else Modifier) { show(QuickPage.PAD) }
                        QuickRow("runtime", Icons.Filled.Build, stringResource(R.string.hz_runtime_center)) { show(QuickPage.RUNTIME) }
                        QuickRow("display", Icons.Filled.Tv, stringResource(R.string.hz_quick_display)) { settings(SettingsSection.LAUNCHER) }
                        QuickRow("performance", Icons.Filled.Speed, stringResource(R.string.setup_tab_performance)) { settings(SettingsSection.PERFORMANCE) }
                        if ("downloads" !in NavTabs.hidden) QuickRow("downloads", Icons.Filled.Download,
                            stringResource(R.string.stores_tab_downloads), detail = s.storeDownloadsActive.takeIf { it > 0 }?.toString()) { go("downloads") }
                        if ("updates" !in NavTabs.hidden) QuickRow("updates", Icons.Filled.SystemUpdate, stringResource(R.string.rail_updates),
                            detail = if (s.updates.hasUpdate) stringResource(R.string.hz_quick_update)
                                else BuildConfig.VERSION_NAME) { go("updates") }
                        Spacer(Modifier.padding(vertical = 5.dp).fillMaxWidth().height(1.dp).background(pal.line2))
                        QuickRow("fullscreen", Icons.Filled.Fullscreen, stringResource(R.string.setup_fullscreen),
                            checked = s.launcherFullscreen) { a.onLauncherFullscreen(!s.launcherFullscreen) }
                        QuickRow("haptics", Icons.Filled.Vibration, stringResource(R.string.setup_controller_haptics),
                            checked = s.controllerHaptics) { a.onControllerHaptics(!s.controllerHaptics) }
                        val wall = LocalLauncherWallpaper.current
                        if (wall?.selected?.kind == LauncherWallpaperKind.VIDEO) {
                            QuickRow("audio", Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.horizon_wallpaper_play_sound),
                                checked = wall.playSound) { wall.setAudioEnabled(!wall.playSound) }
                        }
                        Text(stringResource(R.string.hz_quick_touch), Modifier.padding(10.dp),
                            color = pal.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickRow(
    tag: String, icon: ImageVector, label: String, modifier: Modifier = Modifier,
    detail: String? = null, checked: Boolean? = null, click: () -> Unit,
) {
    val pal = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    Row(modifier.testTag("quick-$tag").fillMaxWidth().heightIn(min = 48.dp)
        .clip(Shape12).background(if (hot) pal.signal.copy(alpha = .15f) else pal.surfaceVariant.copy(alpha = .48f))
        .glideBorder(hot, Shape12, pal.signal).controllerConfirm(onClick = click)
        .semantics { if (checked != null) toggleableState = ToggleableState(checked) }
        .clickable(src, LocalIndication.current, role = if (checked == null) Role.Button else Role.Switch, onClick = click)
        .padding(vertical = 8.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        Icon(icon, null, tint = pal.signal, modifier = Modifier.size(21.dp))
        Text(label, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        detail?.let { Text(it, Modifier.widthIn(max = 110.dp), fontSize = 12.sp, color = pal.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (checked == null) Icon(Icons.Filled.ChevronRight, null, tint = pal.onSurfaceVariant, modifier = Modifier.size(18.dp))
        else Icon(if (checked) Icons.Filled.ToggleOn else Icons.Filled.ToggleOff, null,
            tint = if (checked) pal.signal else pal.onSurfaceVariant, modifier = Modifier.size(31.dp))
    }
}
