package org.projecthorizon.runtime

import android.app.Application
import com.droiddeck.launcher.files.HorizonStorage
import com.droiddeck.launcher.frontend.AddedGames
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.session.NoSteamLaunch
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PcWin64SampleTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun sampleRegistersOnceAndUsesTheOfflineProtonCommand() {
        val first = PcWin64Sample.register(context)
        val second = PcWin64Sample.register(context)
        assertEquals(first.gameId, second.gameId)
        assertEquals(1, AddedGames.scan(context).count { it.gameId == first.gameId })
        val game = Library.addedGame(context, first)
        assertTrue(NoSteamLaunch.enabled(context, game))
        val command = requireNotNull(NoSteamLaunch.command(game, first))
        assertEquals(NoSteamLaunch.PROTON_RUN, command.program)
        assertEquals("/root/Storage/Horizon Win64 Sample/Horizon Win64 Sample.exe", command.args.last())
    }

    @Test fun registrationPreservesAnExistingDifferentExecutable() {
        val folder = File(HorizonStorage.workspace(context), "Horizon Win64 Sample").apply { mkdirs() }
        val existing = File(folder, "Horizon Win64 Sample.exe").apply { writeText("Keep this local file") }
        assertThrows(IllegalStateException::class.java) { PcWin64Sample.register(context) }
        assertEquals("Keep this local file", existing.readText())
    }
}
