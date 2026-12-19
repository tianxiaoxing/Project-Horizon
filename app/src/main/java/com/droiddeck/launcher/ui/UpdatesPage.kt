package com.droiddeck.launcher.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.R
import com.droiddeck.launcher.update.AppUpdates
import com.droiddeck.launcher.update.AppUpdates.Channel
import com.droiddeck.launcher.update.AppUpdates.Follow
import com.droiddeck.launcher.update.AppUpdates.Offer
import com.droiddeck.launcher.update.AppUpdates.Release
import com.droiddeck.launcher.update.HorizonReleases

class UpdatesState(
    val catalog: AppUpdates.Catalog? = null,
    val follow: Follow = Follow(Channel.STABLE),
    val checking: Boolean = false,
    val error: String? = null,
    val stage: String? = null,
    val percent: Int = -1,
    val askPermission: Boolean = false,
) {
    val hasUpdate: Boolean get() = AppUpdates.hasUpdate(catalog, follow)
}

class UpdatesActions(
    val onCheck: () -> Unit = {},
    val onFollow: (Follow) -> Unit = {},
    val onInstall: (Release) -> Unit = {},
    val onAllowInstalls: () -> Unit = {},
    val onDismissPermission: () -> Unit = {},
    val onSeen: (Release) -> Unit = {},
    val onImportRecovery: (Uri) -> Unit = {},
)

@Composable
internal fun UpdatesPage(s: FrontEndState, a: FrontEndActions, modifier: Modifier) {
    val host = rememberMenuHost()
    val u = s.updates
    val actions = a.updates
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val importer = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let(actions.onImportRecovery) }
    val idle = !u.checking && u.stage == null
    val canInstall = idle && !s.sessionRunning && !s.sessionStarting && s.preparingGames.isEmpty()
    val release = u.catalog?.let { AppUpdates.release(it, u.follow) }
    val offer = u.catalog?.let { AppUpdates.offer(it, u.follow) }
    val installed = stringResource(R.string.horizon_update_installed, BuildConfig.VERSION_NAME)
    var center by rememberSaveable { mutableStateOf(false) }
    if (center) RuntimeCenterDialog(s, a) { center = false }

    HorizonWorkspace(stringResource(R.string.upd_title), modifier) {
        HorizonWorkspaceSection(stringResource(R.string.horizon_update_channel)) {
            Text(installed)
            SheetChips(
                listOf(stringResource(R.string.upd_stable), stringResource(R.string.upd_preview)),
                if (u.follow.channel == Channel.NIGHTLY) 1 else 0,
            ) { index ->
                if (idle) actions.onFollow(Follow(if (index == 0) Channel.STABLE else Channel.NIGHTLY))
            }
            Text(stringResource(when {
                u.checking -> R.string.common_checking
                u.catalog == null -> R.string.upd_not_checked
                release == null && u.follow.channel == Channel.STABLE && u.catalog.preview != null -> R.string.horizon_update_preview_only
                release == null -> R.string.horizon_update_no_release
                offer == Offer.UPDATE -> R.string.upd_available
                offer == Offer.AHEAD -> R.string.horizon_update_installed_newer
                else -> R.string.horizon_update_up_to_date
            }))
            if (release != null) {
                ReleaseSummary(release)
                if (offer == Offer.UPDATE && release.apk == null) {
                    Text(stringResource(R.string.horizon_update_missing_asset), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (u.stage != null) {
                Text(if (u.percent < 0) u.stage else stringResource(R.string.upd_stage_percent, u.stage, u.percent))
                if (u.percent < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { (u.percent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
            if (u.error != null) Text(u.error, color = MaterialTheme.colorScheme.error)
            if (s.sessionRunning) Text(stringResource(R.string.upd_stop_first))
            Actions {
                PrimaryButton(
                    stringResource(R.string.store_check_updates), enabled = idle,
                    modifier = Modifier.testTag("horizon-update-check"), onClick = actions.onCheck,
                )
                SecondaryButton(stringResource(R.string.hz_runtime_center), modifier = Modifier.testTag("runtime-center-open")) {
                    center = true
                }
                if (offer == Offer.UPDATE && release?.apk != null) {
                    PrimaryButton(stringResource(R.string.horizon_update_install), enabled = canInstall && AppUpdates.installable(release)) {
                        actions.onInstall(release)
                    }
                }
                SecondaryButton(stringResource(R.string.horizon_update_release_page)) { openUrl(context, release?.url ?: HorizonReleases.PAGE) }
                SecondaryButton(stringResource(R.string.upd_copy_build)) {
                    clipboard.setText(AnnotatedString("$installed · ${s.buildLabel}"))
                    android.widget.Toast.makeText(context, R.string.upd_copied, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }

        HorizonWorkspaceSection(stringResource(R.string.horizon_update_recovery)) {
            Text(stringResource(R.string.horizon_update_recovery_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
            val recovery = u.catalog?.recovery?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
            if (recovery != null) ReleaseSummary(recovery)
            Actions {
                if (recovery?.apk != null) {
                    PrimaryButton(stringResource(R.string.horizon_update_install_recovery), enabled = canInstall && AppUpdates.installable(recovery)) {
                        actions.onInstall(recovery)
                    }
                }
                SecondaryButton(
                    stringResource(R.string.horizon_update_import_recovery), enabled = canInstall,
                    modifier = Modifier.testTag("horizon-update-recovery"),
                ) { importer.launch(arrayOf("*/*")) }
            }
        }

        HorizonUpstreamUpdates(s, a)
        ToggleRow(host, "build-watermark", stringResource(R.string.setup_build_watermark),
            stringResource(R.string.setup_build_watermark_hint), s.buildWatermark) { a.onBuildWatermark() }
    }
    if (u.askPermission) GlideAlertDialog(
        onDismissRequest = actions.onDismissPermission,
        title = { Text(stringResource(R.string.horizon_update_permission)) },
        text = { Text(stringResource(R.string.upd_perm_text)) },
        confirmButton = {
            TextButton(onClick = actions.onAllowInstalls) { Text(stringResource(R.string.upd_open_settings)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissPermission) { Text(stringResource(R.string.upd_not_now)) }
        },
    )
}

@Composable
private fun ReleaseSummary(release: Release) {
    Text(release.title.ifBlank { release.tag }, style = MaterialTheme.typography.titleSmall)
    if (release.summary.isNotBlank()) Text(
        release.summary.take(700),
        maxLines = 6, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
