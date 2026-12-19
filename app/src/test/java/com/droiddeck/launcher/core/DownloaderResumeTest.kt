package com.droiddeck.launcher.core

import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DownloaderResumeTest {
    private val data = ByteArray(300_000) { (it % 251).toByte() }
    private val sha256 = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private val cutAt = 100_000
    private val requests = CopyOnWriteArrayList<String?>()
    private lateinit var server: ServerSocket
    private lateinit var dir: File
    private lateinit var thread: Thread
    @Volatile private var misbehave = false
    @Volatile private var etag: String? = "\"v1\""
    @Volatile private var corrupt = false
    @Volatile private var holdAfterFirstChunk = false
    private var bodyStarted = CountDownLatch(1)
    private var continueBody = CountDownLatch(1)

    @Before fun setUp() {
        dir = Files.createTempDirectory("downloader-resume").toFile()
        server = ServerSocket(0)
        thread = Thread {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    runCatching { handle(socket) }
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }
    }

    @After fun tearDown() {
        server.close()
        dir.deleteRecursively()
    }

    private fun handle(socket: Socket) = socket.use {
        val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val path = input.readLine() ?: return@use
        var range: String? = null
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        requests.add(range)
        val out = it.getOutputStream()
        val validator = etag?.let { tag -> "ETag: $tag\r\n" } ?: ""
        val content = if (corrupt && "/corrupt" in path) ByteArray(data.size) else data
        val from = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull()
        if ("/unavailable" in path) {
            out.write("HTTP/1.1 503 Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        } else if ("/invalid-206" in path) {
            out.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 8-10/11\r\nContent-Length: 3\r\nConnection: close\r\n\r\nbad".toByteArray())
        } else if (misbehave) {
            val start = if (from == null) "200 OK" else "206 Partial Content"
            val extra = if (from == null) "" else "Content-Range: bytes 0-${data.size - 1}/${data.size}\r\n"
            out.write("HTTP/1.1 $start\r\n${extra}${validator}Content-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
            if (holdAfterFirstChunk) {
                out.write(content, 0, 1024)
                out.flush()
                bodyStarted.countDown()
                continueBody.await(5, TimeUnit.SECONDS)
            } else {
                out.write(content)
                out.flush()
            }
        } else if (from == null) {
            val length = if ("/no-length" in path) "" else "Content-Length: ${data.size}\r\n"
            out.write("HTTP/1.1 200 OK\r\n${validator}${length}Connection: close\r\n\r\n".toByteArray())
            out.write(content, 0, cutAt)
            out.flush()
        } else {
            val rest = data.size - from
            out.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-${data.size - 1}/${data.size}\r\n" +
                "${validator}Content-Length: $rest\r\nConnection: close\r\n\r\n").toByteArray())
            out.write(content, from, if ("/cut-twice" in path && from == cutAt) rest / 2 else rest)
            out.flush()
        }
    }

    @Test fun verifiedPackageResumesOnceAndReusesOnlyIntactCache() {
        val url = "http://127.0.0.1:${server.localPort}/horizon.apk"
        val target = File(dir, "horizon.apk")
        val progress = mutableListOf<Float>()
        assertTrue(Downloader.downloadVerifiedFile(url, target, data.size.toLong(), sha256, null))
        assertTrue(Downloader.downloadVerifiedFile(url, target, data.size.toLong(), sha256) { progress.add(it) })
        assertEquals(listOf(1f), progress)
        assertEquals(listOf<String?>(null, "bytes=$cutAt-"), requests.toList())
        assertFalse(File(dir, "horizon.apk.resume.properties").exists())
        target.writeBytes(ByteArray(data.size))
        misbehave = true
        assertTrue(Downloader.downloadVerifiedFile(url, target, data.size.toLong(), sha256, null))
        assertArrayEquals(data, target.readBytes())
        assertEquals(listOf<String?>(null, "bytes=$cutAt-", null), requests.toList())
    }

    @Test fun repeatedInterruptionsLeaveAResumableFileForManualRetry() {
        val url = "http://127.0.0.1:${server.localPort}/cut-twice"
        val target = File(dir, "linuxfs.tar.zst")
        assertFalse(Downloader.downloadVerifiedFile(url, target, data.size.toLong(), sha256, null))
        assertEquals(listOf<String?>(null, "bytes=$cutAt-"), requests.toList())
        val kept = target.length()
        assertTrue(kept > cutAt && kept < data.size)
        assertTrue(Downloader.downloadVerifiedFile(url, target, data.size.toLong(), sha256, null))
        assertEquals("bytes=$kept-", requests.last())
        assertArrayEquals(data, target.readBytes())
    }

    @Test fun releaseSizeDetectsAnInterruptedResponseEvenWithoutContentLength() {
        val url = "http://127.0.0.1:${server.localPort}/no-length"
        val target = File(dir, "peanuts.apk")
        assertTrue(Downloader.downloadVerifiedFile(url, target, data.size.toLong(), sha256, null))
        assertEquals(listOf<String?>(null, "bytes=$cutAt-"), requests.toList())
        assertArrayEquals(data, target.readBytes())
    }

    @Test fun inconsistentReleaseSizeCannotReplaceAnExistingPartial() {
        val url = "http://127.0.0.1:${server.localPort}/first"
        val target = File(dir, "component.part")
        assertFalse(Downloader.downloadFile(url, target, true, sha256, null))
        assertFalse(Downloader.downloadVerifiedFile(url, target, data.size + 1L, sha256, null))
        assertEquals(cutAt.toLong(), target.length())
        assertEquals(listOf<String?>(null, "bytes=$cutAt-"), requests.toList())
    }

    @Test fun unavailableMirrorPreservesValidatedPartialAndConfiguredSourceIsPreferredOnRetry() {
        val url = "http://127.0.0.1:${server.localPort}/component"
        val unavailable = "http://127.0.0.1:${server.localPort}/unavailable"
        val target = File(dir, "component.part")
        assertFalse(Downloader.downloadCandidates(url, listOf(url, unavailable), target, true, sha256, null))
        assertEquals(cutAt.toLong(), target.length())
        assertTrue(Downloader.downloadCandidates(url, listOf(unavailable, url), target, true, sha256, null))
        assertEquals(listOf<String?>(null, null, "bytes=$cutAt-"), requests.toList())
        assertArrayEquals(data, target.readBytes())
    }

    @Test fun unsolicitedPartialResponseDoesNotRecurseOrReplaceAnExistingPartial() {
        val url = "http://127.0.0.1:${server.localPort}/first"
        val bad = "http://127.0.0.1:${server.localPort}/invalid-206"
        val target = File(dir, "component.part")
        assertFalse(Downloader.downloadFile(url, target, true, sha256, null))
        assertFalse(Downloader.downloadVerifiedFile(bad, target, data.size.toLong(), sha256, null))
        assertEquals(listOf<String?>(null, null), requests.toList())
        assertEquals(cutAt.toLong(), target.length())
    }

    @Test fun cutOffDownloadResumesFromWhatWasKept() {
        val url = "http://127.0.0.1:${server.localPort}/runtime.tar.zst"
        val target = File(dir, "runtime.tar.zst")

        assertFalse("the cut-off transfer must not report success", Downloader.downloadFile(url, target, true, null))
        val kept = target.length()
        assertTrue("the partial bytes stay on disk (kept=$kept)", kept in 1 until data.size)

        assertTrue(Downloader.downloadFile(url, target, true, null))
        assertEquals(data.size.toLong(), target.length())
        assertArrayEquals(data, target.readBytes())
        assertEquals(listOf<String?>(null, "bytes=$kept-"), requests.toList())
    }

    @Test fun answerFromTheWrongOffsetIsNotAppended() {
        val url = "http://127.0.0.1:${server.localPort}/runtime.tar.zst"
        val target = File(dir, "runtime.tar.zst")

        assertFalse(Downloader.downloadFile(url, target, true, null))
        val kept = target.length()
        assertTrue(kept in 1 until data.size)

        misbehave = true
        assertTrue(Downloader.downloadFile(url, target, true, null))
        assertEquals(data.size.toLong(), target.length())
        assertArrayEquals("the file must not be the kept bytes plus a misplaced body", data, target.readBytes())
        assertEquals(listOf<String?>(null, "bytes=$kept-", null), requests.toList())
    }

    @Test fun legacyPartialWithoutValidatorRestartsAtZero() {
        val url = "http://127.0.0.1:${server.localPort}/runtime.tar.zst"
        val target = File(dir, "runtime.tar.zst")
        target.writeBytes(ByteArray(cutAt) { 9 })
        misbehave = true
        assertTrue(Downloader.downloadFile(url, target, true, null))
        assertArrayEquals(data, target.readBytes())
        assertEquals(listOf<String?>(null), requests.toList())
    }

    @Test fun missingStrongETagPreventsUnsafeResume() {
        val url = "http://127.0.0.1:${server.localPort}/runtime.tar.zst"
        val target = File(dir, "runtime.tar.zst")
        etag = null
        assertFalse(Downloader.downloadFile(url, target, true, null))
        misbehave = true
        assertTrue(Downloader.downloadFile(url, target, true, null))
        assertArrayEquals(data, target.readBytes())
        assertEquals(listOf<String?>(null, null), requests.toList())
    }

    @Test fun switchingCandidateDoesNotAppendToDifferentSource() {
        val first = "http://127.0.0.1:${server.localPort}/first"
        val second = "http://127.0.0.1:${server.localPort}/second"
        val target = File(dir, "runtime.tar.zst")
        assertFalse(Downloader.downloadFile(first, target, true, sha256, null))
        misbehave = true
        assertTrue(Downloader.downloadFile(second, target, true, sha256, null))
        assertArrayEquals(data, target.readBytes())
        assertEquals(listOf<String?>(null, null), requests.toList())
    }

    @Test fun corruptCandidateFallsBackAfterChecksumMismatch() {
        val first = "http://127.0.0.1:${server.localPort}/corrupt"
        val second = "http://127.0.0.1:${server.localPort}/clean"
        val target = File(dir, "runtime.tar.zst")
        misbehave = true
        corrupt = true
        assertTrue(Downloader.downloadCandidates(first, listOf(first, second), target, true, sha256, null))
        assertArrayEquals(data, target.readBytes())
        assertEquals(listOf<String?>(null, null), requests.toList())
    }

    @Test fun executableMetadataIsAlwaysDirect() {
        val url = "https://api.github.com/repos/GloriousEggroll/proton-ge-custom/releases"
        assertEquals(listOf(url), DownloadSource.candidates(url))
        val catalog = "https://raw.githubusercontent.com/Droid-Deck/DroidDeck-CI/main/catalog.json"
        assertEquals(listOf(catalog), DownloadSource.candidates(catalog))
    }


    @Test fun cancelStopsTheTransferWithoutTryingAnotherSource() {
        val first = "http://127.0.0.1:${server.localPort}/first"
        val second = "http://127.0.0.1:${server.localPort}/second"
        val target = File(dir, "runtime.tar.zst")
        misbehave = true
        val polls = java.util.concurrent.atomic.AtomicInteger()
        val cancelled = java.util.function.BooleanSupplier { polls.incrementAndGet() > 2 }
        assertFalse(Downloader.downloadCandidates(first, listOf(first, second), target, true, null, cancelled, null))
        assertEquals("a cancel must not fall back to the next source", listOf<String?>(null), requests.toList())
        assertTrue("the transfer stopped early (kept=${target.length()})", target.length() in 1 until data.size)
    }

    @Test fun cancellationDisconnectsAStalledTransfer() {
        val url = "http://127.0.0.1:${server.localPort}/first"
        val target = File(dir, "runtime.tar.zst")
        misbehave = true
        holdAfterFirstChunk = true
        val cancellation = Downloader.Cancellation()
        val executor = Executors.newSingleThreadExecutor()
        val cancelExecutor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Boolean> { Downloader.downloadFile(url, target, true, null, cancellation, null) }
            assertTrue("server sent the first chunk", bodyStarted.await(2, TimeUnit.SECONDS))
            val cancelled = cancelExecutor.submit { cancellation.cancel() }
            cancelled.get(10, TimeUnit.SECONDS)
            assertFalse("cancelled download", result.get(10, TimeUnit.SECONDS))
            assertEquals(listOf<String?>(null), requests.toList())
        } finally {
            continueBody.countDown()
            executor.shutdownNow()
            cancelExecutor.shutdownNow()
        }
    }

    @Test fun aCancelBeforeTheFirstRequestSendsNothing() {
        val url = "http://127.0.0.1:${server.localPort}/runtime.tar.zst"
        val target = File(dir, "runtime.tar.zst")
        assertFalse(Downloader.downloadFile(url, target, true, null, { true }, null))
        assertEquals(emptyList<String?>(), requests.toList())
    }

    @Test fun withoutADigestOnlyTheOriginalUrlIsTried() {
        val url = "https://github.com/owner/repo/releases/download/v1/app.AppImage"
        assertEquals(listOf(url), Downloader.sources(url, null))
        assertEquals(DownloadSource.candidates(url), Downloader.sources(url, "a".repeat(64)))
    }
}
