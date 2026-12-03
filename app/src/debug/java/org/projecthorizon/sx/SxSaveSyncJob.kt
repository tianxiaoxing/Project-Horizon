package org.projecthorizon.sx

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import java.io.IOException
import java.net.InetAddress
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Dns

class SxSaveSyncJob : JobService() {
    private var run: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        run = CoroutineScope(Dispatchers.IO).launch {
            var retry = false
            try {
                val settings = SxDavSettings(applicationContext)
                val config = settings.load() ?: return@launch
                val scope = SxGuest.scope(applicationContext)
                val network = if (Build.VERSION.SDK_INT >= 28) params.network else null
                val transport = network?.let {
                    SxWebDav.boundClient(it.socketFactory, object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> = it.getAllByName(hostname).toList()
                    })
                }
                for (title in SxAutoSave.titles(scope, config.account)) {
                    if (!isActive) break
                    try {
                        val auto = SxAutoSave(scope, config.account, title)
                        val dav = if (transport == null) SxWebDav(config, title) else SxWebDav(config, title, transport)
                        if (auto.sync(SxSaveStore(scope, title), dav) {
                                isActive && settings.load()?.account == config.account
                            }) retry = true
                    } catch (failure: SSLException) {
                        break
                    } catch (failure: SxWebDav.Rejected) {
                        if (failure.status == 429 || failure.status in 500..599) retry = true
                        if (failure.status == 401 || failure.status == 403) break
                    } catch (_: IOException) {
                        retry = true
                    } catch (_: IllegalStateException) {
                        // A locally conflicting or invalid archive remains visible in manual history.
                    }
                }
            } catch (_: Exception) {
                // An unavailable account can be replaced from the settings page.
            } finally {
                if (isActive) withContext(Dispatchers.Main) { jobFinished(params, retry) }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        run?.cancel()
        run = null
        return true
    }

    companion object {
        private const val ID = 0x48535A

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(ID) != null) return
            scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, SxSaveSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build())
        }
    }
}
