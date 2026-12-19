package com.droiddeck.launcher.ui

import android.content.res.Configuration
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.core.AppUiPrefs
import com.droiddeck.launcher.input.DualScreen
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun scaledAppDensity(base: Density, percent: Int): Density {
    val scale = AppUiPrefs.normalizeScale(percent) / 100f
    return if (scale == 1f) base else Density(base.density * scale, base.fontScale)
}

internal fun scaledAppConfiguration(base: Configuration, percent: Int): Configuration {
    val scale = AppUiPrefs.normalizeScale(percent) / 100f
    if (scale == 1f) return base
    return Configuration(base).apply {
        if (densityDpi > 0) densityDpi = (densityDpi * scale).roundToInt()
        if (screenWidthDp > 0) screenWidthDp = (screenWidthDp / scale).roundToInt()
        if (screenHeightDp > 0) screenHeightDp = (screenHeightDp / scale).roundToInt()
        if (smallestScreenWidthDp > 0) smallestScreenWidthDp = (smallestScreenWidthDp / scale).roundToInt()
    }
}

internal val LocalExternalLauncher = compositionLocalOf { false }
internal val LocalExternalUi = staticCompositionLocalOf<MutableState<AppUiPrefs.ExternalUi>?> { null }
internal val LocalExternalInsets = compositionLocalOf<PaddingValues?> { null }

internal fun useExternalUi(id: Int, flags: Int, builtIn: Boolean, reserved: Boolean): Boolean =
    !reserved && !builtIn && id > Display.DEFAULT_DISPLAY && flags and Display.FLAG_PRESENTATION != 0

internal fun externalAutoScale(widthDp: Int, heightDp: Int): Int {
    val desired = minOf(heightDp.toFloat(), widthDp * 9f / 16f) * 100f / 640f
    return AppUiPrefs.scales.filter { it >= AppUiPrefs.DEFAULT_SCALE }.minBy { abs(it - desired) }
}

internal fun insetConfiguration(base: Configuration, margin: Int): Configuration {
    if (margin == 0) return base
    val remaining = 1f - 2f * margin / 100f
    return Configuration(base).apply {
        screenWidthDp = (screenWidthDp * remaining).roundToInt()
        screenHeightDp = (screenHeightDp * remaining).roundToInt()
        smallestScreenWidthDp = (smallestScreenWidthDp * remaining).roundToInt()
    }
}

@Composable
internal fun LauncherDisplayTheme(
    theme: String?, appScale: Int, ownDisplayId: Int?, reserved: Boolean, content: @Composable () -> Unit,
) {
    val base = LocalConfiguration.current
    val display = LocalView.current.display
    val external = remember(display, ownDisplayId, reserved, base) {
        display != null && display.isValid && display.displayId == ownDisplayId &&
            useExternalUi(display.displayId, display.flags, DualScreen.builtIn(display), reserved)
    }
    LauncherDisplayLayout(theme, appScale, external, content)
}

@Composable
internal fun LauncherDisplayLayout(theme: String?, appScale: Int, external: Boolean, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val options = remember(ctx) { mutableStateOf(AppUiPrefs.externalUi(ctx)) }
    val base = LocalConfiguration.current
    val scale = if (!external) appScale else options.value.scale.takeUnless { it == AppUiPrefs.SCALE_AUTO }
        ?: externalAutoScale(base.screenWidthDp, base.screenHeightDp)
    val margin = if (external) options.value.margin else 0
    DroidDeckTheme(theme, appScale = scale) {
        val scaled = LocalConfiguration.current
        val safe = remember(scaled, margin) { insetConfiguration(scaled, margin) }
        val insets = if (margin == 0) null else PaddingValues(
            (scaled.screenWidthDp * margin / 100f).dp, (scaled.screenHeightDp * margin / 100f).dp)
        CompositionLocalProvider(LocalExternalLauncher provides external, LocalExternalUi provides options,
            LocalConfiguration provides safe, LocalExternalInsets provides insets) {
            val frame = if (insets == null) Modifier else Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background).padding(insets)
            Box(frame) { content() }
        }
    }
}
