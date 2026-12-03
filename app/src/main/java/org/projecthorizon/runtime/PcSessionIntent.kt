package org.projecthorizon.runtime

import android.content.Intent
import android.os.Bundle
import com.droiddeck.launcher.session.NoSteamLaunch
import com.droiddeck.launcher.session.SessionService

internal object PcSessionIntent {
    fun retainLaunch(previous: Intent, incoming: Intent) {
        if (incoming.action != SessionService.ACTION_RESUME &&
            incoming.action != SessionService.ACTION_HOME_GUIDE) return
        if (previous.getStringExtra(SessionService.EXTRA_MODE) != SessionService.MODE_RUN ||
            previous.getStringExtra(SessionService.EXTRA_PROGRAM) != NoSteamLaunch.PROTON_RUN) return

        // A navigation intent resumes this activity. A later retry must still start the same guest.
        val extras = Bundle(previous.extras ?: Bundle())
        incoming.extras?.let(extras::putAll)
        incoming.replaceExtras(extras)
    }
}
