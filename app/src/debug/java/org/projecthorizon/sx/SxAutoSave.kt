package org.projecthorizon.sx

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal class SxAutoSave(scope: File, account: String, titleId: String) {
    private val directory = File(accountDirectory(scope, account), titleId.also { require(titlePattern.matches(it)) })
    private val preference = File(directory, "enabled")
    private val fingerprint = File(directory, "last-captured")
    private val lastReceived = File(directory, "last-received")
    private val queue = File(directory, "outbox")

    val enabled get() = Files.isRegularFile(preference.toPath(), NOFOLLOW_LINKS)

    fun enable(value: Boolean) {
        if (value) write(preference, "")
        else if (enabled) check(preference.delete())
    }

    fun capture(store: SxSaveStore): Boolean {
        if (!enabled) return false
        val current = store.fingerprint() ?: return false
        if (Files.isRegularFile(fingerprint.toPath(), NOFOLLOW_LINKS) && fingerprint.readText() == current) return false
        val snapshot = store.backup() ?: return false
        write(File(queue, snapshot.name), "")
        write(fingerprint, current)
        return true
    }

    fun pending(): Int = queued().size

    fun sync(store: SxSaveStore, dav: SxWebDav, active: () -> Boolean = { true }): Boolean {
        for (mark in queued().take(3)) {
            if (!active() || !enabled) return false
            dav.upload(store.snapshotFile(mark.name))
            check(mark.delete())
        }
        if (active() && enabled) {
            // Keep cloud copies in the history. The existing restore confirmation is the only way to replace live progress.
            val cloud = dav.list().firstOrNull { !store.containsSnapshot(it.snapshot) }
            val previous = if (Files.isRegularFile(lastReceived.toPath(), NOFOLLOW_LINKS)) lastReceived.readText() else ""
            if (cloud != null && cloud.pathName > previous && active() && enabled) {
                dav.download(cloud) { store.receive(cloud.snapshot, cloud.sha256, it) }
                write(lastReceived, cloud.pathName)
            }
        }
        return pending() > 0
    }

    private fun queued() = queue.listFiles().orEmpty().filter {
        sxSnapshotTime(it.name) != null && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS)
    }.sortedBy { it.name }

    private fun write(path: File, value: String) {
        val dir = checkNotNull(path.parentFile)
        check(dir.canonicalFile == dir && (dir.isDirectory || dir.mkdirs()))
        val temp = Files.createTempFile(dir.toPath(), ".save-sync-", ".part").toFile()
        try {
            temp.outputStream().use { it.write(value.toByteArray(Charsets.UTF_8)); it.fd.sync() }
            Files.move(temp.toPath(), path.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } finally {
            temp.delete()
        }
    }

    companion object {
        private val titlePattern = Regex("[0-9A-Fa-f]{16}")
        fun titles(scope: File, account: String) = accountDirectory(scope, account).listFiles().orEmpty()
            .filter { titlePattern.matches(it.name) && it.isDirectory && it.canonicalFile == it }
            .map { it.name }.filter { SxAutoSave(scope, account, it).enabled }

        private fun accountDirectory(scope: File, account: String): File {
            require(Regex("[a-f0-9]{64}").matches(account))
            return File(scope, "save-sync/$account").also { check(it.canonicalFile == it) }
        }
    }
}
