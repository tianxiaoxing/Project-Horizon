package org.projecthorizon.sx

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract as Docs
import com.nx.android.domain.PortablePack
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.projecthorizon.library.PresentationCorrection
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.projecthorizon.library.GameStore
import org.projecthorizon.library.HnrRuntime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SxArchiveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val id = "0100000000000001"

    private fun backup(out: File, embedded: Boolean = false): String {
        val job = tmp.newFolder()
        val pack = File(job, "ports/$id-data").apply { mkdirs() }
        val rom = File(if (embedded) pack else job, if (embedded) "RomFS" else "work/game/RomFS").apply { mkdirs() }
        File(rom, "资源").mkdir()
        File(rom, "资源/text.bin").writeText("sample".repeat(100000))
        File(pack, "aoc/1").mkdirs()
        File(pack, "aoc/1/dlc.bin").writeText("fixture DLC")
        File(pack, "saves").mkdir()
        File(pack, "saves/test").writeText("must not appear")
        File(job, "input").mkdir()
        File(job, "input/local.keys").writeText("must not appear")
        File(pack, "env.txt").writeText("DM_ROMFS=$rom\nDM_AOC=/data/old/pack/aoc\nDM_OPTION=1\n")
        val profile = "ab".repeat(32)
        val runtime = File(job, "runtimes/$id").apply { mkdirs() }
        val at = if (embedded) "" else rom.absolutePath
        File(pack, "nx2a-data.json").writeText(JSONObject().put("title_id", id).put("profile_h", profile)
            .put("romfs_at", at).put("name", "Example").put("built_from", JSONObject()
                .put("kind", "config").put("folder", "edge")).toString())
        File(runtime, "build.json").writeText(JSONObject().put("profile_h", profile).put("romfs", at).toString())
        val host = File(runtime, "libdmhost.so")
        val elf = ByteBuffer.allocate(120).order(ByteOrder.LITTLE_ENDIAN)
        elf.put(byteArrayOf(127, 69, 76, 70, 2, 1)).putShort(16, 3).putShort(18, 183)
            .putLong(32, 64).putShort(54, 56).putShort(56, 1).putInt(64, 1).putLong(112, 16384)
        host.writeBytes(elf.array())
        val original = requireNotNull(SxLibrary.resultPack(job, pack.path))
        val hash = SxArchive().write(original, host, out.outputStream())
        assertEquals(hash, SxArchive().fingerprint(out.inputStream()))
        assertTrue(job.deleteRecursively())
        return hash
    }

    @Test fun portableGameRewritesPathsKeepsOnlyRuntimeFilesAndSupportsOldLayout() {
        for (embedded in listOf(false, true)) {
            val file = tmp.newFile()
            val hash = backup(file, embedded)
            assertFalse(file.readText(Charsets.ISO_8859_1).contains("must not appear"))
            val job = tmp.newFolder()
            val (port, actual) = SxArchive().read(file.inputStream(), job) {
                SxTransfer.trusted(it, false, hash.take(32))
            }
            assertEquals(hash, actual)
            assertTrue(port.edge && port.runnable && PortablePack.validate(port.pack).ok)
            assertEquals(600000L, File(port.pack, "RomFS/资源/text.bin").length())
            assertEquals("DM_AOC=" + port.pack.absolutePath + "/aoc\nDM_OPTION=1\n", File(port.pack, "env.txt").readText())
            assertTrue(SxHostElf.matchesDevice(File(job, "runtimes/$id/libdmhost.so"), 16384))
            assertFalse(File(job, "completed").exists())
        }
    }

    @Test fun modifiedTruncatedUntrustedAndTraversalInputsCannotBePublished() {
        val file = tmp.newFile()
        val hash = backup(file)
        assertFalse(SxTransfer.trusted(hash, false, ""))
        assertFalse(SxTransfer.trusted(hash, true, "abc"))
        val bytes = file.readBytes()
        bytes[4096] = (bytes[4096].toInt() xor 1).toByte()
        val invalid = ByteArrayOutputStream()
        DataOutputStream(invalid).use { it.writeUTF("Horizon/nx2Arm/1"); it.writeUTF(id); it.writeUTF("pack/../../escape") }
        for (input in listOf(bytes, bytes.copyOf(128), invalid.toByteArray())) {
            val job = tmp.newFolder()
            assertThrows(Exception::class.java) { SxArchive().read(input.inputStream(), job) { it == hash } }
            assertFalse(File(job, "completed").exists())
        }
        assertFalse(SxArchive.valid("pack/../../escape"))
        assertFalse(SxArchive.valid("runtime/fake.so"))
        assertFalse(SxArchive.valid("pack/saves/data"))
        assertFalse(SxArchive.valid("pack/local.keys"))
    }

    @Test fun restoreThroughDocumentProviderRegistersOnceAndRollsBackInterruptedImports() {
        org.robolectric.shadows.ShadowOs.setSysconfValue(android.system.OsConstants._SC_PAGESIZE, 16384L)
        val context = RuntimeEnvironment.getApplication()
        val file = tmp.newFile()
        val hash = backup(file)
        val uri = Uri.parse("content://horizon.fixture/document/test")
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun openFile(uri: Uri, mode: String) = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            override fun getType(uri: Uri) = "application/octet-stream"
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        }
        provider.attachInfo(context, ProviderInfo().apply { authority = "horizon.fixture" })
        ShadowContentResolver.registerProviderInternal("horizon.fixture", provider)
        var cancel = true
        val transfer = SxTransfer(context, { cancel }) {}
        assertThrows(IllegalStateException::class.java) { transfer.restore(uri, hash.take(32)) }
        cancel = false
        assertTrue(assertThrows(IllegalStateException::class.java) { transfer.restore(uri, "") }
            .message!!.contains("没有此文件"))
        assertTrue(File(SxGuest.scope(context), "jobs").listFiles()!!.isEmpty())
        val formatted = hash.take(32).uppercase().chunked(8).joinToString("- \n\u200b")
        assertTrue(transfer.restore(uri, formatted).contains("已恢复"))
        assertTrue(transfer.restore(uri, "").contains("已有"))
        val port = SxLibrary.packs(context).single()
        assertNotNull(SxLibrary.host(context, port))
        assertEquals(1, File(SxGuest.scope(context), "jobs").listFiles()!!.size)
        val save = File(port.pack, "saves/user").apply { parentFile!!.mkdirs(); writeText("keep") }
        val bad = (if (hash.startsWith("a")) "b" else "a") + hash.substring(1, 32)
        assertThrows(IllegalStateException::class.java) { transfer.restore(uri, bad, copyIfPresent = true) }
        assertThrows(IllegalArgumentException::class.java) { transfer.restore(uri, formatted + "z", copyIfPresent = true) }
        assertEquals(1, SxLibrary.packs(context).size)
        assertTrue(transfer.restore(uri, formatted, copyIfPresent = true).contains("已恢复独立副本"))
        val copy = SxLibrary.packs(context).single { it.pack != port.pack }
        assertNotNull(SxLibrary.host(context, copy))
        assertTrue(SxTransfer.restored(context, copy))
        assertEquals("keep", save.readText())
        assertFalse(File(copy.pack, "saves/user").exists())
        assertEquals(2, File(SxGuest.scope(context), "jobs").listFiles()!!.size)
    }

    @Test fun recoveryCodeRemovesFormattingWithoutTruncatingOrIgnoringBadCharacters() {
        val key = "0123456789abcdef".repeat(2)
        assertEquals(key, SxTransfer.normalizeCode("\uFEFF０１２３４５６７-８９ＡＢＣＤＥＦ\n" + key.takeLast(16)))
        assertTrue(SxTransfer.validCode(key))
        assertTrue(SxTransfer.validCode(""))
        assertFalse(SxTransfer.validCode(SxTransfer.normalizeCode(key + "a")))
        assertFalse(SxTransfer.validCode(SxTransfer.normalizeCode("Ｏ" + key.drop(1))))
        assertFalse(SxTransfer.validCode(key.dropLast(1)))
    }

    @Test fun fixedFolderExportAndDeletionOnlyAfterRecheckingBothDocumentsAndHnr() {
        org.robolectric.shadows.ShadowOs.setSysconfValue(android.system.OsConstants._SC_PAGESIZE, 16384L)
        val app = RuntimeEnvironment.getApplication()
        val authority = "com.android.externalstorage.documents"
        val root = Docs.buildTreeDocumentUri(authority, "primary:Horizon")
        val original = Docs.buildDocumentUri(authority, "primary:example.xci")
        val initial = Docs.buildDocumentUri(authority, "primary:initial.hznx")
        val output = Docs.buildDocumentUriUsingTree(root, "primary:Horizon/out.hznx")
        val fixture = tmp.newFile()
        val hash = backup(fixture)
        val xci = tmp.newFile().apply { writeText("dummy source document") }
        val saved = tmp.newFile()
        val deleteCalls = mutableListOf<Uri>()
        val info = ProviderInfo().apply {
            this.authority = authority
            packageName = app.packageName
            name = "Fixture"
        }
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun call(method: String, arg: String?, extras: Bundle?): Bundle = when (method) {
                "android:createDocument" -> Bundle().apply { putParcelable("uri", output) }
                "android:deleteDocument" -> Bundle().also { deleteCalls.add(extras!!.getParcelable<Uri>("uri")!!) }
                else -> error(method)
            }
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                val file = when (uri) { original -> xci; initial -> fixture; output -> saved; else -> error("Unexpected URI") }
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
            }
            override fun getType(uri: Uri) = "application/octet-stream"
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
                MatrixCursor(projection!!).apply {
                    addRow(projection.map { if (it == Docs.Document.COLUMN_FLAGS) Docs.Document.FLAG_SUPPORTS_DELETE
                        else if (uri == original) "example.xci" else "out.hznx" })
                }
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("Unexpected delete")
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        }
        provider.attachInfo(app, info)
        ShadowContentResolver.registerProviderInternal(authority, provider)
        org.robolectric.Shadows.shadowOf(app.packageManager).addResolveInfoForIntent(
            android.content.Intent(Docs.PROVIDER_INTERFACE), android.content.pm.ResolveInfo().apply { providerInfo = info })
        val transfer = SxTransfer(app, { false }) {}
        transfer.restore(initial, hash.take(32))
        val port = SxLibrary.packs(app).single()
        val sourceHash = SxArchive().fingerprint(xci.inputStream())
        File(port.pack.parentFile!!.parentFile, "xci.json").writeText(JSONObject().put("uri", original.toString())
            .put("name", "example.xci").put("hash", sourceHash).toString())
        SxTransfer.select(app, root)
        assertEquals(root, SxTransfer.directory(app))
        val receipt = transfer.export(port)
        assertEquals(original, receipt.source?.uri)
        assertEquals(receipt.code, SxTransfer.latest(app, port)?.code)
        assertEquals(receipt.hash, SxArchive().fingerprint(saved.inputStream()))
        val stages = mutableListOf<String>()
        val restore = SxTransfer(app, { false }) { stages.add(it) }
        assertTrue(restore.restore(output, receipt.code).contains("独立副本"))
        assertTrue(stages.any { it.contains("正在核对已有游戏") })
        assertFalse(stages.any { it.contains("正在恢复") })
        assertEquals(1, SxLibrary.packs(app).size)
        SxTransfer.select(app, root, true)
        assertTrue(restore.restore(output, receipt.code, copyIfPresent = true, toDirectory = false).contains("已恢复"))
        assertTrue(SxTransfer.direct(app))
        assertEquals(2, SxLibrary.packs(app).size)
        SxTransfer.select(app, root)
        val copy = saved.readBytes()
        saved.appendText("tampered")
        assertThrows(IllegalStateException::class.java) { transfer.deleteOriginal(receipt) }
        saved.writeBytes(copy)
        xci.appendText("changed")
        assertThrows(IllegalStateException::class.java) { transfer.deleteOriginal(receipt) }
        xci.writeText("dummy source document")
        val game = HnrRuntime.game(original, "example.xci")
        GameStore.update(app, listOf(game))
        assertThrows(IllegalStateException::class.java) { transfer.deleteOriginal(receipt) }
        assertTrue(deleteCalls.isEmpty())
        GameStore.update(app, emptyList(), setOf(game.id))
        transfer.deleteOriginal(receipt)
        assertEquals(listOf(original), deleteCalls)
        SxTransfer.select(app, null)
        assertNull(SxTransfer.directory(app))
    }

    @org.robolectric.annotation.Implements(android.os.Environment::class)
    class Storage : org.robolectric.shadows.ShadowEnvironment() {
        companion object {
            @JvmStatic @org.robolectric.annotation.Implementation
            fun isExternalStorageManager() = true
        }
    }

    @Config(shadows = [Storage::class])
    @Test fun migrateThenReattachUsesOneExternalCopyWithPrivateHostAndStableCard() {
        org.robolectric.shadows.ShadowOs.setSysconfValue(android.system.OsConstants._SC_PAGESIZE, 16384L)
        val app = RuntimeEnvironment.getApplication()
        val storage = tmp.newFolder().canonicalFile
        org.robolectric.shadows.ShadowEnvironment.setExternalStorageDirectory(storage.toPath())
        val root = File(storage, "Games").apply { mkdir() }
        val authority = "com.android.externalstorage.documents"
        val tree = Docs.buildTreeDocumentUri(authority, "primary:Games")
        val original = tmp.newFile()
        val hash = backup(original)
        val jobs = File(SxGuest.scope(app), "jobs").apply { mkdir() }
        val job = File(jobs, java.util.UUID.randomUUID().toString()).apply { mkdir() }
        val (before, _) = SxArchive().read(original.inputStream(), job) { it == hash }
        File(job, "completed").writeText(before.pack.path)
        val work = File(job, "work/stage/RomFS")
        work.parentFile!!.mkdirs()
        assertTrue(File(before.pack, "RomFS").renameTo(work))
        val marker = File(job, "runtimes/$id/build.json")
        marker.writeText(JSONObject(marker.readText()).put("romfs", work.path).toString())
        File(before.pack, "env.txt").appendText("DM_ROMFS=" + work.path + "\nDM_AOC_DIR=/old/aoc\n")
        val pack = SxLibrary.packs(app).single()
        val host = requireNotNull(SxLibrary.host(app, pack))
        SxTransfer.select(app, tree, true)
        val cancelled = SxTransfer(app, { true }) {}
        assertThrows(IllegalStateException::class.java) { cancelled.move(pack) }
        assertTrue(work.exists())
        assertTrue(root.listFiles()!!.isEmpty())
        val transfer = SxTransfer(app, { false }) {}
        val receipt = transfer.move(pack)
        val linked = SxLibrary.packs(app).single()
        assertEquals(pack.pack, linked.pack)
        assertEquals(host, SxLibrary.host(app, linked))
        val folder = requireNotNull(SxDirect.folder(linked))
        assertEquals(receipt.code, SxTransfer.directReceipt(linked)?.code)
        assertTrue(transfer.restore(Docs.buildDocumentUri(authority, "primary:" +
            File(folder, SxDirect.INDEX).relativeTo(storage).invariantSeparatorsPath), "", true,
            copyIfPresent = true).contains("已接入"))
        assertEquals(1, jobs.listFiles()!!.size)
        assertEquals(root, folder.parentFile)
        assertFalse(work.exists())
        assertFalse(File(linked.pack, "RomFS").exists())
        assertFalse(File(linked.pack, "aoc").exists())
        val payload = File(folder, "RomFS/资源/text.bin")
        assertEquals(600000, payload.length())
        assertEquals("fixture DLC", File(folder, "aoc/1/dlc.bin").readText())
        val index = File(folder, SxDirect.INDEX)
        assertTrue(index.length() < 4096)
        val env = File(linked.pack, "env.txt").readLines()
        assertEquals(listOf("DM_ROMFS=" + File(folder, "RomFS").path), env.filter { it.startsWith("DM_ROMFS=") })
        assertTrue(env.contains("DM_AOC_DIR=" + File(folder, "aoc").path))
        assertTrue(env.contains("DM_OPTION=1"))
        val archived = tmp.newFile()
        val rehash = SxArchive().write(linked, host, archived.outputStream())
        val (privateCopy, _) = SxArchive().read(archived.inputStream(), tmp.newFolder()) { it == rehash }
        assertEquals("fixture DLC", File(privateCopy.pack, "aoc/1/dlc.bin").readText())
        val renamed = File(root, "offline")
        assertTrue(folder.renameTo(renamed))
        assertNull(SxLibrary.host(app, linked))
        assertTrue(renamed.renameTo(folder))
        assertTrue(job.deleteRecursively())
        app.getSharedPreferences("horizon.nx.backups", 0).edit().clear().commit()
        val uri = Docs.buildDocumentUri(authority, "primary:" + index.relativeTo(storage).invariantSeparatorsPath)
        assertThrows(IllegalStateException::class.java) { transfer.restore(uri, "", true) }
        RandomAccessFile(payload, "rw").use { it.writeByte(0) }
        assertThrows(IllegalStateException::class.java) { transfer.restore(uri, receipt.code, true) }
        assertTrue(jobs.listFiles()!!.isEmpty())
        assertTrue(index.isFile)
        payload.writeText("sample".repeat(100000))
        assertTrue(transfer.restore(uri, receipt.code, true).contains("从固定目录运行"))
        val restored = SxLibrary.packs(app).single()
        assertEquals(folder, SxDirect.folder(restored))
        assertFalse(File(restored.pack, "RomFS").exists())
        val restoredHost = requireNotNull(SxLibrary.host(app, restored))
        // Windows refuses to unlink a read-only file in a writable directory. Android permits it.
        if (File.separatorChar == '\\') assertTrue(restoredHost.setWritable(true))
        File(folder, ".nomedia").writeText(folder.path)
        SxRemoval.remove(app, restored, true, true, true) {}
        assertFalse(folder.exists())
    }

    @Test fun keepUserFilesWhenCleaningMediaMarker() {
        val dir = tmp.newFolder().canonicalFile
        val marker = File(dir, ".nomedia").apply { writeText("custom") }
        SxRemoval.finishFolder(dir)
        assertEquals("custom", marker.readText())
        val extra = File(dir, "notes.txt").apply { writeText("keep") }
        marker.writeText(dir.path)
        SxRemoval.finishFolder(dir)
        assertEquals("keep", extra.readText())
        assertTrue(marker.exists())
    }

    @Config(shadows = [Storage::class])
    @Test fun compactUsesVerifiedIndexForLaunchAndExportAndOnlyDeletesListedFiles() {
        org.robolectric.shadows.ShadowOs.setSysconfValue(android.system.OsConstants._SC_PAGESIZE, 16384L)
        val app = RuntimeEnvironment.getApplication()
        val storage = tmp.newFolder().canonicalFile
        org.robolectric.shadows.ShadowEnvironment.setExternalStorageDirectory(storage.toPath())
        val root = File(storage, "Games").apply { mkdir() }
        SxTransfer.select(app, Docs.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Games"), true)
        val source = tmp.newFile()
        val hash = backup(source)
        val jobs = File(SxGuest.scope(app), "jobs").apply { mkdir() }
        val job = File(jobs, java.util.UUID.randomUUID().toString()).apply { mkdir() }
        val (before, _) = SxArchive().read(source.inputStream(), job) { it == hash }
        File(job, "completed").writeText(before.pack.path)
        val data = ByteArray(513123) { it.toByte() }
        val shaders = File(before.pack, "shaders.dmsv").apply { writeBytes(data) }
        val mod = File(before.pack, "mods/main.patched.bin").apply { parentFile!!.mkdir(); writeBytes(data) }
        repeat(100) { File(before.pack, "RomFS/small-$it").writeText("test-$it") }
        val transfer = SxTransfer(app, { false }) {}
        transfer.move(before)
        val linked = SxLibrary.packs(app).single()
        val folder = requireNotNull(SxDirect.folder(linked))
        assertEquals(root, folder.parentFile)
        assertFalse(shaders.exists())
        assertFalse(mod.exists())
        SxCompact.prepare(linked)
        assertArrayEquals(data, shaders.readBytes())
        assertArrayEquals(data, mod.readBytes())
        val out = tmp.newFile()
        val export = SxArchive().write(linked, SxLibrary.host(app, linked)!!, out.outputStream())
        val (imported, _) = SxArchive().read(out.inputStream(), tmp.newFolder()) { it == export }
        assertArrayEquals(data, File(imported.pack, "shaders.dmsv").readBytes())
        assertEquals("test-99", File(imported.pack, "RomFS/small-99").readText())
        mod.writeText("local edit")
        assertEquals(data.size.toLong(), SxCompact.trim(linked))
        assertEquals("local edit", mod.readText())
        val index = File(folder, SxDirect.INDEX)
        val good = index.readBytes()
        val offset = JSONObject(File(job, "compact.json").readText()).getJSONObject("shaders.dmsv").getLong("at")
        RandomAccessFile(index, "rw").use { it.seek(offset); it.write(19) }
        assertThrows(IllegalStateException::class.java) { SxCompact.prepare(linked) }
        assertFalse(shaders.exists())
        assertThrows(IllegalStateException::class.java) { SxRemoval.remove(app, linked, true, true, true) {} }
        assertTrue(File(folder, "RomFS/small-77").exists())
        assertTrue(job.isDirectory)
        index.writeBytes(good)
        val extra = File(folder, "RomFS/keep-me.txt").apply { writeText("unrelated") }
        SxRemoval.remove(app, linked, true, true, true) {}
        assertEquals("unrelated", extra.readText())
        assertFalse(index.exists())
        assertFalse(job.exists())
        assertFalse(File(folder, "RomFS/small-77").exists())
        assertTrue(source.isFile)
    }

    @Test fun deletionProtectsSharedSaveAndRestoresOnlyTheRequestedSettings() {
        val app = RuntimeEnvironment.getApplication()
        val scope = SxGuest.scope(app)
        val source = tmp.newFile()
        val hash = backup(source)
        val jobs = File(scope, "jobs").apply { mkdir() }
        fun install(): com.nx.android.domain.Ported {
            val job = File(jobs, java.util.UUID.randomUUID().toString()).apply { mkdir() }
            val (port, _) = SxArchive().read(source.inputStream(), job) { it == hash }
            SxRemoval.applySettings(scope, port)
            File(job, "completed").writeText(port.pack.path)
            return port
        }
        val a = install()
        val b = install()
        val save = File(scope, "save/$id/data").apply { parentFile!!.mkdirs(); writeText("live") }
        val device = File(scope, "save/" + id + "_device/slot").apply { parentFile!!.mkdirs(); writeText("device") }
        val history = File(scope, "save-backups/$id/old.zip").apply { parentFile!!.mkdirs(); writeText("backup") }
        File(a.pack, "settings.txt").writeText("layout=left")
        SxDirect.atomicText(File(a.pack, SxPresentation.FILE), PresentationCorrection.MIRROR_Y.name)
        assertEquals(PresentationCorrection.NORMAL, SxPresentation.readCorrection(File(b.pack, SxPresentation.FILE)))
        SxRemoval.remove(app, a, false, true, false) {}
        assertEquals("live", save.readText())
        assertTrue(b.pack.exists())
        val c = install()
        assertEquals("layout=left", File(c.pack, "settings.txt").readText())
        assertEquals(PresentationCorrection.MIRROR_Y, SxPresentation.readCorrection(File(c.pack, SxPresentation.FILE)))
        SxRemoval.remove(app, b, true, false, false) {}
        SxRemoval.remove(app, c, true, false, false) {}
        assertEquals("live", save.readText())
        val d = install()
        assertFalse(File(d.pack, "settings.txt").exists())
        assertEquals(PresentationCorrection.NORMAL, SxPresentation.readCorrection(File(d.pack, SxPresentation.FILE)))
        SxRemoval.remove(app, d, false, false, false) {}
        assertFalse(save.exists())
        assertFalse(device.exists())
        assertEquals("backup", history.readText())
        assertTrue(source.exists())
    }

    @Test fun singleFileBackupCanStreamDataToFixedFolderWithoutStagingItInside() {
        val initial = tmp.newFile()
        val hash = backup(initial)
        val dir = tmp.newFolder().canonicalFile
        val job = tmp.newFolder()
        val (port, _) = SxArchive().read(initial.inputStream(), job, dir) { it == hash }
        val host = File(job, "runtimes/$id/libdmhost.so")
        val index = File(dir, SxDirect.INDEX)
        val linkedHash = SxArchive().write(port, host, index.outputStream(), dir)
        val (verified, _) = SxArchive().read(index.inputStream(), tmp.newFolder(), dir, true) { it == linkedHash }
        assertEquals(File(dir, "RomFS").path, verified.romfsAt)
        assertEquals(600000, File(dir, "RomFS/资源/text.bin").length())
        assertTrue(File(dir, "aoc/1/dlc.bin").isFile)
        assertFalse(File(port.pack, "RomFS").exists())
        assertFalse(File(port.pack, "aoc").exists())
        assertThrows(IllegalArgumentException::class.java) {
            SxDirect.local(Docs.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Games/../Documents"), true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SxDirect.local(Docs.buildTreeDocumentUri("cloud.fixture", "primary:Games"), true)
        }
    }
}
