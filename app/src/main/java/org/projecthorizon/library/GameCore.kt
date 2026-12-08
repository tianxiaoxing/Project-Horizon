package org.projecthorizon.library

import java.io.File
import java.util.Locale

internal enum class GamePlatform { SWITCH, ANDROID, PC, UNSPECIFIED }

internal enum class GameRuntime {
    ANDROID_NATIVE, NX2ARM_ANDROID, NX2ARM_LINUX, DROIDDECK, EMBEDDED_SWITCH, EMBEDDED_PC, HNR, PROJECT_ANYWHERE, PEANUTS_NATIVE;

    val usesNx2Arm get() = this == EMBEDDED_SWITCH || this == NX2ARM_ANDROID || this == NX2ARM_LINUX

    val isApk get() = this == ANDROID_NATIVE || this == NX2ARM_ANDROID
    val usesDroidDeck get() = this == DROIDDECK || this == NX2ARM_LINUX
}

internal data class LaunchEntry(val runtime: GameRuntime, val target: String) {
    val id: String get() = when {
        runtime.isApk -> "apk:$target"
        runtime.usesDroidDeck -> "droiddeck:$target"
        else -> "${runtime.name}:$target"
    }
}

internal data class Game(
    val id: String,
    val platform: GamePlatform,
    val platformId: String?,
    val title: String,
    val entries: List<LaunchEntry> = emptyList(),
    val defaultEntryId: String? = null,
    val cover: File? = null,
    val background: File? = null,
    val description: String = "",
    val favorite: Boolean? = null,
    val lastPlayed: Long = 0,
    val playedMillis: Long = 0,
) {
    val identity: Pair<GamePlatform, String>?
        get() = platformId?.let { platform to it }

    fun defaultEntry(ready: (LaunchEntry) -> Boolean): LaunchEntry? {
        entries.firstOrNull { it.id == defaultEntryId }?.let { return it }
        val ordered = entries.sortedBy { it.runtime.ordinal }
        return ordered.firstOrNull(ready) ?: ordered.firstOrNull()
    }

    fun without(entry: LaunchEntry) = copy(
        entries = entries.filterNot { it.id == entry.id },
        defaultEntryId = defaultEntryId.takeUnless { it == entry.id },
    )
}

internal object GameCore {
    private val switchTitleId = Regex("[0-9a-fA-F]{16}")
    private val deckTarget = Regex("(?:droiddeck://game/|steam://rungameid/)?([0-9]+)", RegexOption.IGNORE_CASE)

    fun platformId(platform: GamePlatform, value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }?.let {
        if (platform == GamePlatform.SWITCH) it.takeIf(switchTitleId::matches)?.uppercase(Locale.ROOT) else it
    }

    fun droidDeckId(value: String): String? = deckTarget.matchEntire(value.trim())?.groupValues?.get(1)
        ?.toULongOrNull()?.takeIf { it != 0uL }?.toString()

    fun discovered(
        platform: GamePlatform,
        platformId: String?,
        title: String,
        entry: LaunchEntry,
        cover: File? = null,
        background: File? = null,
        lastPlayed: Long = 0,
    ): Game {
        val id = platformId(platform, platformId)
        return Game(
            id = id?.let { "${platform.name}:$it" } ?: "entry:${entry.id}",
            platform = platform,
            platformId = id,
            title = title,
            entries = listOf(entry),
            cover = cover,
            background = background,
            lastPlayed = lastPlayed,
        )
    }

    fun reconcile(saved: List<Game>, discovered: List<Game>): List<Game> {
        val games = saved.associateByTo(linkedMapOf()) { it.id }
        val owners = saved.flatMap { game -> game.entries.map { it.id to game.id } }.toMap().toMutableMap()
        val identities = saved.mapNotNull { game -> game.identity?.let { it to game.id } }.toMap().toMutableMap()
        for (candidate in discovered) {
            val entry = candidate.entries.single()
            val owner = owners[entry.id] ?: candidate.identity?.let(identities::get)
            val existing = owner?.let(games::get)
            if (existing == null) {
                val next = if (candidate.id in games) candidate.copy(id = "source:${entry.id}") else candidate
                games[next.id] = next
                owners[entry.id] = next.id
                next.identity?.let { identities[it] = next.id }
            } else {
                games[existing.id] = existing.copy(
                    entries = (existing.entries + entry).distinctBy { it.id },
                    cover = existing.cover ?: candidate.cover,
                    background = existing.background ?: candidate.background,
                    lastPlayed = maxOf(existing.lastPlayed, candidate.lastPlayed),
                )
                owners[entry.id] = existing.id
            }
        }
        return games.values.toList()
    }

    fun merge(kept: Game, other: Game): Game = kept.copy(
        entries = (kept.entries + other.entries).distinctBy { it.id },
        defaultEntryId = kept.defaultEntryId ?: other.defaultEntryId,
        cover = kept.cover ?: other.cover,
        background = kept.background ?: other.background,
        description = kept.description.ifBlank { other.description },
        favorite = if (kept.favorite == true || other.favorite == true) true else kept.favorite ?: other.favorite,
        lastPlayed = maxOf(kept.lastPlayed, other.lastPlayed),
        playedMillis = kept.playedMillis + other.playedMillis,
    )
}
