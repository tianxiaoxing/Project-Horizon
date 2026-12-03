package org.projecthorizon.sx

import android.app.ActivityManager
import android.content.Context

/** Shared with the Linux session owner. The native player has a separate Android process. */
object SxSessionState {
    const val PLAY_PROCESS = ":play"
    @Volatile var converting = false
    @Volatile var saving = false

    fun playing(context: Context): Boolean =
        context.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty()
            .any { it.processName == context.packageName + PLAY_PROCESS }

    fun busy(context: Context): Boolean = converting || saving || playing(context)
}
