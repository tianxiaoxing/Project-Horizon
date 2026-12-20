package com.droiddeck.launcher.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.FrontEndActivity
import com.droiddeck.launcher.R
import com.droiddeck.launcher.agent.AgentHost
import com.droiddeck.launcher.agent.AgentSetup
import com.droiddeck.launcher.stores.download.StoreDownloadService
import com.droiddeck.launcher.update.HorizonComponents
import com.droiddeck.launcher.update.HorizonComponents.Policy
import com.droiddeck.launcher.update.PeanutsInstaller
import kotlinx.coroutines.launch
import org.projecthorizon.library.PeanutsRuntime

@Composable
internal fun PeanutsUpdates(idle: Boolean, showCheck: Boolean = true) {
    val activity = LocalContext.current.findActivity() as? FrontEndActivity ?: return
    val library = LocalGameLibrary.current ?: return
    val result = HorizonComponents.results[HorizonComponents.PEANUTS]
    val release = result?.release
    val apk = release?.apk
    val info = PeanutsRuntime.packageInfo(activity)
    val installed = info != null
    val code = if (installed) PeanutsInstaller.installedVersion(activity) else 0
    val progress = PeanutsInstaller.progress
    HorizonWorkspaceSection(stringResource(R.string.horizon_peanuts_name)) {
        Text(info?.let { stringResource(R.string.horizon_component_installed, it.versionName ?: code.toString()) }
            ?: stringResource(R.string.horizon_peanuts_absent))
        if (installed && library.discovery?.peanutsLaunchable == false) {
            Text(stringResource(R.string.hz_runtime_peanuts_blocked), color = MaterialTheme.colorScheme.error)
        }
        Text(stringResource(R.string.horizon_component_requires_android), style = MaterialTheme.typography.bodySmall)
        ComponentRelease(result)
        if (release != null && apk == null) Text(stringResource(R.string.horizon_component_unverified))
        if (apk != null && code >= apk.versionCode) Text(stringResource(R.string.horizon_component_no_update))
        if (progress != null && progress >= 0) Text(stringResource(R.string.upd_stage_percent,
            stringResource(R.string.horizon_component_confirm), progress))
        PeanutsInstaller.message?.let { Text(it) }
        Actions {
            if (showCheck) SecondaryButton(stringResource(R.string.horizon_component_preview), enabled = !HorizonComponents.refreshing) {
                activity.lifecycleScope.launch { HorizonComponents.check(activity, userInitiated = true, all = false) }
            }
            if (apk != null && code < apk.versionCode && PeanutsInstaller.supported) {
                PrimaryButton(stringResource(R.string.horizon_component_confirm), enabled = idle && progress == null) {
                    activity.lifecycleScope.launch {
                        PeanutsInstaller.install(activity, apk, activity::upstreamInstallIdle) {
                            library.enablePeanuts(true)
                            library.refreshSources()
                        }
                    }
                }
            }
            SecondaryButton(stringResource(R.string.horizon_component_source)) {
                openUrl(activity, "https://github.com/${HorizonComponents.PEANUTS}/releases")
            }
        }
    }
}

