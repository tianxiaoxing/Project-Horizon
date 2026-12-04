package org.projecthorizon.sx

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SxProfileSlotsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun importingAndRestoringSwitchesOnlyProfiles() {
        val home = temp.newFolder("nx2a")
        val current = File(home, "profiles").apply { mkdir() }
        val tools = File(home, "toolchains").apply { mkdir() }
        File(current, "manifest.json").writeText("old")
        File(tools, "keep").writeText("unchanged")
        val staged = temp.newFolder("staged")
        File(staged, "manifest.json").writeText("new")
        val slots = SxProfileSlots(home)

        slots.install(staged)
        assertEquals("new", File(current, "manifest.json").readText())
        slots.restore()
        assertEquals("old", File(current, "manifest.json").readText())
        slots.restore()
        assertEquals("new", File(current, "manifest.json").readText())
        assertEquals("unchanged", File(tools, "keep").readText())
    }

    @Test fun aStoppedSwitchRecoversTheOnlyActiveCopyWithoutDroppingThePreviousOne() {
        val home = temp.newFolder("nx2a")
        val switching = File(home, ".profiles-switching").apply { mkdir() }
        File(switching, "manifest.json").writeText("current before interruption")
        val previous = File(home, "profiles-previous").apply { mkdir() }
        File(previous, "manifest.json").writeText("older")

        SxProfileSlots(home).recover()

        assertFalse(switching.exists())
        assertEquals("current before interruption", File(home, "profiles/manifest.json").readText())
        assertEquals("older", File(previous, "manifest.json").readText())
    }

    @Test fun aFirstImportCanReturnToNoImportedProfiles() {
        val home = temp.newFolder("nx2a")
        val staged = temp.newFolder("staged")
        File(staged, "manifest.json").writeText("first")
        val slots = SxProfileSlots(home)

        slots.install(staged)
        slots.restore()

        assertTrue(File(home, "profiles").isDirectory)
        assertFalse(File(home, "profiles/manifest.json").exists())
    }
}
