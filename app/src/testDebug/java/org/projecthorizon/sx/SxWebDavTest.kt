package org.projecthorizon.sx

import java.io.File
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SxWebDavTest {
    @get:Rule val temp = TemporaryFolder()
    private val title = "010051F0207B2000"
    private val folder = "/storage/horizon-switch-$title/"
    private val contents = mutableMapOf<String, ByteArray>()
    private var writes = 0
    private var redirect = false
    private var directory = false
    private var offline = false

    private fun dav(password: String = "test-password"): SxWebDav {
        val fixture = OkHttpClient.Builder().addInterceptor { respond(it.request()) }.build()
        return SxWebDav(SxWebDav.Config("https://fixture.invalid/storage", "test", password), title, fixture)
    }

    private fun respond(request: Request): Response {
        val path = request.url.encodedPath
        val method = request.method
        check(request.url.host == "fixture.invalid" && request.url.isHttps)
        if (offline) throw java.io.IOException("fixture offline")
        if (request.header("Authorization") != Credentials.basic("test", "test-password")) return request.send(401)
        return when {
            path == "/storage/" && method == "PROPFIND" -> {
                assertEquals("0", request.header("Depth"))
                request.xml("<d:response><d:href>$path</d:href><d:resourcetype><d:collection/></d:resourcetype></d:response>")
            }
            path == folder && method == "MKCOL" -> {
                val status = if (directory) 405 else 201
                directory = true
                request.send(status)
            }
            path == folder && method == "PROPFIND" -> {
                if (redirect) {
                    request.send(302).newBuilder().header("Location", "https://other.invalid/").build()
                } else if (!directory) request.send(404)
                else {
                    assertEquals("1", request.header("Depth"))
                    val entries = contents.keys.joinToString("") { "<d:response><d:href>$it</d:href></d:response>" }
                    val outside = contents.keys.firstOrNull()?.substringAfterLast('/') ?: "unrelated"
                    request.xml("$entries<d:response><d:href>/outside/$outside</d:href></d:response>")
                }
            }
            path.startsWith(folder) && method == "PUT" -> {
                assertEquals("*", request.header("If-None-Match"))
                val buffer = Buffer()
                request.body!!.writeTo(buffer)
                val input = buffer.readByteArray()
                if (contents.putIfAbsent(path, input) == null) {
                    writes++
                    request.send(201)
                } else request.send(412)
            }
            path.startsWith(folder) && method == "GET" -> {
                val bytes = contents[path]
                if (bytes == null) request.send(404) else request.send(200, bytes)
            }
            else -> request.send(405)
        }
    }

    private fun Request.xml(inner: String) = send(207,
        """<d:multistatus xmlns:d="DAV:">$inner</d:multistatus>""".toByteArray())

    private fun Request.send(code: Int, body: ByteArray = ByteArray(0)) =
        Response.Builder().request(this).protocol(Protocol.HTTP_1_1).code(code)
            .message("fixture").body(body.toResponseBody("application/octet-stream".toMediaType())).build()

    private fun save(root: File, value: String): File =
        File(root, "save/$title/slot").also { it.parentFile.mkdirs(); it.writeText(value) }

    @Test fun uploadsAndDownloadsOneVersionWithoutTouchingLiveSaveUntilRestore() {
        val first = temp.newFolder().canonicalFile
        val second = temp.newFolder().canonicalFile
        val source = SxSaveStore(first, title)
        val destination = SxSaveStore(second, title)
        val dav = dav()
        dav.verify()
        assertTrue(dav.list().isEmpty())
        save(first, "cloud progress")
        val current = save(second, "local progress")
        val snapshot = source.backup()!!
        dav.upload(source.snapshotFile(snapshot.name))
        dav.upload(source.snapshotFile(snapshot.name))
        assertEquals(1, writes)
        val cloud = dav.list().single()
        assertEquals(snapshot.name, cloud.snapshot)
        dav.download(cloud) { destination.receive(cloud.snapshot, cloud.sha256, it) }
        assertEquals("local progress", current.readText())
        destination.restore(cloud.snapshot)
        assertEquals("cloud progress", current.readText())
        assertEquals(2, destination.snapshots().size)
    }

    @Test fun corruptedDownloadDoesNotAppearInLocalHistory() {
        val first = temp.newFolder().canonicalFile
        val second = temp.newFolder().canonicalFile
        val source = SxSaveStore(first, title)
        val destination = SxSaveStore(second, title)
        val current = save(second, "my progress")
        save(first, "original")
        val dav = dav()
        val cloud = dav.upload(source.snapshotFile(source.backup()!!.name))
        contents["$folder${cloud.pathName}"] = "different bytes".toByteArray()
        assertTrue(runCatching {
            dav.download(cloud) { destination.receive(cloud.snapshot, cloud.sha256, it) }
        }.isFailure)
        assertTrue(destination.snapshots().isEmpty())
        assertEquals("my progress", current.readText())
    }

    @Test fun invalidLoginAndRedirectAreReportedWithoutFollowingIt() {
        val rejected = runCatching { dav("a different password").verify() }.exceptionOrNull()
        assertEquals(401, (rejected as? SxWebDav.Rejected)?.status)
        directory = true
        redirect = true
        val moved = runCatching { dav().list() }.exceptionOrNull()
        assertEquals(302, (moved as? SxWebDav.Rejected)?.status)
        assertFalse(runCatching { SxWebDav.Config("http://127.0.0.1/", "test", "test-password") }.isSuccess)
    }

    @Test fun savedOutboxSurvivesOfflineAndDoesNotRequeueUnchangedProgress() {
        val root = temp.newFolder().canonicalFile
        val store = SxSaveStore(root, title)
        val account = SxWebDav.Config("https://fixture.invalid/storage", "test", "test-password").account
        val first = SxAutoSave(root, account, title)
        save(root, "first committed progress")
        assertFalse(first.capture(store))
        first.enable(true)
        assertTrue(first.capture(store))
        assertFalse(first.capture(store))
        offline = true
        assertTrue(runCatching { first.sync(store, dav()) }.isFailure)
        val restarted = SxAutoSave(root, account, title)
        assertEquals(1, restarted.pending())
        offline = false
        assertFalse(restarted.sync(store, dav()))
        assertEquals(0, restarted.pending())
        assertEquals(1, writes)
        assertFalse(restarted.capture(store))
        val different = SxWebDav.Config("https://fixture.invalid/storage", "different", "test-password").account
        assertFalse(SxAutoSave(root, different, title).enabled)
    }

    @Test fun retainsIndependentVersionsWhenBothDevicesHaveNewProgress() {
        val firstRoot = temp.newFolder().canonicalFile
        val secondRoot = temp.newFolder().canonicalFile
        val account = SxWebDav.Config("https://fixture.invalid/storage", "test", "test-password").account
        val firstStore = SxSaveStore(firstRoot, title)
        val secondStore = SxSaveStore(secondRoot, title)
        val first = SxAutoSave(firstRoot, account, title).apply { enable(true) }
        val second = SxAutoSave(secondRoot, account, title).apply { enable(true) }
        val firstLive = save(firstRoot, "A kept playing")
        val secondLive = save(secondRoot, "B kept playing")
        first.capture(firstStore)
        second.capture(secondStore)
        first.sync(firstStore, dav())
        second.sync(secondStore, dav())
        first.sync(firstStore, dav())
        assertEquals(2, dav().list().size)
        assertEquals(2, firstStore.snapshots().size)
        assertEquals(2, secondStore.snapshots().size)
        assertEquals("A kept playing", firstLive.readText())
        assertEquals("B kept playing", secondLive.readText())
    }
}
