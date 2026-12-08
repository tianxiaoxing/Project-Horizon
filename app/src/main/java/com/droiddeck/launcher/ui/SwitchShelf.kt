package com.droiddeck.launcher.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import org.projecthorizon.library.PeanutsRuntime
import org.projecthorizon.library.SwitchPreference
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.R

@Composable
internal fun SwitchShelf(modifier: Modifier, canTest: Boolean) {
    val context = LocalContext.current
    val library = LocalGameLibrary.current ?: return
    val host = rememberMenuHost()
    fun directory(uri: android.net.Uri?) {
        try {
            PeanutsRuntime.changeFolder(context, uri)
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
            if (BuildConfig.DEBUG) ToggleRow(host, "switch-nx", stringResource(R.string.horizon_switch_nx),
                stringResource(R.string.horizon_switch_nx_hint), library.nxEnabled, enabled = canTest, onChange = library::enableNx)
            ToggleRow(host, "switch-peanuts", stringResource(R.string.horizon_switch_peanuts), null,
                library.peanutsEnabled, enabled = canTest, onChange = library::enablePeanuts)
            Text(stringResource(R.string.horizon_switch_preference))
            SheetChips(listOf("nx2Arm", "Peanuts Native", stringResource(R.string.horizon_switch_ask)), library.switchPreference.ordinal) {
                library.preferSwitch(SwitchPreference.entries[it])
            }
        }
        PeanutsUpdates(canTest)
        HorizonWorkspaceSection(stringResource(R.string.horizon_peanuts_folder)) {
            Text(stringResource(R.string.horizon_peanuts_folder_hint))
            if (library.discovery?.peanuts?.error == true) {
                Text(stringResource(R.string.horizon_peanuts_scan_error), color = MaterialTheme.colorScheme.error)
            }
            Actions {
                PrimaryButton(stringResource(R.string.horizon_peanuts_folder)) { folder.launch(PeanutsRuntime.folder(context)) }
                if (PeanutsRuntime.folder(context) != null) {
                    SecondaryButton(stringResource(R.string.horizon_peanuts_scan), onClick = library.refreshSources)
                    SecondaryButton(stringResource(R.string.horizon_peanuts_forget)) { directory(null) }
                }
                if (library.discovery?.peanutsInstalled == true) {
                    SecondaryButton(stringResource(R.string.horizon_peanuts_open)) {
                        context.packageManager.getLaunchIntentForPackage(PeanutsRuntime.PACKAGE)?.let(context::startActivity)
                    }
                }
            }
        }
        if (BuildConfig.DEBUG && library.nxEnabled) {
            HorizonWorkspaceSection(stringResource(R.string.horizon_game_embedded_switch)) {
                PrimaryButton(stringResource(R.string.horizon_workspace_open_library), main = true) {
                    open("org.projecthorizon.sx.SxBuildActivity")
                }
                SecondaryButton(stringResource(R.string.horizon_workspace_import_switch)) {
                    open("org.projecthorizon.sx.SxBuildActivity", "openImport")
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
        Text(stringResource(R.string.horizon_upstream_notice), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