@Composable
private fun ComponentRelease(result: HorizonComponents.Result?) {
    val release = result?.release
    var notesOpen by remember(release?.tag) { mutableStateOf(false) }
    if (result?.error == true) Text(stringResource(R.string.horizon_component_catalog_error), color = MaterialTheme.colorScheme.error)
    if (release != null) {
        Text(stringResource(R.string.horizon_component_available, release.tag))
        if (release.notes.isNotBlank()) {
            SecondaryButton(stringResource(R.string.horizon_component_notes)) { notesOpen = !notesOpen }
            if (notesOpen) Text(release.notes.take(2400), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun NxProfileActions(idle: Boolean) {
    val context = LocalContext.current
    Actions {
        if (BuildConfig.DEBUG) SecondaryButton(stringResource(R.string.horizon_component_profile_import), enabled = idle) {
            try {
                context.startActivity(Intent().setClassName(context.packageName, "org.projecthorizon.sx.SxBuildActivity")
                    .putExtra("openProfiles", true))
            } catch (_: ActivityNotFoundException) {
                android.widget.Toast.makeText(context, R.string.horizon_upstream_profiles_unavailable, android.widget.Toast.LENGTH_LONG).show()
            }
        }
        SecondaryButton(stringResource(R.string.horizon_component_source)) { openUrl(context, "https://github.com/${HorizonComponents.NX}/releases") }
    }
}

@Composable
internal fun PcComponentActions(enabled: Boolean = true, open: () -> Unit) {
    val context = LocalContext.current
    Actions {
        SecondaryButton(stringResource(R.string.horizon_upstream_components), enabled = enabled, onClick = open)
        SecondaryButton(stringResource(R.string.horizon_component_source)) { openUrl(context, "https://github.com/${HorizonComponents.PC}/releases") }
    }
}

@Composable
internal fun HorizonUpstreamUpdates(s: FrontEndState, a: FrontEndActions) {
    val context = LocalContext.current
    val activity = context.findActivity() as? FrontEndActivity ?: return
    val catalog = HorizonComponents.results
    val idle = !s.sessionRunning && !s.sessionStarting && !s.busy && s.preparingGames.isEmpty()
    HorizonWorkspaceSection(stringResource(R.string.horizon_component_catalog)) {
        Text(stringResource(R.string.horizon_component_policy))
        SheetChips(Policy.entries.map { stringResource(it.label) }, HorizonComponents.policy.ordinal) {
            HorizonComponents.setPolicy(context, Policy.entries[it])
        }
        Text(stringResource(R.string.horizon_component_manual_hint), style = MaterialTheme.typography.bodySmall)
        SecondaryButton(stringResource(R.string.horizon_component_preview), enabled = !HorizonComponents.refreshing) {
            activity.lifecycleScope.launch { HorizonComponents.check(activity, userInitiated = true) }
        }
        if (HorizonComponents.refreshing) Text(stringResource(R.string.common_checking))
    }
    PeanutsUpdates(idle, showCheck = false)
    HorizonWorkspaceSection(stringResource(R.string.horizon_component_nx)) {
        if (BuildConfig.DEBUG) Text(stringResource(R.string.horizon_component_installed, HorizonComponents.NX_BASE + " · Base + Edge"))
        ComponentRelease(catalog[HorizonComponents.NX])
        Text(stringResource(R.string.horizon_component_nx_types), style = MaterialTheme.typography.bodySmall)
        NxProfileActions(idle)
    }
    HorizonWorkspaceSection(stringResource(R.string.horizon_component_pc)) {
        s.installed?.let { Text(stringResource(R.string.horizon_component_installed, it)) }
        s.available?.let { Text(stringResource(R.string.horizon_component_available, it)) }
        val pc = catalog[HorizonComponents.PC]
        if (pc?.error == true) Text(stringResource(R.string.horizon_component_catalog_error))
        if (!pc?.packs.isNullOrEmpty()) {
            Text("上游近期发布的商店组件", style = MaterialTheme.typography.titleSmall)
            pc?.packs?.forEach { pack ->
                SecondaryButton(pack.name + " · " + pack.date + if (pack.matchesHost) " · 与内置版本一致" else " · 版本不同，待适配") {
                    openUrl(context, "https://github.com/${HorizonComponents.PC}/releases/tag/" + pack.tag)
                }
            }
        }
        Text(stringResource(R.string.horizon_upstream_components_hint), style = MaterialTheme.typography.bodyMedium)
        PcComponentActions { a.onComponentsTab("dxvk") }
    }
    val agentReady = AgentHost.installed && (AgentSetup.ready || AgentSetup.completed(context))
    fun agent(task: String?) {
        if (task != null && agentReady) AgentHost.send(context, task)
        context.startActivity(Intent(context, FrontEndActivity::class.java)
            .putExtra(StoreDownloadService.EXTRA_NAV, "agent")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }
    HorizonWorkspaceSection(stringResource(R.string.horizon_component_labs)) {
        Text("DroidDeck 宿主基线 " + HorizonComponents.DECK_BASE + " · 已选用 0.8.0085 的部分功能")
        Text(stringResource(R.string.horizon_ime_upstream), style = MaterialTheme.typography.bodySmall)
        ComponentRelease(catalog[HorizonComponents.DECK])
        Text(stringResource(R.string.horizon_upstream_source_hint), style = MaterialTheme.typography.bodySmall)
        if (HorizonComponents.featureError) Text(stringResource(R.string.horizon_component_catalog_error))
        var selected by remember { mutableStateOf<HorizonComponents.Feature?>(null) }
        val features = HorizonComponents.features
        if (features.isNotEmpty()) SecondaryButton(stringResource(R.string.horizon_component_browse_features)) {
            selected = if (selected == null) features.first() else null
        }
        selected?.let { feature ->
            val index = features.indexOfFirst { it.commit == feature.commit }.coerceAtLeast(0)
            var delivery by remember(feature.commit) { mutableStateOf<HorizonComponents.FeatureDelivery?>(null) }
            LaunchedEffect(feature.commit) { delivery = HorizonComponents.delivery(context, feature) }
            val adapted = delivery == HorizonComponents.FeatureDelivery.LAB
            Text(feature.title)
            Text(stringResource(delivery?.label ?: R.string.common_checking))
            Actions {
                SecondaryButton("‹", enabled = index > 0) { selected = features[index - 1] }
                SecondaryButton("›", enabled = index < features.lastIndex) { selected = features[index + 1] }
                SecondaryButton(stringResource(R.string.horizon_component_source)) {
                    val path = feature.pr?.let { "pull/$it" } ?: "commit/${feature.commit}"
                    openUrl(context, "https://github.com/${HorizonComponents.DECK}/$path")
                }
                if (adapted) SecondaryButton(stringResource(R.string.horizon_component_build_feature), enabled = idle) {
                    val queued = agentReady && AgentHost.selectFirmwareReport(context)
                    android.widget.Toast.makeText(context, if (queued) R.string.horizon_component_build_queued else R.string.horizon_component_build_setup,
                        android.widget.Toast.LENGTH_LONG).show()
                    agent(null)
                }
                SecondaryButton(stringResource(R.string.horizon_component_agent), enabled = idle) {
                    val commit = feature.commit
                    agent(if (adapted) "In the Horizon checkout matching the installed APK, run dd-lab-build --no-restart --firmware-report. This selects the pinned DroidDeck PR #3484. Preserve other work and report any incompatibility."
                    else if (delivery == HorizonComponents.FeatureDelivery.FULL_APK)
                        "Plan a full Horizon APK build for upstream Droid-Deck/DroidDeck commit $commit. Preserve the existing package, signing, UI, and user's changes. Show the adaptation conflicts and build requirements before modifying code."
                    else "Assess the upstream Droid-Deck/DroidDeck commit $commit against the matching Horizon checkout. Identify whether it can use Components, a Lab build, or requires a full APK. Preserve the Horizon interface and existing changes. Show conflicts before editing.")
                }
            }
        }
    }
    LabBuilds(s.sessionRunning || s.sessionStarting,
        onRebuild = if (agentReady) { info -> agent(context.getString(R.string.agent_rebuild_lab, info.label)) } else null)
}
