package com.droiddeck.launcher.ui

import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.R
import com.droiddeck.launcher.files.HorizonStorage
import com.droiddeck.launcher.runtime.LinuxRuntime
import org.projecthorizon.runtime.PcRuntimeCheck
import java.text.DateFormat
import java.util.Date

@Composable
internal fun PcGameImportActions(s: FrontEndState, a: FrontEndActions) {
    val context = LocalContext.current
    if (s.pcFolderImporting) {
        Text(stringResource(R.string.horizon_pc_import_copying))
        SecondaryButton(stringResource(android.R.string.cancel), onClick = a.onCancelPcFolderImport)
    } else if (s.ready) {
        SecondaryButton(stringResource(R.string.horizon_pc_import_tree), enabled = !s.busy && !s.runtimeActionsBlocked,
            onClick = a.onImportPcFolder)
        SecondaryButton(stringResource(R.string.horizon_pc_workspace_game), enabled = !s.busy && !s.runtimeActionsBlocked) {
            GamesDialogState.pcFolder = HorizonStorage.workspace(context)
        }
    }
}

@Composable
internal fun PcRuntimeSection(s: FrontEndState, a: FrontEndActions, exitCenter: (() -> Unit)? = null) {
    val context = LocalContext.current
    val progress by PcRuntimeCheck.progress.collectAsState()
    val result by PcRuntimeCheck.result.collectAsState()
    LaunchedEffect(context) { PcRuntimeCheck.restore(context) }
    val checking = progress != PcRuntimeCheck.Progress.IDLE
    val available = s.runtimeIdle && !s.removalPending && !checking
    val summary = when {
        s.busy && s.percent >= 0 -> stringResource(R.string.setup_runtime_progress, s.stage, s.percent)
        s.busy -> s.stage.ifBlank { stringResource(R.string.horizon_pc_preparing) }
        s.removalPending -> stringResource(R.string.hz_runtime_pending)
        s.ready -> stringResource(R.string.horizon_pc_ready, s.installed.orEmpty())
        s.installed != null -> stringResource(R.string.hz_runtime_incomplete, s.installed)
        else -> stringResource(R.string.horizon_pc_missing)
    }
    HorizonWorkspaceSection(stringResource(R.string.horizon_workspace_environment)) {
        Text(summary)
        when {
            s.sessionRunning -> {
                Text(stringResource(R.string.horizon_pc_session, s.running.orEmpty()))
                SecondaryButton(stringResource(R.string.horizon_pc_resume)) { exitCenter?.invoke(); a.onResume() }
            }
            !s.removalPending && (!s.ready || exitCenter != null) -> {
                if (s.available != null) Text(stringResource(R.string.horizon_component_available, s.available))
                if (!available && !checking && !s.busy) Text(stringResource(R.string.horizon_pc_busy))
                val button = when {
                    s.available == null -> R.string.horizon_pc_retry_catalog
                    s.installed == null -> R.string.horizon_pc_install
                    s.installed == s.available -> R.string.hz_runtime_repair
                    else -> R.string.hz_runtime_update
                }
                if (button == R.string.hz_runtime_repair) Text(stringResource(R.string.hz_runtime_repair_hint))
                SecondaryButton(stringResource(button), enabled = available, modifier = Modifier.testTag("runtime-pc-action")) {
                    // The host presents confirmation dialogs for repair and unsupported hardware.
                    if (s.available != null && (s.available == s.installed || (s.installed == null && !s.adreno))) {
                        exitCenter?.invoke()
                    }
                    a.onRuntime()
                }
                if (!s.busy && s.available == null) Text(stringResource(R.string.horizon_pc_no_catalog))
            }
        }
        if (exitCenter == null) PcGameHubEntry()

        if (s.ready && !s.sessionRunning && !s.removalPending) {
            if (checking) {
                Text(stringResource(if (progress == PcRuntimeCheck.Progress.CANCELLING)
                    R.string.horizon_pc_cancelling else R.string.horizon_pc_checking))
                SecondaryButton(stringResource(android.R.string.cancel),
                    enabled = progress == PcRuntimeCheck.Progress.RUNNING, onClick = PcRuntimeCheck::cancel)
            } else {
                Actions {
                    SecondaryButton(stringResource(R.string.horizon_pc_proton), enabled = available) {
                        exitCenter?.invoke()
                        a.onProtons()
                    }
                    SecondaryButton(stringResource(R.string.horizon_pc_check), enabled = available) {
                        val message = when (PcRuntimeCheck.start(context)) {
                            PcRuntimeCheck.Start.STARTED -> null
                            PcRuntimeCheck.Start.BUSY -> R.string.horizon_pc_busy
                            PcRuntimeCheck.Start.MISSING -> R.string.horizon_pc_missing
                        }
                        if (message != null) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                    if (exitCenter == null) SecondaryButton(
                        stringResource(if (s.pcSampleOpening) R.string.horizon_pc_sample_opening else R.string.horizon_pc_sample),
                        enabled = available && !s.pcSampleOpening, onClick = a.onOpenPcSample,
                    )
                }
            }
            result?.let {
                val label = when (it.outcome) {
                    PcRuntimeCheck.Outcome.PASSED -> R.string.horizon_pc_passed
                    PcRuntimeCheck.Outcome.FAILED -> R.string.horizon_pc_failed
                    PcRuntimeCheck.Outcome.CANCELLED -> R.string.horizon_pc_cancelled
                    PcRuntimeCheck.Outcome.TIMED_OUT -> R.string.horizon_pc_timed_out
                    PcRuntimeCheck.Outcome.INTERRUPTED -> R.string.horizon_pc_interrupted
                }
                val time = DateFormat.getDateTimeInstance().format(Date(it.timestamp))
                val exit = if (it.code >= 0) " · " + it.code else ""
                Text(stringResource(label) + " · " + time + exit)
                SecondaryButton(stringResource(R.string.horizon_pc_logs)) {
                    exitCenter?.invoke()
                    a.onBrowseFiles(LinuxRuntime.logDir(context))
                }
            }
        }
    }
}
