package com.droiddeck.launcher.ui

import android.content.Intent
import android.widget.Toast
import org.hnr.experimental.HnrPlatform
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import org.projecthorizon.library.PeanutsRuntime
import org.projecthorizon.library.SwitchPreference
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.R

@Composable
internal fun SwitchShelf(modifier: Modifier, canTest: Boolean, maintenance: Boolean = false) {
    val context = LocalContext.current
    val library = LocalGameLibrary.current ?: return
    val host = rememberMenuHost()
    val discovery = library.discovery
    var selectedFolder by remember(context, discovery) { mutableStateOf(PeanutsRuntime.folder(context)) }
    fun directory(uri: android.net.Uri?) {
        try {
            PeanutsRuntime.changeFolder(context, uri)
            selectedFolder = uri
            library.refreshSources()
        } catch (_: SecurityException) {
            Toast.makeText(context, R.string.horizon_peanuts_scan_error, Toast.LENGTH_LONG).show()
        }
    }
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { uri -> if (uri != null) directory(uri) }
    fun open(component: String, option: String? = null) {
        context.startActivity(Intent().setClassName(context.packageName, component).apply {
            if (option != null) putExtra(option, true)
        })
    }
    HorizonWorkspace(title = null, modifier = modifier) {
        HorizonWorkspaceSection(stringResource(R.string.horizon_switch_runtimes)) {
            if (maintenance && !canTest) Text(stringResource(R.string.horizon_pc_busy))
            if (BuildConfig.DEBUG) ToggleRow(host, "switch-nx", stringResource(R.string.horizon_switch_nx),
                stringResource(R.string.horizon_switch_nx_hint), library.nxEnabled, enabled = canTest, onChange = library::enableNx)
            ToggleRow(host, "switch-peanuts", stringResource(R.string.horizon_switch_peanuts), null,
                library.peanutsEnabled, enabled = canTest, onChange = library::enablePeanuts)
            ChoiceRow(host, "switch-preference", stringResource(R.string.horizon_switch_preference), null,
                listOfNotNull(SwitchPreference.NX2ARM to "nx2Arm", SwitchPreference.PEANUTS to "Peanuts Native",
                    if (HnrPlatform.available) SwitchPreference.HNR to "HNR" else null,
                    SwitchPreference.ASK to stringResource(R.string.horizon_switch_ask)),
                library.switchPreference, enabled = canTest, onPick = library::preferSwitch)
            if (maintenance) {
                if (library.scanFailed) Text(stringResource(R.string.horizon_game_scan_failed), color = MaterialTheme.colorScheme.error)
                else if (discovery != null) {
                    if (BuildConfig.DEBUG) Text(stringResource(R.string.hz_runtime_nx_count,
                        discovery.ports.count { it.ready }, discovery.ports.count { !it.ready }))
                    if (selectedFolder != null && !discovery.peanuts.error) {
                        Text(stringResource(R.string.hz_runtime_peanuts_count, discovery.peanuts.games.size))
                    }
                }
                SecondaryButton(stringResource(R.string.hz_runtime_rescan), modifier = Modifier.testTag("runtime-rescan"),
                    enabled = canTest, onClick = library.refreshSources)
            }
        }
        if (HnrPlatform.available) HnrShelf(canTest)
        PeanutsUpdates(canTest)
        HorizonWorkspaceSection(stringResource(R.string.horizon_peanuts_folder)) {
            Text(stringResource(R.string.horizon_peanuts_folder_hint))
            if (library.discovery?.peanuts?.error == true) {
                Text(stringResource(R.string.horizon_peanuts_scan_error), color = MaterialTheme.colorScheme.error)
            }
            Actions {
                SecondaryButton(stringResource(R.string.horizon_peanuts_folder), enabled = canTest) { folder.launch(selectedFolder) }
                if (selectedFolder != null) {
                    if (!maintenance) SecondaryButton(stringResource(R.string.horizon_peanuts_scan), enabled = canTest,
                        onClick = library.refreshSources)
                    SecondaryButton(stringResource(R.string.horizon_peanuts_forget), enabled = canTest) { directory(null) }
                }
                if (discovery?.peanutsLaunchable == true) {
                    SecondaryButton(stringResource(R.string.horizon_peanuts_open), enabled = canTest) {
                        context.packageManager.getLaunchIntentForPackage(PeanutsRuntime.PACKAGE)?.let(context::startActivity)
                    }
                }
            }
        }
        if (BuildConfig.DEBUG && library.nxEnabled) {
            HorizonWorkspaceSection(stringResource(R.string.horizon_game_embedded_switch)) {
                SecondaryButton(stringResource(R.string.horizon_workspace_open_library), enabled = canTest) {
                    open("org.projecthorizon.sx.SxBuildActivity")
                }
                SecondaryButton(stringResource(R.string.horizon_workspace_import_switch), enabled = canTest) {
                    open("org.projecthorizon.sx.SxBuildActivity", "openImport")
                }
                if (maintenance) {
                    Text(stringResource(R.string.horizon_component_nx_types), style = MaterialTheme.typography.bodySmall)
                    NxProfileActions(canTest)
                }
            }
            if (DeveloperTools.on) HorizonWorkspaceSection(stringResource(R.string.horizon_workspace_diagnostics)) {
                SecondaryButton(stringResource(R.string.horizon_workspace_check_switch), enabled = canTest) {
                    open("org.projecthorizon.sx.SxBuildActivity", "openDiagnostics")
                }
                SecondaryButton("Horizon Counter", enabled = canTest) {
                    open("org.projecthorizon.runtime.SwitchWorkloadActivity")
                }
                SecondaryButton("2048 NRO", enabled = canTest) {
                    open("org.projecthorizon.runtime.SwitchHomebrewActivity")
                }
                SecondaryButton(stringResource(R.string.horizon_switch_test), enabled = canTest) {
                    open("org.projecthorizon.runtime.SwitchProbeActivity")
                }
            }
        }
        SwitchCompatibilitySection(canTest)
        Text(stringResource(R.string.horizon_upstream_notice), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
