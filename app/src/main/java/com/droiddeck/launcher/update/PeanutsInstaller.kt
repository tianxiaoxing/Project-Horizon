package com.droiddeck.launcher.update

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.droiddeck.launcher.R
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.projecthorizon.library.PeanutsRuntime

internal object PeanutsInstaller {
    private const val STATUS = "org.projecthorizon.update.PEANUTS_STATUS"
    var progress by mutableStateOf<Int?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var session = -1

    @Suppress("DEPRECATION")
    fun installedVersion(context: Context): Long {
        val info = PeanutsRuntime.packageInfo(context) ?: return 0
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    val supported get() = Build.VERSION.SDK_INT >= 33 && "arm64-v8a" in Build.SUPPORTED_ABIS &&
        com.droiddeck.launcher.core.DeviceSupport.adreno()

    suspend fun install(activity: Activity, apk: AppUpdates.Apk, idle: () -> Boolean, refreshed: () -> Unit) {
        if (progress != null || !idle() || !supported) return
        message = null
        if (!SelfInstaller.canInstall(activity)) {
            activity.startActivity(SelfInstaller.permissionIntent(activity))
            return
        }
        progress = -1
        val app = activity.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                if (id < 0 || id != session) return
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    val safe = confirm?.let { SelfInstaller.safeConfirmIntent(context, it) }
                    if (safe != null && !activity.isFinishing && !activity.isDestroyed &&
                        runCatching { activity.startActivity(safe) }.isSuccess) {
                        message = activity.getString(R.string.horizon_component_ready)
                        return
                    }
                    context.packageManager.packageInstaller.abandonSession(id)
                }
                session = -1
                progress = null
                app.unregisterReceiver(this)
                message = if (status == PackageInstaller.STATUS_SUCCESS) {
                    refreshed()
                    context.getString(R.string.horizon_component_installed_apk)
                } else SelfInstaller.describeFailure(context, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }

        var registered = false
        try {
            val file = withContext(Dispatchers.IO) {
                val target = SelfInstaller.downloadVerified(app, apk, "peanuts-apk") { value ->
                    activity.runOnUiThread { progress = value }
                }
                try {
                    validate(app, target.absolutePath, apk)
                } catch (e: IOException) {
                    target.delete()
                    throw e
                }
                target
            }
            if (!idle() || activity.isFinishing || activity.isDestroyed) {
                message = app.getString(R.string.upd_stop_first)
                return
            }
            ContextCompat.registerReceiver(app, receiver, IntentFilter(STATUS), ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
            // Once the session starts, the receiver owns status and confirmation independently of the page.
            withContext(Dispatchers.IO + NonCancellable) {
                SelfInstaller.install(app, file, PeanutsRuntime.PACKAGE, STATUS, requireUserAction = true) { session = it }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            session = -1
            if (registered) app.unregisterReceiver(receiver)
            message = e.localizedMessage ?: app.getString(R.string.selfinst_download_failed)
        } finally {
            if (session == -1) progress = null
        }
    }

    private fun validate(context: Context, path: String, apk: AppUpdates.Apk) {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(path, SelfInstaller.signingFlags or PackageManager.GET_ACTIVITIES)
            ?: throw IOException(context.getString(R.string.selfinst_unreadable))
        val version = info.longVersionCode
        if (info.packageName != PeanutsRuntime.PACKAGE || version != apk.versionCode.toLong() ||
            info.activities.orEmpty().none { it.name == PeanutsRuntime.ACTIVITY && it.exported && it.permission == null }) {
            throw IOException(context.getString(R.string.horizon_component_unverified))
        }
        if (SelfInstaller.archiveSignerDigests(info).singleOrNull() != PeanutsRuntime.SIGNER) {
            throw IOException(context.getString(R.string.horizon_update_wrong_signature))
        }
        val installed = try {
            pm.getPackageInfo(PeanutsRuntime.PACKAGE, SelfInstaller.signingFlags)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        if (installed != null && (SelfInstaller.archiveSignerDigests(installed).singleOrNull() != PeanutsRuntime.SIGNER ||
                    installed.longVersionCode >= version)) {
            throw IOException(context.getString(R.string.horizon_component_unverified))
        }
    }
}
