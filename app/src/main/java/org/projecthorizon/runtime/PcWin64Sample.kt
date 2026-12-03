package org.projecthorizon.runtime

import android.content.Context
import com.droiddeck.launcher.files.HorizonStorage
import com.droiddeck.launcher.frontend.AddedGames
import com.droiddeck.launcher.session.GameEnvironmentStore
import com.droiddeck.launcher.session.NoSteamLaunch
import java.io.File
import java.nio.file.Files

internal object PcWin64Sample {
    private const val TITLE = "Horizon Win64 Sample"
    private const val ASSET = "horizon/pc/HorizonWin64Sample.exe"

    @Synchronized
    fun register(context: Context): AddedGames.Game {
        val workspace = HorizonStorage.workspace(context)
        val expectedWorkspace = File(context.filesDir.canonicalFile, "workspace")
        check(workspace.canonicalFile == expectedWorkspace)
        val folder = File(workspace, TITLE)
        val executable = File(folder, "$TITLE.exe")
        check(executable.canonicalFile == File(expectedWorkspace, "$TITLE/$TITLE.exe"))
        val bundled = context.assets.open(ASSET).use { it.readBytes() }
        check(folder.isDirectory || folder.mkdirs())

        if (executable.exists()) {
            check(executable.isFile && executable.length() == bundled.size.toLong() &&
                executable.readBytes().contentEquals(bundled)) { "Sample path already contains a different file" }
        } else {
            val staged = File.createTempFile("sample-", ".tmp", folder)
            try {
                staged.writeBytes(bundled)
                Files.move(staged.toPath(), executable.toPath())
            } finally {
                staged.delete()
            }
        }

        val game = when (val result = AddedGames.addExe(context, executable, gameFolder = folder)) {
            is AddedGames.AddResult.Added -> result.game
            is AddedGames.AddResult.Existing -> result.game
            is AddedGames.AddResult.Switched -> result.game
            else -> error("Bundled Windows sample could not be registered")
        }
        check(game.exe.canonicalFile == executable.canonicalFile && game.folder.canonicalFile == folder.canonicalFile)
        GameEnvironmentStore.setGameNoSteam(context, NoSteamLaunch.settingsId(game).toString(), true)
        return game
    }
}
