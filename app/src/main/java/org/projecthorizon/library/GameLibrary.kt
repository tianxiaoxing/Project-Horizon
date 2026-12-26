package org.projecthorizon.library

import android.app.Activity
import android.content.ActivityNotFoundException
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.HomeApp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.ui.GameRef
import com.droiddeck.launcher.ui.LibraryFavorites
import java.io.File
import java.util.UUID

internal enum class EntryStatus { READY, MISSING, NEEDS_SETUP, UNSUPPORTED, DISABLED, RUNTIME_MISSING }
internal enum class InstallStatus { INSTALLED, UNKNOWN, MISSING }
internal data class EmbeddedPort(
    val pack: File,
    val titleId: String,
    val title: String,
    val cover: File?,
    val ready: Boolean,
    val builtAt: Long = 0L,
    val edge: Boolean = false,
    val original: android.net.Uri? = null,
) {
    val entry = LaunchEntry(GameRuntime.EMBEDDED_SWITCH, pack.absolutePath)
}

internal class GameLibrary(
    private val activity: ComponentActivity,
    private val localPc: () -> List<Library.SteamGame>,
    private val localPcReady: () -> Boolean,
    val refreshSources: () -> Unit,
) {
    var discovery by mutableStateOf<GameDiscovery?>(null)
        private set
    var scanFailed by mutableStateOf(false)
        private set
    var message by mutableStateOf<Int?>(null)
        private set
    private val switchPrefs = PeanutsRuntime.preferences(activity)
    var nxEnabled by mutableStateOf(switchPrefs.getBoolean("nx-enabled", true))
        private set
    var peanutsEnabled by mutableStateOf(switchPrefs.getBoolean("peanuts-enabled", true))
        private set
    var switchPreference by mutableStateOf(SwitchPreference.entries.firstOrNull {
        it.name == switchPrefs.getString("preferred", null)
    } ?: SwitchPreference.ASK)
        private set

    fun enableNx(enabled: Boolean) {
        nxEnabled = enabled
        switchPrefs.edit().putBoolean("nx-enabled", enabled).apply()
    }

    fun enablePeanuts(enabled: Boolean) {
        peanutsEnabled = enabled
        switchPrefs.edit().putBoolean("peanuts-enabled", enabled).apply()
    }

    fun preferSwitch(value: SwitchPreference) {
        switchPreference = value
        switchPrefs.edit().putString("preferred", value.name).apply()
    }

    private var handoff: Handoff? = null
    private var embeddedGameId: String? = null
    private var hnrStarted = 0L

    private val pcGames by derivedStateOf {
        localPc().filterNot {
            it.soundtrack || it.library == Library.EPIC_LAUNCHER || it.library == Library.BATTLENET_LAUNCHER || it.library == Library.XBOX_CLOUD
        }.associateBy(Library.SteamGame::gameIdString)
    }

    val games by derivedStateOf {
        val scan = discovery
        val installed = scan?.apps.orEmpty().filter { it.isNxExport || it.app.game }.map(InstalledGameApp::game)
        val ports = scan?.ports.orEmpty().map { port ->
            GameCore.discovered(GamePlatform.SWITCH, port.titleId, port.title, port.entry, cover = port.cover)
        }
        val pc = pcGames.values.map { game ->
            val storeId = game.storeId?.let { "${game.source}:$it" }
            val steamId = if (game.library != Library.ADDED && game.source == Library.SOURCE_STEAM) "steam:${game.gameIdString}" else null
            val platform = if (storeId != null || steamId != null) GamePlatform.PC else GamePlatform.UNSPECIFIED
            GameCore.discovered(
                platform, storeId ?: steamId, game.name, LaunchEntry(GameRuntime.EMBEDDED_PC, game.gameIdString),
                game.art, game.hero, game.lastPlayed * 1000L,
            )
        }
        val peanuts = scan?.peanuts?.games.orEmpty().map { game ->
            GameCore.discovered(GamePlatform.SWITCH, game.titleId, game.title, game.entry)
        }
        GameCore.reconcile(GameStore.records, installed + ports + peanuts + pc).sortedBy { it.title.lowercase() }
    }

    private val embeddedPlayer = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val game = games.firstOrNull { it.id == embeddedGameId }
        embeddedGameId = null
        val started = hnrStarted
        hnrStarted = 0L
        if (started > 0L) {
            val info = result.data
            if (result.resultCode == Activity.RESULT_OK && info?.getBooleanExtra("frame", false) == true && game != null) {
                val duration = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0)
                save(game.copy(lastPlayed = System.currentTimeMillis() - duration, playedMillis = game.playedMillis + duration))
            }
            if (info?.getBooleanExtra("cleanExit", false) != true) {
                android.widget.Toast.makeText(activity, info?.getStringExtra("outcome") ?: "HNR 会话意外结束", android.widget.Toast.LENGTH_LONG).show()
            }
            return@registerForActivityResult
        }
        if (result.resultCode == Activity.RESULT_OK && game != null) {
            val duration = result.data?.getLongExtra("horizon.playedMillis", 0L) ?: 0L
            save(game.copy(lastPlayed = System.currentTimeMillis() - duration, playedMillis = game.playedMillis + duration))
        } else if (result.data?.getBooleanExtra("horizon.launchFailed", false) == true) {
            message = R.string.horizon_game_launch_failed
        }
    }

    init {
        GameStore.load(activity)
        LibraryFavorites.load(activity)
    }

    fun scanned(scan: GameDiscovery) {
        discovery = scan
        scanFailed = false
    }

    fun scanFailed(error: Exception) {
        Log.w("HorizonLibrary", "Discovering installed games failed", error)
        scanFailed = true
    }

    fun clearMessage() { message = null }

    fun app(entry: LaunchEntry): InstalledGameApp? = discovery?.apps?.firstOrNull { it.target == entry.target }

    fun entrySource(entry: LaunchEntry): String = app(entry)?.app?.packageName ?: entry.target.substringBefore('#')

    fun edgePort(entry: LaunchEntry) = discovery?.ports?.any { it.entry.id == entry.id && it.edge } == true

    fun portBuildTime(entry: LaunchEntry): Long? =
        discovery?.ports?.firstOrNull { it.entry.id == entry.id }?.builtAt?.takeIf { it > 0L }

    fun favorite(game: Game): Boolean = game.favorite ?: game.entries.any { entry ->
        val pc = entry.takeIf { it.runtime == GameRuntime.EMBEDDED_PC }?.let { pcGames[it.target] }
        pc != null && (pc.storeId?.let { "${pc.source}:$it" } ?: GameRef.key(pc)) in LibraryFavorites.keys
    }

    fun toggleFavorite(game: Game) = save(game.copy(favorite = !favorite(game)))

    fun status(entry: LaunchEntry): EntryStatus {
        if (entry.runtime.usesNx2Arm && !nxEnabled) return EntryStatus.DISABLED
        return when (entry.runtime) {
            GameRuntime.PEANUTS_NATIVE -> when {
                !peanutsEnabled -> EntryStatus.DISABLED
                discovery?.peanutsInstalled != true -> EntryStatus.RUNTIME_MISSING
                discovery?.peanutsLaunchable != true -> EntryStatus.UNSUPPORTED
                peanuts(entry) == null -> EntryStatus.MISSING
                else -> EntryStatus.READY
            }
            GameRuntime.ANDROID_NATIVE, GameRuntime.NX2ARM_ANDROID -> if (app(entry) != null) EntryStatus.READY else EntryStatus.MISSING
        GameRuntime.EMBEDDED_SWITCH -> when (discovery?.ports?.firstOrNull { it.entry.id == entry.id }?.ready) {
            true -> EntryStatus.READY
            false -> EntryStatus.NEEDS_SETUP
            null -> EntryStatus.MISSING
        }
        GameRuntime.EMBEDDED_PC -> when {
            entry.target !in pcGames -> EntryStatus.MISSING
            !localPcReady() -> EntryStatus.NEEDS_SETUP
            else -> EntryStatus.READY
        }
        GameRuntime.DROIDDECK, GameRuntime.NX2ARM_LINUX -> when (discovery?.droidDeck?.direct) {
            true -> EntryStatus.READY
            false -> EntryStatus.UNSUPPORTED
            null -> EntryStatus.MISSING
        }
        GameRuntime.HNR -> when {
            !org.hnr.experimental.HnrPlatform.available -> EntryStatus.UNSUPPORTED
            HnrRuntime.source(entry) !in discovery?.documents.orEmpty() -> EntryStatus.MISSING
            else -> EntryStatus.READY
        }
        GameRuntime.PROJECT_ANYWHERE -> EntryStatus.UNSUPPORTED
        }
    }

    fun peanuts(entry: LaunchEntry): PeanutsGame? = discovery?.peanuts?.games?.firstOrNull { it.entry.id == entry.id }

    fun installation(game: Game): InstallStatus = when {
        game.entries.any { !it.runtime.usesDroidDeck && status(it) in setOf(EntryStatus.READY, EntryStatus.NEEDS_SETUP) } -> InstallStatus.INSTALLED
        game.entries.any { it.runtime.usesDroidDeck } -> InstallStatus.UNKNOWN
        else -> InstallStatus.MISSING
    }

    fun playable(game: Game) = game.entries.filter { status(it) == EntryStatus.READY }

    fun default(game: Game): LaunchEntry? {
        if (game.platform != GamePlatform.SWITCH) return game.defaultEntry { status(it) == EntryStatus.READY }
        return switchEntry(playable(game), game.defaultEntryId, switchPreference)
    }

    fun clearDefault(game: Game) = save(game.copy(defaultEntryId = null))

    fun chooseDefault(game: Game, entry: LaunchEntry) = save(game.copy(defaultEntryId = entry.id))

    fun edit(game: Game?, platform: GamePlatform, originalId: String, title: String, description: String): String? {
        val platformId = GameCore.platformId(platform, originalId)
        if (title.isBlank() || (originalId.isNotBlank() && platformId == null)) return null
        val state = game ?: Game(UUID.randomUUID().toString(), platform, platformId, title)
        val edited = state.copy(platform = platform, platformId = platformId, title = title.trim(), description = description.trim())
        val sameVersion = edited.identity?.let { identity -> games.firstOrNull { it.id != edited.id && it.identity == identity } }
        if (sameVersion == null) return edited.id.takeIf { save(edited) }
        val merged = GameCore.merge(sameVersion, edited).copy(title = edited.title, description = edited.description.ifBlank { sameVersion.description })
        return merged.id.takeIf { GameStore.update(activity, listOf(merged), setOf(edited.id)) }
    }

    fun bind(game: Game?, entry: LaunchEntry, classifySwitch: Boolean = false): String? {
        val owner = games.firstOrNull { candidate -> candidate.entries.any { it.id == entry.id } }
        val destination = game ?: owner ?: app(entry)?.game() ?: return null
        val classified = if (classifySwitch && destination.platform != GamePlatform.SWITCH) {
            destination.copy(platform = GamePlatform.SWITCH, platformId = null)
        } else destination
        val added = classified.copy(entries = classified.entries.filterNot { it.id == entry.id } + entry)
        if (owner == null || owner.id == added.id) return added.id.takeIf { save(added) }
        val updated = owner.without(entry)
        val moved = if (updated.entries.isEmpty()) GameCore.merge(added, updated) else added
        val records = if (updated.entries.isEmpty()) listOf(moved) else listOf(moved, updated)
        return moved.id.takeIf { GameStore.update(activity, records, if (records.size == 1) setOf(owner.id) else emptySet()) }
    }

    fun unbind(game: Game, entry: LaunchEntry) = save(game.without(entry))

    fun remove(game: Game) = GameStore.update(activity, emptyList(), setOf(game.id))

    fun save(game: Game): Boolean = GameStore.update(activity, listOf(game)).also { if (!it) message = R.string.horizon_game_store_error }

    fun launch(game: Game, entry: LaunchEntry, launchPc: (Library.SteamGame) -> Unit) {
        clearMessage()
        if (status(entry) != EntryStatus.READY) {
            message = R.string.horizon_game_launch_failed
            return
        }
        try {
            when (entry.runtime) {
                GameRuntime.PEANUTS_NATIVE -> {
                    val target = peanuts(entry) ?: throw ActivityNotFoundException()
                    activity.contentResolver.openFileDescriptor(target.uri, "r")?.close()
                        ?: throw java.io.FileNotFoundException(target.uri.toString())
                    activity.startActivity(target.intent())
                    if (target.frontend) handoff = Handoff(game.id)
                }
                GameRuntime.ANDROID_NATIVE, GameRuntime.NX2ARM_ANDROID -> {
                    HomeApp.launch(activity, requireNotNull(app(entry)).app)
                    handoff = Handoff(game.id)
                }
                GameRuntime.DROIDDECK, GameRuntime.NX2ARM_LINUX -> {
                    val deck = DroidDeckHost.find(activity)?.takeIf { it.direct } ?: throw ActivityNotFoundException()
                    activity.startActivity(deck.gameIntent(entry.target))
                    handoff = Handoff(game.id)
                }
                GameRuntime.EMBEDDED_SWITCH -> {
                    if (embeddedGameId != null) return
                    val port = discovery?.ports?.firstOrNull { it.entry.id == entry.id } ?: throw ActivityNotFoundException()
                    if (GameStore.readable && GameStore.records.none { it.id == game.id }) save(game)
                    embeddedPlayer.launch(EmbeddedSwitchPorts.play(activity, port))
                    embeddedGameId = game.id
                }
                GameRuntime.EMBEDDED_PC -> pcGames[entry.target]?.let(launchPc)
                GameRuntime.HNR -> {
                    if (embeddedGameId != null) return
                    embeddedPlayer.launch(HnrRuntime.intent(activity, game.title, entry))
                    embeddedGameId = game.id
                    hnrStarted = SystemClock.elapsedRealtime()
                }
                GameRuntime.PROJECT_ANYWHERE -> error("Unavailable runtime dispatched")
            }
        } catch (e: java.io.IOException) {
            message = R.string.horizon_peanuts_file_missing
            refreshSources()
        } catch (e: ActivityNotFoundException) {
            launchFailed(e)
            refreshSources()
        } catch (e: SecurityException) {
            launchFailed(e)
            refreshSources()
        } catch (e: IllegalStateException) {
            launchFailed(e)
        } catch (e: IllegalArgumentException) {
            launchFailed(e)
        }
    }

    private fun launchFailed(error: RuntimeException) {
        Log.w("HorizonLibrary", "Game launch failed", error)
        message = R.string.horizon_game_launch_failed
        embeddedGameId = null
    }

    fun openDroidDeck() {
        try {
            val deck = DroidDeckHost.find(activity) ?: throw ActivityNotFoundException()
            activity.startActivity(deck.launcherIntent())
        } catch (e: ActivityNotFoundException) {
            launchFailed(e)
        } catch (e: SecurityException) {
            launchFailed(e)
        }
    }

    fun pcDispatched(target: String) {
        games.firstOrNull { game -> game.entries.any { it.runtime == GameRuntime.EMBEDDED_PC && it.target == target } }
            ?.let { handoff = Handoff(it.id) }
    }

    fun restoreEmbedded(state: Bundle?) {
        embeddedGameId = state?.getString("horizon.embeddedGame")
        hnrStarted = state?.getLong("horizon.hnrStarted") ?: 0L
    }

    fun saveEmbedded(outState: Bundle) {
        outState.putString("horizon.embeddedGame", embeddedGameId)
        outState.putLong("horizon.hnrStarted", hnrStarted)
    }

    fun pause() {
        val pending = handoff ?: return
        if (pending.started > 0 || SystemClock.elapsedRealtime() - pending.dispatched > 5_000) return
        pending.started = SystemClock.elapsedRealtime()
        games.firstOrNull { it.id == pending.gameId }?.let { save(it.copy(lastPlayed = System.currentTimeMillis())) }
    }

    fun resume() {
        val pending = handoff ?: return
        handoff = null
        if (pending.started <= 0) return
        val elapsed = SystemClock.elapsedRealtime() - pending.started
        games.firstOrNull { it.id == pending.gameId }?.let { save(it.copy(playedMillis = it.playedMillis + elapsed)) }
    }

    private class Handoff(val gameId: String, val dispatched: Long = SystemClock.elapsedRealtime(), var started: Long = 0)
}
