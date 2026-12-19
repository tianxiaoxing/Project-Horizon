package com.droiddeck.launcher.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.DownloadSource
import org.projecthorizon.runtime.PcRuntimeCheck

internal val FrontEndState.runtimeIdle: Boolean
    get() = !runtimeActionsBlocked && !busy && !sessionRunning && !sessionStarting &&
        preparingGames.isEmpty() && !pcFolderImporting && packageBusyId == null

@Composable
internal fun RuntimeCenterDialog(s: FrontEndState, a: FrontEndActions, onDismiss: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = remember { List(2) { FocusRequester() } }
    val progress by PcRuntimeCheck.progress.collectAsState()
    val idle = s.runtimeIdle && progress == PcRuntimeCheck.Progress.IDLE
    val cycle = { tab = 1 - tab }
    CompositionLocalProvider(LocalFrontFocus provides null) {
        GlideDialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
            CaptureDialogStick()
            Surface(
                modifier = Modifier.padding(8.dp).widthIn(max = 760.dp).fillMaxWidth().heightIn(max = 600.dp),
                shape = Shape16, color = LocalPalette.current.surface, contentColor = LocalPalette.current.onBackground,
            ) {
                Column(
                    Modifier.testTag("runtime-center").controllerBack(onDismiss).bumpers(cycle, cycle).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.hz_runtime_center), modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge)
                        SecondaryButton(stringResource(R.string.horizon_game_back), compact = true, onClick = onDismiss)
                    }
                    SheetChips(listOf("PC · Steam", "Switch"), tab, focus = tabs, navigation = true) { tab = it }
                    LaunchedEffect(tab) { focusSoon { tabs[tab] } }
                    if (tab == 0) {
                        HorizonWorkspace(null, Modifier.weight(1f).fillMaxWidth()) {
                            PcRuntimeSection(s, a, exitCenter = onDismiss)
                            PcDownloadOptions(s, a, idle)
                            HorizonWorkspaceSection(stringResource(R.string.horizon_component_pc)) {
                                Text(stringResource(R.string.hz_runtime_pc_components))
                                PcComponentActions(enabled = idle && s.ready && !s.removalPending) {
                                    onDismiss()
                                    a.onComponentsTab("dxvk")
                                }
                            }
                        }
                    } else if (LocalGameLibrary.current != null) {
                        SwitchShelf(Modifier.weight(1f).fillMaxWidth(), canTest = idle, maintenance = true)
                    } else {
                        Text(stringResource(R.string.horizon_game_scan_failed))
                    }
                }
            }
        }
    }
}

@Composable
private fun PcDownloadOptions(s: FrontEndState, a: FrontEndActions, idle: Boolean) {
    val context = LocalContext.current
    val space = remember(context, s.busy) { Formatter.formatShortFileSize(context, context.filesDir.usableSpace) }
    val source = when (s.downloadSource) {
        DownloadSource.MODE_DIRECT -> R.string.setup_download_source_direct
        DownloadSource.MODE_MIRROR -> R.string.setup_download_source_mirror
        DownloadSource.MODE_CUSTOM -> R.string.setup_download_source_custom
        else -> R.string.setup_download_source_auto
    }
    HorizonWorkspaceSection(stringResource(R.string.setup_group_download)) {
        Text(stringResource(R.string.hz_runtime_download_status, stringResource(source), space))
        Text(stringResource(R.string.hz_runtime_download_hint), style = MaterialTheme.typography.bodySmall)
        Actions {
            if (s.downloadSource != DownloadSource.MODE_AUTO) {
                SecondaryButton(stringResource(R.string.hz_runtime_use_auto), enabled = idle,
                    modifier = Modifier.testTag("runtime-auto-source")) { a.onDownloadSource(DownloadSource.MODE_AUTO) }
            }
            if (s.downloadSource != DownloadSource.MODE_DIRECT) {
                SecondaryButton(stringResource(R.string.hz_runtime_use_direct), enabled = idle) {
                    a.onDownloadSource(DownloadSource.MODE_DIRECT)
                }
            }
        }
    }
}
