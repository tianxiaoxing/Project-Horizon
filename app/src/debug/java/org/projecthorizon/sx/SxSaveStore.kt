package org.projecthorizon.sx

import com.nx.android.data.SaveBackup
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

internal const val SX_MAX_ARCHIVE = SaveBackup.MAX_UNPACKED + 64L * 1024 * 1024
private val sxSnapshotName = Regex("([0-9]{13})-[a-f0-9-]{36}\\.zip")
private val sxArchiveLock = Any()

internal fun sxSnapshotTime(name: String) =
    sxSnapshotName.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()

internal class SxSaveStore(scope: File, titleId: String) {
    data class Snapshot(val name: String, val time: Long, val bytes: Long)

    private val title = titleId.uppercase(Locale.ROOT).also { require(Regex("[0-9A-F]{16}").matches(it)) }
    private val live = SaveBackup.liveDir(scope, titleId)
    private val device = SaveBackup.deviceDir(scope, titleId)
    private val slots = listOf(live, device)
    private val journal = File(live.parentFile, ".horizon-restore-$titleId")
    private val history = File(File(scope, "save-backups"), title)

    fun snapshots(): List<Snapshot> {
        recover()
        directory(history, create = false)
        return history.listFiles().orEmpty().filter {
            sxSnapshotTime(it.name) != null && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS)
        }.map { Snapshot(it.name, sxSnapshotTime(it.name)!!, it.length()) }
            .sortedWith(compareByDescending<Snapshot> { it.time }.thenByDescending { it.name })
    }

    fun backup(): Snapshot? {
        recover()
        return writeSnapshot()
    }

    private fun writeSnapshot(): Snapshot? {
        if (saveFiles().isEmpty()) return null
        directory(history, create = true)
        val time = System.currentTimeMillis()
        val destination = File(history, "$time-${UUID.randomUUID()}.zip")
        val pending = Files.createTempFile(history.toPath(), ".backup-", ".part").toFile()
        try {
            SaveBackup.writePackage(live.takeIf(File::isDirectory), device.takeIf(File::isDirectory), title,
                pending.outputStream())
            sync(pending)
            move(pending, destination)
            return Snapshot(destination.name, time, destination.length())
        } finally {
            pending.delete()
        }
    }

    private fun saveFiles(): List<Pair<String, File>> {
        val files = ArrayList<Pair<String, File>>()
        var entries = 0
        var bytes = 0L
        for ((index, root) in slots.withIndex()) {
            directory(root, create = false)
            if (!root.exists()) continue
            root.walkTopDown().onEnter { dir -> directory(dir, create = false); true }.forEach { file ->
                check(++entries <= SaveBackup.MAX_ENTRIES)
                check(file.canonicalFile == file)
                if (file != root) parts(file.relativeTo(root).invariantSeparatorsPath)
                if (!file.isDirectory) {
                    check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
                    files += "$index/${file.relativeTo(root).invariantSeparatorsPath}" to file
                    bytes += file.length()
                    check(bytes <= SaveBackup.MAX_UNPACKED)
                }
            }
        }
        return files
    }

    fun fingerprint(): String? {
        recover()
        val files = saveFiles()
        if (files.isEmpty()) return null
        val total = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        for ((path, file) in files.sortedBy { it.first }) {
            val hash = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                var count: Int
                while (input.read(buffer).also { count = it } > 0) hash.update(buffer, 0, count)
            }
            total.update(path.toByteArray(Charsets.UTF_8))
            total.update(0.toByte())
            total.update(hash.digest())
        }
        return total.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun restore(name: String) {
        recover()
        val archive = snapshotFile(name)
        directory(journal, create = true)
        try {
            unpack(archive, journal)
            writeSnapshot()
            slots.forEachIndexed { index, slot ->
                if (slot.exists()) marker("existed-$index")
            }
            marker("prepared")
            slots.forEachIndexed { index, slot ->
                if (slot.exists()) move(slot, child("old-$index"))
            }
            slots.forEachIndexed { index, slot ->
                val incoming = child("new-$index")
                if (incoming.exists()) move(incoming, slot)
            }
            marker("committed")
        } catch (failure: Exception) {
            try {
                recover()
            } catch (recovery: Exception) {
                failure.addSuppressed(recovery)
            }
            throw failure
        }
        recover()
    }

    fun snapshotFile(name: String): File {
        require(sxSnapshotTime(name) != null)
        directory(history, create = false)
        return File(history, name).also {
            check(Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) && it.canonicalFile == it)
        }
    }

    fun containsSnapshot(name: String): Boolean {
        require(sxSnapshotTime(name) != null)
        directory(history, create = false)
        return Files.isRegularFile(File(history, name).toPath(), NOFOLLOW_LINKS)
    }

    fun receive(name: String, sha256: String, stream: InputStream) = synchronized(sxArchiveLock) {
        require(sxSnapshotTime(name) != null)
        require(Regex("[0-9a-f]{64}").matches(sha256))
        directory(history, create = true)
        val archive = File(history, name)
        if (Files.exists(archive.toPath(), NOFOLLOW_LINKS)) {
            check(snapshotFile(name).inputStream().use { it.sha256(SX_MAX_ARCHIVE) } == sha256) {
                "Local snapshot has different contents"
            }
            return@synchronized
        }
        val staging = Files.createTempDirectory(history.toPath(), ".receive-").toFile()
        try {
            val pending = File(staging, "archive.zip")
            val digest = pending.outputStream().use { stream.sha256(SX_MAX_ARCHIVE, it) }
            check(digest == sha256) { "Cloud snapshot checksum mismatch" }
            unpack(pending, staging)
            sync(pending)
            move(pending, archive)
        } finally {
            staging.deleteRecursively()
        }
    }

    fun recover() {
        directory(live.parentFile!!, create = false)
        directory(journal, create = false)
        if (!journal.exists()) return
        if (child("prepared").isFile && !child("committed").isFile) {
            slots.forEachIndexed { index, slot ->
                val previous = child("old-$index")
                val incoming = child("new-$index")
                directory(slot, create = false)
                if (previous.exists()) {
                    directory(previous, create = false)
                    if (slot.exists()) move(slot, incoming)
                    move(previous, slot)
                } else if (!child("existed-$index").isFile && slot.exists()) {
                    move(slot, incoming)
                }
            }
        }
        // Once detached, an interruption during cleanup cannot reopen the journal.
        val retired = File(journal.parentFile, "${journal.name}-${UUID.randomUUID()}.done")
        move(journal, retired)
        retired.deleteRecursively()
    }

    private fun unpack(archive: File, staging: File) {
        val expected = ZipFile(archive).use {
            check(it.size() in 1..SaveBackup.MAX_ENTRIES)
            it.entries().asSequence().map { entry -> entry.name }.toList().toSet().also { names ->
                check(names.size == it.size())
            }
        }
        var size = 0L
        var files = 0
        val seen = HashSet<String>()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        ZipInputStream(archive.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                check(entry.name in expected)
                val name = entry.name.removeSuffix("/")
                check(seen.add(name) && seen.size <= SaveBackup.MAX_ENTRIES)
                val path = parts(name)
                val index = when (path.first()) {
                    title -> 0
                    "$title.device" -> 1
                    else -> throw IOException("Save title does not match")
                }
                val root = File(staging, "new-$index")
                val destination = path.drop(1).fold(root) { parent, part -> File(parent, part) }
                if (entry.isDirectory) {
                    check(input.read() == -1)
                    directory(destination, create = true)
                } else {
                    check(path.size > 1 && !destination.exists())
                    directory(destination.parentFile!!, create = true)
                    destination.outputStream().use { out ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            size += count
                            check(size <= SaveBackup.MAX_UNPACKED)
                            out.write(buffer, 0, count)
                        }
                    }
                    files++
                }
                input.closeEntry()
            }
        }
        check(files > 0 && seen.size == expected.size)
    }

    private fun child(name: String) = File(journal, name)

    private fun marker(name: String) {
        val pending = child(".mark")
        pending.writeText("")
        sync(pending)
        move(pending, child(name))
    }

    private fun directory(file: File, create: Boolean) {
        check(file.canonicalFile == file && !Files.isSymbolicLink(file.toPath()))
        if (file.exists()) check(file.isDirectory)
        else if (create) check(file.mkdirs() || file.isDirectory)
    }

    private fun parts(path: String) = path.split('/').also { items ->
        check(path.length <= 1024 && items.size <= 32)
        check(items.all { it.isNotEmpty() && it != "." && it != ".." && it.none { c ->
            c == '\\' || c == ':' || c.isISOControl()
        } })
    }

    private fun sync(file: File) = RandomAccessFile(file, "rw").use { it.fd.sync() }

    private fun move(from: File, to: File) {
        check(!Files.exists(to.toPath(), NOFOLLOW_LINKS))
        Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE)
    }

}
