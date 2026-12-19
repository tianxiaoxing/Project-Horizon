package com.droiddeck.launcher.ui

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.FrontEndActivity
import com.droiddeck.launcher.R

internal class HomePresentation(context: Context) {
    private val prefs = context.getSharedPreferences("app-ui", Context.MODE_PRIVATE)
    private val audio = context.getSystemService(AudioManager::class.java)
    var immersive by mutableStateOf(prefs.getBoolean("home-immersive", true))
        private set
    var art by mutableIntStateOf(prefs.getInt("home-art", 0))
        private set
    var idle by mutableStateOf(prefs.getBoolean("home-idle", true))
        private set
    var volume by mutableIntStateOf(prefs.getInt("home-sound", 0))
        private set
    var platform by mutableStateOf(LibraryFilter.ALL)
    var favorites by mutableStateOf(false)
    val selection = mutableStateMapOf<String, String>()

    fun layout(value: Boolean) {
        immersive = value
        prefs.edit().putBoolean("home-immersive", value).apply()
    }
    fun backdrop(value: Int) {
        art = value
        prefs.edit().putInt("home-art", value).apply()
    }
    fun hide(value: Boolean) {
        idle = value
        prefs.edit().putBoolean("home-idle", value).apply()
    }
    fun sound(value: Int) {
        volume = value
        prefs.edit().putInt("home-sound", value).apply()
        tick()
    }
    fun tick() {
        if (volume > 0 && audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL)
            audio.playSoundEffect(AudioManager.FX_FOCUS_NAVIGATION_RIGHT, volume / 100f)
    }
}

internal val LocalHomePresentation = staticCompositionLocalOf<HomePresentation?> { null }

@Composable
internal fun HomeStyleRows(host: MenuHost) {
    val style = LocalHomePresentation.current ?: return
    ChoiceRow(host, "home-layout", stringResource(R.string.hz_home_layout), null,
        listOf(true to stringResource(R.string.hz_home_immersive), false to stringResource(R.string.hz_home_classic)),
        style.immersive, onPick = style::layout)
    if (style.immersive) {
        ChoiceRow(host, "home-art", stringResource(R.string.hz_home_backdrop), null,
            listOf(0 to stringResource(R.string.hz_home_auto), 1 to stringResource(R.string.hz_home_game_art),
                2 to stringResource(R.string.hz_home_wall_only)), style.art, onPick = style::backdrop)
        ToggleRow(host, "home-idle", stringResource(R.string.hz_home_idle), stringResource(R.string.hz_home_idle_hint),
            style.idle, onChange = style::hide)
        ChoiceRow(host, "home-sound", stringResource(R.string.hz_home_sounds), null,
            listOf(0 to stringResource(R.string.widgets_off)) + listOf(15, 30, 50, 75, 100).map { it to "$it%" },
            style.volume, onPick = style::sound)
    }
}

internal class HomeIdle {
    private val handler = Handler(Looper.getMainLooper())
    private var enabled = false
    private var swallowTouch = false
    private var wakeKey = KeyEvent.KEYCODE_UNKNOWN
    var hidden by mutableStateOf(false)
        private set
    private val hide = Runnable { hidden = true }

    fun enable(on: Boolean) {
        enabled = on
        handler.removeCallbacks(hide)
        hidden = false
        swallowTouch = false
        wakeKey = KeyEvent.KEYCODE_UNKNOWN
        if (on) reset()
    }

    fun reset() {
        if (!enabled) return
        hidden = false
        handler.removeCallbacks(hide)
        handler.postDelayed(hide, 30_000L)
    }

    fun touch(event: MotionEvent): Boolean {
        if (!enabled) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) swallowTouch = hidden
        reset()
        return swallowTouch
    }

    fun key(event: KeyEvent): Boolean {
        if (!enabled) return false
        val system = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)
            wakeKey = if (hidden && !system) event.keyCode else KeyEvent.KEYCODE_UNKNOWN
        reset()
        if (event.keyCode == KeyEvent.KEYCODE_UNKNOWN || wakeKey != event.keyCode) return false
        if (event.action == KeyEvent.ACTION_UP) wakeKey = KeyEvent.KEYCODE_UNKNOWN
        return true
    }
}

@Composable
internal fun HomeIdleEffect(style: HomePresentation) {
    val context = LocalContext.current
    val owner = context.findActivity() as? FrontEndActivity ?: return
    val active = style.idle && LocalLauncherWallpaperVisible.current && LocalWindowInfo.current.isWindowFocused &&
        context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true
    DisposableEffect(owner, active) {
        owner.homeIdle.enable(active)
        onDispose { owner.homeIdle.enable(false) }
    }
}
