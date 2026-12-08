package com.droiddeck.launcher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.ui.UpdatesActions
import com.droiddeck.launcher.ui.UpdatesState
import com.droiddeck.launcher.update.AppUpdates
import com.droiddeck.launcher.update.SelfInstaller
import com.droiddeck.launcher.update.UpdateWatch
import java.io.File
import java.io.IOException
import org.projecthorizon.sx.SxSessionState

internal class UpdatesMenu(private val activity: Activity, private val ui: Handler) {
    var catalog by mutableStateOf<AppUpdates.Catalog?>(null)
    var follow by mutableStateOf(AppUpdates.Follow(AppUpdates.Channel.STABLE))
    var checking by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var stage by mutableStateOf<String?>(null)
    var percent by mutableIntStateOf(-1)
    var askPermission by mutableStateOf(false)
    private var pending: (() -> Unit)? = null
    private var lastCheck = 0L
    private var request = 0
    @Volatile private var session = -1
    private fun sessionBusy() = SessionState.running || SxSessionState.busy(activity)

    fun state() = UpdatesState(catalog, follow, checking, error, stage, percent, askPermission)

    fun actions() = UpdatesActions(
        onCheck = { check(force = true) },
        onFollow = ::choose,
        onInstall = ::install,
        onAllowInstalls = {
            askPermission = false
            runCatching { activity.startActivity(SelfInstaller.permissionIntent(activity)) }
                .onFailure { error = activity.getString(R.string.upd_unknown_apps_failed); pending = null }
        },
        onDismissPermission = { askPermission = false; pending = null },
        onSeen = { r -> UpdateWatch.seen(activity, r) },
        onImportRecovery = ::importRecovery,
    )

    val hasUpdate: Boolean get() = AppUpdates.hasUpdate(catalog, follow)

    fun onResume() {
        pending?.takeIf { !askPermission }?.let { install ->
            pending = null
            if (SelfInstaller.canInstall(activity)) install()
        }
        if (!sessionBusy() && com.droiddeck.launcher.update.HorizonComponents.policy !=
            com.droiddeck.launcher.update.HorizonComponents.Policy.MANUAL) check(force = false)
    }

    fun check(force: Boolean) {
        if (checking || stage != null) return
        val now = System.currentTimeMillis()
        if (!force && now - maxOf(lastCheck, catalog?.checkedAt ?: 0L) < 20 * 60_000L) return
        lastCheck = now
        val id = ++request
        checking = true
        Thread({
            val result = runCatching { AppUpdates.refresh(activity) }
            ui.post {
                if (id != request) return@post
                checking = false
                result.onSuccess {
                    catalog = it
                    follow = AppUpdates.follow(activity, it)
                    error = null
                }.onFailure { if (force) error = activity.getString(R.string.upd_couldnt_check, it.message ?: it.javaClass.simpleName) }
            }
        }, "app-updates").start()
    }

    private fun choose(f: AppUpdates.Follow) {
        AppUpdates.setFollow(activity, f)
        UpdateWatch.sync(activity, f, catalog?.let { AppUpdates.release(it, f) })
        follow = f
        error = null
    }

    private fun install(r: AppUpdates.Release) {
        val apk = r.apk ?: run { error = activity.getString(R.string.upd_no_download); return }
        AppUpdates.installBlock(r)?.let { error = it.message(activity); return }
        if (r.versionCode <= AppUpdates.installed().versionCode) {
            error = activity.getString(R.string.horizon_update_not_newer)
            return
        }
        installFrom(activity.getString(R.string.upd_stage_downloading), 0) { progress ->
            SelfInstaller.download(activity, apk, progress)
        }
    }

    private fun importRecovery(uri: Uri) {
        installFrom(activity.getString(R.string.horizon_update_validating), -1) {
            SelfInstaller.importRecovery(activity, uri)
        }
    }

    private fun installFrom(initialStage: String, initialPercent: Int, prepare: ((Int) -> Unit) -> File) {
        if (stage != null || checking) return
        if (sessionBusy()) { error = activity.getString(R.string.upd_stop_first); return }
        if (!SelfInstaller.canInstall(activity)) {
            pending = { installFrom(initialStage, initialPercent, prepare) }
            askPermission = true
            return
        }
        error = null
        session = -1
        stage = initialStage
        percent = initialPercent
        Thread({
            val result = runCatching {
                val file = prepare { pct -> ui.post { percent = pct } }
                if (sessionBusy()) throw IOException(activity.getString(R.string.upd_stop_first))
                ui.post { stage = activity.getString(R.string.upd_stage_installing); percent = -1 }
                SelfInstaller.install(activity, file) { id -> session = id }
            }
            result.onFailure { e -> ui.post { stage = null; error = e.message ?: activity.getString(R.string.upd_failed) } }
        }, "app-update-install").start()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1).let { it < 0 || it != session }) return
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    val safe = confirm?.let { SelfInstaller.safeConfirmIntent(activity, it) }
                    val busy = sessionBusy()
                    if (safe == null || busy) {
                        runCatching { activity.packageManager.packageInstaller.abandonSession(session) }
                            .onFailure { Log.w("HorizonUpdates", "Could not abandon the update session", it) }
                        stage = null
                        error = activity.getString(if (busy) R.string.upd_stop_first else R.string.upd_not_offered)
                        session = -1
                        return
                    }
                    stage = activity.getString(R.string.upd_stage_confirm)
                    if (runCatching { activity.startActivity(safe) }.isFailure) { stage = null; error = activity.getString(R.string.upd_not_offered) }
                }
                PackageInstaller.STATUS_SUCCESS -> stage = null
                else -> {
                    stage = null
                    error = SelfInstaller.describeFailure(activity, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
                }
            }
        }
    }

    fun start() {
        catalog = AppUpdates.cached(activity)
        follow = AppUpdates.follow(activity, catalog)
        val filter = IntentFilter(SelfInstaller.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else activity.registerReceiver(receiver, filter)
    }

    fun unregister() {
        runCatching { activity.unregisterReceiver(receiver) }
    }
}
