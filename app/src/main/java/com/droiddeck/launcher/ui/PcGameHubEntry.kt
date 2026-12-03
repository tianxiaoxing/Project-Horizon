package com.droiddeck.launcher.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.droiddeck.launcher.R

internal const val OFFICIAL_GAMEHUB_PACKAGE = "com.xiaoji.egggame"

internal fun gameHubLaunchIntent(context: Context): Intent? =
    context.packageManager.getLaunchIntentForPackage(OFFICIAL_GAMEHUB_PACKAGE)
        ?.takeIf { it.component?.packageName == OFFICIAL_GAMEHUB_PACKAGE }

@Composable
internal fun PcGameHubEntry() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val focus = remember { FocusRequester() }
    var installed by remember(context) { mutableStateOf(gameHubLaunchIntent(context) != null) }
    var awaitingReturn by rememberSaveable { mutableStateOf(false) }
    var leftHorizon by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                installed = gameHubLaunchIntent(context) != null
                revision++
            } else if (event == Lifecycle.Event.ON_PAUSE && awaitingReturn) {
                leftHorizon = true
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(windowFocused, awaitingReturn, leftHorizon, revision) {
        if (awaitingReturn && !windowFocused) leftHorizon = true
        if (awaitingReturn && leftHorizon && windowFocused && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            focusWithinFrames({ !awaitingReturn }) { focus }
        }
    }
    SecondaryButton(
        stringResource(if (installed) R.string.horizon_pc_gamehub_open else R.string.horizon_pc_gamehub_missing),
        modifier = Modifier.focusRequester(focus).onFocusChanged {
            if (it.isFocused && awaitingReturn && leftHorizon && windowFocused) {
                awaitingReturn = false
                leftHorizon = false
            }
        },
    ) {
        val launch = gameHubLaunchIntent(context)
        if (launch != null) {
            try {
                leftHorizon = false
                awaitingReturn = true
                context.startActivity(launch)
                return@SecondaryButton
            } catch (_: ActivityNotFoundException) {
                awaitingReturn = false
            } catch (_: SecurityException) {
                awaitingReturn = false
            }
        }
        installed = false
        Toast.makeText(context, R.string.horizon_pc_gamehub_official, Toast.LENGTH_LONG).show()
    }
}
