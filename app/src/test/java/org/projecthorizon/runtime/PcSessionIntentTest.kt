package org.projecthorizon.runtime

import android.content.Intent
import com.droiddeck.launcher.session.NoSteamLaunch
import com.droiddeck.launcher.session.SessionService
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class PcSessionIntentTest {
    @Test fun navigationRetainsProtonLaunchForRetry() {
        val args = arrayOf("--app", "2572188158", "--", "/root/Storage/Horizon Win64 Sample.exe")
        val launch = Intent()
            .putExtra(SessionService.EXTRA_MODE, SessionService.MODE_RUN)
            .putExtra(SessionService.EXTRA_PROGRAM, NoSteamLaunch.PROTON_RUN)
            .putExtra(SessionService.EXTRA_PROGRAM_ARGS, args)
            .putExtra(SessionService.EXTRA_GAME_ID, "2572188158")
        for (action in listOf(SessionService.ACTION_RESUME, SessionService.ACTION_HOME_GUIDE)) {
            val resume = Intent(action).putExtra("navigation-option", true)
            PcSessionIntent.retainLaunch(launch, resume)
            assertEquals(action, resume.action)
            assertTrue(resume.getBooleanExtra("navigation-option", false))
            val retry = Intent(resume)
            assertEquals(SessionService.MODE_RUN, retry.getStringExtra(SessionService.EXTRA_MODE))
            assertEquals(NoSteamLaunch.PROTON_RUN, retry.getStringExtra(SessionService.EXTRA_PROGRAM))
            assertArrayEquals(args, retry.getStringArrayExtra(SessionService.EXTRA_PROGRAM_ARGS))
            assertEquals("2572188158", retry.getStringExtra(SessionService.EXTRA_GAME_ID))
        }
    }

    @Test fun steamOrNewLaunchKeepsItsOwnArguments() {
        val steam = Intent().putExtra(SessionService.EXTRA_MODE, SessionService.MODE_STEAM)
        val navigation = Intent(SessionService.ACTION_RESUME)
        PcSessionIntent.retainLaunch(steam, navigation)
        assertNull(navigation.extras)
        val launch = Intent()
            .putExtra(SessionService.EXTRA_MODE, SessionService.MODE_RUN)
            .putExtra(SessionService.EXTRA_PROGRAM, NoSteamLaunch.PROTON_RUN)
        val different = Intent().putExtra(SessionService.EXTRA_MODE, SessionService.MODE_DESKTOP)
        PcSessionIntent.retainLaunch(launch, different)
        assertEquals(SessionService.MODE_DESKTOP, different.getStringExtra(SessionService.EXTRA_MODE))
        assertNull(different.getStringExtra(SessionService.EXTRA_PROGRAM))
    }
}
