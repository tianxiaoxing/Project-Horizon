package org.projecthorizon.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwitchRuntimeSelectionTest {
    private val title = "0100000000000010"
    private val peanuts = LaunchEntry(GameRuntime.PEANUTS_NATIVE, title)
    private val nx = LaunchEntry(GameRuntime.EMBEDDED_SWITCH, "/ports/example")

    @Test fun installedCombinationsAndExplicitDefault() {
        assertNull(switchEntry(emptyList(), nx.id, SwitchPreference.NX2ARM))
        assertEquals(peanuts, switchEntry(listOf(peanuts), nx.id, SwitchPreference.NX2ARM))
        assertEquals(nx, switchEntry(listOf(nx), peanuts.id, SwitchPreference.PEANUTS))
        val dual = listOf(nx, peanuts)
        assertEquals(peanuts, switchEntry(dual, peanuts.id, SwitchPreference.NX2ARM))
        assertEquals(nx, switchEntry(dual, null, SwitchPreference.NX2ARM))
        assertEquals(peanuts, switchEntry(dual, null, SwitchPreference.PEANUTS))
        assertNull(switchEntry(dual, null, SwitchPreference.ASK))
    }

    @Test fun officialMarkersMergeWithExistingSwitchGames() {
        val marker = PeanutsRuntime.markerTitleId("Peanuts Native dev.nxnative.android.peanuts\r\n$title\r\n")
        assertEquals(title, marker)
        assertNull(PeanutsRuntime.markerTitleId("Peanuts Native dev.nxnative.android\n$title\n"))
        assertNull(PeanutsRuntime.markerTitleId("Peanuts Native dev.nxnative.android.peanuts\n0123\n"))
        val before = GameCore.discovered(GamePlatform.SWITCH, title, "Sample", nx)
            .copy(favorite = true, defaultEntryId = nx.id, playedMillis = 123L)
        val imported = GameCore.discovered(GamePlatform.SWITCH, marker, "Sample", peanuts)
        val merged = GameCore.reconcile(listOf(before), listOf(imported)).single()
        assertEquals(listOf(nx, peanuts), merged.entries)
        assertEquals(before, merged.copy(entries = listOf(nx)))
    }
}
