package org.projecthorizon.library

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import com.droiddeck.launcher.HomeApp

internal object NativePortAdapter {
    private const val NATIVE_ACTIVITY = "android.app.NativeActivity"

    fun recognizes(context: Context, app: HomeApp.LaunchableApp): Boolean {
        if (app.work || app.className != NATIVE_ACTIVITY) return false
        val activity = try {
            context.packageManager.getActivityInfo(app.component, PackageManager.GET_META_DATA)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        return activity.exported && activity.applicationInfo.flags and ApplicationInfo.FLAG_HAS_CODE == 0 &&
            activity.metaData?.getString("android.app.lib_name") == "dmhost"
    }
}

internal data class InstalledGameApp(val app: HomeApp.LaunchableApp, val isNxExport: Boolean) {
    val target = "${app.packageName}#${app.userSerial}"
    val entry get() = LaunchEntry(if (isNxExport) GameRuntime.NX2ARM_ANDROID else GameRuntime.ANDROID_NATIVE, target)

    fun game() = GameCore.discovered(
        if (isNxExport) GamePlatform.SWITCH else GamePlatform.ANDROID, null, app.label, entry,
    )
}

internal data class GameDiscovery(
    val apps: List<InstalledGameApp>,
    val ports: List<EmbeddedPort>,
    val droidDeck: DroidDeckHost?,
    val peanuts: PeanutsRuntime.Scan,
    val peanutsInstalled: Boolean,
    val peanutsLaunchable: Boolean,
    val documents: Set<android.net.Uri> = emptySet(),
) {
    companion object {
        fun scan(context: Context, apps: List<HomeApp.LaunchableApp>): GameDiscovery {
            val deck = DroidDeckHost.find(context)
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val realLaunchers = context.packageManager.queryIntentActivities(launcher, 0).mapTo(hashSetOf()) {
                ComponentName(it.activityInfo.packageName, it.activityInfo.name)
            }
            val installed = apps.filter {
                (it.work || it.component in realLaunchers) && !it.packageName.startsWith("org.projecthorizon.integrated.") &&
                    !DroidDeckHost.isLauncher(it) && it.packageName != deck?.packageName && it.packageName != PeanutsRuntime.PACKAGE
            }.groupBy { it.packageName to it.userSerial }.values.map { activities ->
                val exported = activities.firstOrNull { NativePortAdapter.recognizes(context, it) }
                val main = if (exported == null && !activities.first().work && activities.size > 1) {
                    val component = context.packageManager.getLaunchIntentForPackage(activities.first().packageName)?.component
                    activities.firstOrNull { it.component == component }
                } else null
                InstalledGameApp(exported ?: main ?: activities.first(), exported != null)
            }
            return GameDiscovery(installed, EmbeddedSwitchPorts.scan(context), deck, PeanutsRuntime.scan(context),
                PeanutsRuntime.isInstalled(context), PeanutsRuntime.canLaunch(context),
                context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(hashSetOf()) { it.uri })
        }
    }
}

internal data class DroidDeckHost(val packageName: String, val launcher: ComponentName, val direct: Boolean) {
    fun gameIntent(id: String): Intent = link(id).setClassName(packageName, ACTIVITY)

    fun launcherIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(launcher).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        private const val ACTIVITY = "com.droiddeck.launcher.FrontEndActivity"
        private val packages = listOf("com.droiddeck.launcher", "com.tencent.ig", "com.antutu.benchmark.full", "com.ludashi.benchmark")

        private fun link(id: String) = Intent(Intent.ACTION_VIEW, Uri.parse("droiddeck://game/$id"))

        fun isLauncher(app: HomeApp.LaunchableApp) = app.packageName in packages && app.className.startsWith("com.droiddeck.launcher.")

        fun find(context: Context): DroidDeckHost? {
            val pm = context.packageManager
            val installed = packages.mapNotNull { pkg ->
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
                val launch = pm.queryIntentActivities(intent, 0).firstOrNull {
                    val a = it.activityInfo
                    a.exported && (a.name == ACTIVITY || a.targetActivity == ACTIVITY)
                }?.activityInfo ?: return@mapNotNull null
                val direct = pm.queryIntentActivities(link("1").setPackage(pkg), PackageManager.MATCH_DEFAULT_ONLY)
                    .any { it.activityInfo.name == ACTIVITY && it.activityInfo.exported }
                DroidDeckHost(pkg, ComponentName(pkg, launch.name), direct)
            }
            return installed.firstOrNull { it.direct } ?: installed.firstOrNull()
        }
    }
}
