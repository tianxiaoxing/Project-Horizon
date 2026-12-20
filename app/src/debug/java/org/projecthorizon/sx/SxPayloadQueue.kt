package org.projecthorizon.sx

import java.io.Closeable
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Only the caller touches the index. Bound outstanding work even on very large RomFS trees. */
internal class SxPayloadQueue(private val cancelled: () -> Boolean) : Closeable {
    private val workers = Executors.newFixedThreadPool(6)
    private val buffers = ThreadLocal.withInitial { ByteArray(128 * 1024) }
    private val pending = ArrayDeque<Future<() -> Unit>>()

    fun enqueue(file: File, dest: File?, size: Long, accept: (ByteArray) -> Unit) {
        if (pending.size >= 36) finishOne()
        pending.addLast(workers.submit<() -> Unit> {
            val buffer = buffers.get()!!
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { src ->
                dest?.let { Files.newOutputStream(it.toPath(), CREATE_NEW, WRITE) }.use { out ->
                    var remaining = size
                    while (remaining > 0) {
                        check(!cancelled() && !Thread.currentThread().isInterrupted) { "任务已取消" }
                        val n = src.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        check(n > 0) { "游戏文件提前结束" }
                        digest.update(buffer, 0, n)
                        out?.write(buffer, 0, n)
                        remaining -= n
                    }
                    check(src.read() == -1) { "游戏文件长度已变化" }
                }
            }
            val hash = digest.digest()
            return@submit { accept(hash) }
        })
    }

    private fun finishOne() {
        try {
            pending.removeFirst().get().invoke()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    fun drain() {
        while (pending.isNotEmpty()) finishOne()
    }

    override fun close() {
        workers.shutdownNow()
        // Never let rollback remove the staging directory while a writer is still using it.
        while (!workers.awaitTermination(1, TimeUnit.SECONDS)) continue
    }
}
