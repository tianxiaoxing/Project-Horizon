package org.projecthorizon.sx

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SxSaveStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val title = "010051F0207B2000"
    private val root get() = temp.root.canonicalFile
    private val live get() = File(root, "save/$title")
    private val device get() = File(root, "save/${title}_device")
    private val store get() = SxSaveStore(root, title)

    private fun put(dir: File, name: String, value: String) {
        dir.mkdirs()
        File(dir, name).writeText(value)
    }

    @Test fun restoresBothSaveTreesAndKeepsTheOverwrittenVersion() {
        put(live, "slot", "older-user")
        put(device, "slot", "older-device")
        val backup = store.backup()!!
        put(live, "slot", "recent-user")
        put(device, "slot", "recent-device")
        put(live, "new", "recent-only")

        store.restore(backup.name)

        assertEquals("older-user", File(live, "slot").readText())
        assertEquals("older-device", File(device, "slot").readText())
        assertFalse(File(live, "new").exists())
        val undo = store.snapshots().single { it.name != backup.name }
        store.restore(undo.name)
        assertEquals("recent-only", File(live, "new").readText())
        assertEquals("recent-device", File(device, "slot").readText())
    }

    @Test fun refusesArchiveOutsideExpectedSaveTree() {
        put(live, "slot", "current")
        val backup = store.backup()!!
        val archive = File(root, "save-backups/$title/${backup.name}")
        ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(ZipEntry("0000000000000000/slot"))
            it.write("other title".toByteArray())
            it.closeEntry()
        }
        assertTrue(runCatching { store.restore(backup.name) }.isFailure)
        assertEquals("current", File(live, "slot").readText())
        assertEquals(1, store.snapshots().size)
    }

    @Test fun saveRootMatchesTheNativeTitleSpelling() {
        val lowerCaseTitle = title.lowercase()
        val nativeSave = File(root, "save/$lowerCaseTitle")
        val lowerStore = SxSaveStore(root, lowerCaseTitle)
        put(nativeSave, "slot", "from-native")
        val saved = lowerStore.backup()!!
        put(nativeSave, "slot", "newer-native")
        lowerStore.restore(saved.name)
        assertEquals("from-native", File(nativeSave, "slot").readText())
        assertEquals(listOf(lowerCaseTitle), File(root, "save").list()?.toList())
    }

    @Test fun interruptedRestoreFinishesRollbackBeforeNextLaunch() {
        val journal = File(root, "save/.horizon-restore-$title").apply { mkdirs() }
        File(journal, "prepared").createNewFile()
        File(journal, "existed-0").createNewFile()
        File(journal, "existed-1").createNewFile()
        put(live, "slot", "partially-installed")
        put(File(journal, "old-0"), "slot", "current-user")
        put(File(journal, "old-1"), "slot", "current-device")
        put(File(journal, "new-1"), "slot", "uninstalled")

        store.recover()
        store.recover()

        assertEquals("current-user", File(live, "slot").readText())
        assertEquals("current-device", File(device, "slot").readText())
        assertFalse(journal.exists())
    }

    @Test fun nativeHostCheckUsesTheCurrentPageSize() {
        val elf = File(root, "libdmplay.so")
        val header = ByteBuffer.allocate(120).order(ByteOrder.LITTLE_ENDIAN)
        header.put(byteArrayOf(127, 69, 76, 70, 2, 1))
        header.putShort(16, 3)
        header.putShort(18, 183)
        header.putLong(32, 64)
        header.putShort(54, 56)
        header.putShort(56, 1)
        header.putInt(64, 1)
        header.putLong(112, 4096)
        elf.writeBytes(header.array())
        assertTrue(SxHostElf.matchesDevice(elf, 4096))
        assertFalse(SxHostElf.matchesDevice(elf, 16384))
        header.putLong(112, 16384)
        elf.writeBytes(header.array())
        assertTrue(SxHostElf.matchesDevice(elf, 16384))
    }
}
