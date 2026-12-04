package com.droiddeck.launcher.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.FrontEndActivity
import com.droiddeck.launcher.R
import com.droiddeck.launcher.agent.AgentHost
import com.droiddeck.launcher.agent.AgentSetup
import com.droiddeck.launcher.stores.download.StoreDownloadService

@Composable
internal fun HorizonUpstreamUpdates(s: FrontEndState, a: FrontEndActions) {
    val context = LocalContext.current
    var profileUnavailable by remember { mutableStateOf(false) }
    HorizonWorkspaceSection(stringResource(R.string.horizon_upstream_updates_title)) {
        Text(stringResource(R.string.horizon_upstream_components_hint), style = MaterialTheme.typography.bodyMedium)
        Actions {
            SecondaryButton(stringResource(R.string.horizon_upstream_components)) { a.onComponentsTab("dxvk") }
            if (BuildConfig.DEBUG) {
                SecondaryButton(stringResource(R.string.horizon_upstream_profiles), enabled = !s.sessionRunning && !s.busy) {
                    profileUnavailable = false
                    try {
                        context.startActivity(Intent().setClassName(context.packageName, "org.projecthorizon.sx.SxBuildActivity")
                            .putExtra("openProfiles", true))
                    } catch (_: ActivityNotFoundException) {
                        profileUnavailable = true
                    }
                }
            }
        }
        if (profileUnavailable) Text(stringResource(R.string.horizon_upstream_profiles_unavailable), color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.horizon_upstream_source_hint), style = MaterialTheme.typography.bodySmall)
    }
    val agentReady = AgentHost.installed && (AgentSetup.ready || AgentSetup.completed(context))
    LabBuilds(s.sessionRunning || s.sessionStarting, onRebuild = if (agentReady) { info ->
        AgentHost.send(context, context.getString(R.string.agent_rebuild_lab, info.label))
        context.startActivity(Intent(context, FrontEndActivity::class.java)
            .putExtra(StoreDownloadService.EXTRA_NAV, "agent")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    } else null)
}
