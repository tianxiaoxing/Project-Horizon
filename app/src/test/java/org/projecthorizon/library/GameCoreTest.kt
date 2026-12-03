package org.projecthorizon.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameCoreTest {
    private val titleId = "0100123456789ABC"
    private val apk = LaunchEntry(GameRuntime.NX2ARM_ANDROID, "net.example.one#0")
    private val embedded = LaunchEntry(GameRuntime.EMBEDDED_SWITCH, "/packs/one")
    private val linux = LaunchEntry(GameRuntime.NX2ARM_LINUX, "42")

    @Test fun samePlatformIdJoinsLaunchEntriesButKeepsPlatformVersionsSeparate() {
        val exported = GameCore.discovered(GamePlatform.SWITCH, titleId.lowercase(), "Sample", apk)
        val port = GameCore.discovered(GamePlatform.SWITCH, titleId, "Localized title", embedded)
        val other = GameCore.discovered(GamePlatform.SWITCH, null, "Sample", apk.copy(target = "net.example.two#0"))
        val pc = GameCore.discovered(GamePlatform.PC, titleId, "Sample", LaunchEntry(GameRuntime.DROIDDECK, "15"))

        val games = GameCore.reconcile(emptyList(), listOf(exported, port, other, pc))

        assertEquals(3, games.size)
        val switch = games.first { it.platform == GamePlatform.SWITCH && it.platformId == titleId }
        assertEquals(listOf(apk, embedded), switch.entries)
        assertNotEquals(switch.id, games.single { it.platform == GamePlatform.PC }.id)
    }

    @Test fun manualClassificationKeepsTheSameApkOutOfAndroidAfterRescan() {
        val undetected = GameCore.discovered(GamePlatform.ANDROID, null, "Sample", apk.copy(runtime = GameRuntime.ANDROID_NATIVE))
        val saved = undetected.copy(platform = GamePlatform.SWITCH, platformId = titleId, entries = listOf(apk, linux), defaultEntryId = linux.id)
        val port = GameCore.discovered(GamePlatform.SWITCH, titleId, "Another name", embedded)

        val game = GameCore.reconcile(listOf(saved), listOf(undetected, port)).single()

        assertEquals(GamePlatform.SWITCH, game.platform)
        assertEquals(listOf(apk, linux, embedded), game.entries)
        assertEquals(linux, game.defaultEntry { it != linux })
        assertEquals(apk, game.without(linux).defaultEntry { true })
        assertEquals(embedded, game.without(linux).defaultEntry { it == embedded })
    }

    @Test fun mergingPreservesMetadataAndExplicitDefaultOnly() {
        val installed = GameCore.discovered(GamePlatform.SWITCH, titleId, "Sample", apk).copy(favorite = true, lastPlayed = 900L, playedMillis = 700L)
        val withLinux = GameCore.discovered(GamePlatform.SWITCH, titleId, "Sample", linux).copy(playedMillis = 300L)
        val merged = GameCore.merge(withLinux, installed)

        assertNull(merged.defaultEntryId)
        assertEquals(1000L, merged.playedMillis)
        assertEquals(900L, merged.lastPlayed)
        assertTrue(merged.favorite == true)
        assertEquals(apk.id, GameCore.merge(withLinux, installed.copy(defaultEntryId = apk.id)).defaultEntryId)
    }

    @Test fun droidDeckAcceptsDocumentedIdsAndRejectsArbitraryIntents() {
        assertEquals("620", GameCore.droidDeckId(" steam://rungameid/00620 "))
        assertEquals("18446744073709551615", GameCore.droidDeckId("droiddeck://game/18446744073709551615"))
        assertNull(GameCore.droidDeckId("18446744073709551616"))
        assertNull(GameCore.droidDeckId("droiddeck://game/620?target=other"))
        assertNull(GameCore.droidDeckId("https://game/620"))
        assertNull(GameCore.droidDeckId("0"))
        assertNull(GameCore.platformId(GamePlatform.SWITCH, "unknown"))
    }
}
