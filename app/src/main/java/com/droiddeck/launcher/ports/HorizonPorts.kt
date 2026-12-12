package com.droiddeck.launcher.ports

import android.content.Context
import com.droiddeck.launcher.update.AppUpdates
import com.droiddeck.launcher.update.SelfInstaller
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.URI

internal object NativePortInstall {
    private val repoName = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*/[A-Za-z0-9_-][A-Za-z0-9._-]*")
    private val sha = Regex("[a-f0-9]{64}")

    fun releases(repo: String) = if (repoName.matches(repo)) "https://github.com/$repo/releases" else null

    fun verifiedBuild(build: PortCatalog.Apk): Boolean {
        val url = runCatching { URI(build.url) }.getOrNull() ?: return false
        val base = releases(build.repo) ?: return false
        return build.url.startsWith("$base/download/") && url.normalize() == url &&
            url.rawPath.matches(Regex("/[^/]+/[^/]+/releases/download/[^/]+/[^/]+[.]apk", RegexOption.IGNORE_CASE)) &&
            url.rawQuery == null && url.rawFragment == null && build.size > 0 &&
            !build.pkg.isNullOrBlank() && build.signers.any(sha::matches) && sha.matches(build.sha256.orEmpty())
    }

    suspend fun install(context: Context, port: PortCatalog.Port, build: PortCatalog.Apk, progress: (Int) -> Unit) {
        require(verifiedBuild(build) && build.pkg != context.packageName)
        val digest = requireNotNull(build.sha256)
        val asset = AppUpdates.Apk("$digest.apk", build.url, build.size, digest, requireNotNull(build.pkg), 0, build.signers.first())
        val job = currentCoroutineContext()
        val file = SelfInstaller.downloadVerified(context, asset, "native-ports/$digest") {
            job.ensureActive()
            progress(it)
        }
        job.ensureActive()
        PortApk.install(context, port, build, file)?.let { error(it) }
        file.delete()
    }
}
