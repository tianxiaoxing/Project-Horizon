package com.droiddeck.launcher.ui

import android.content.Intent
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
    fun open(component: String, option: String? = null) {
        context.startActivity(Intent().setClassName(context.packageName, component).apply {
            if (option != null) putExtra(option, true)
        })
    }
    HorizonWorkspace(stringResource(R.string.horizon_switch_platform), modifier) {
        if (BuildConfig.DEBUG) {
            HorizonWorkspaceSection(stringResource(R.string.horizon_workspace_switch_games)) {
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
        } else Text(stringResource(R.string.horizon_switch_empty))
        Text(stringResource(R.string.horizon_upstream_notice), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
