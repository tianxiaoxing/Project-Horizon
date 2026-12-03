package org.projecthorizon.sx

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import javax.net.SocketFactory
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xml.sax.InputSource
import org.xml.sax.SAXException

internal class SxWebDav(
    private val config: Config,
    titleId: String,
    transport: OkHttpClient = client,
) {
    class Config(rawUrl: String, val user: String, val password: String) {
        val base: HttpUrl
        val account: String

        init {
            val url = rawUrl.trim().toHttpUrlOrNull()
            require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
                url.query == null && url.fragment == null && '@' !in rawUrl.substringAfter("://").substringBefore('/'))
            require(user.isNotBlank() && ':' !in user && user.none(Char::isISOControl) &&
                password.isNotEmpty() && password.none(Char::isISOControl))
            base = if (url.encodedPath.endsWith('/')) url else url.newBuilder().addPathSegment("").build()
            account = "$base\n$user".byteInputStream().use { it.sha256(16384) }
        }
    }

    class Remote private constructor(val pathName: String, val snapshot: String, val sha256: String, val time: Long) {
        companion object {
            fun parse(name: String): Remote? {
                val match = remoteName.matchEntire(name) ?: return null
                val snapshot = "${match.groupValues[1]}.zip"
                val time = sxSnapshotTime(snapshot) ?: return null
                return Remote(name, snapshot, match.groupValues[2], time)
            }
        }
    }

    class Rejected(val status: Int, val action: String) : IOException("WebDAV $action ($status)")

    private val http = transport.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()
    private val folder = config.base.newBuilder()
        .addPathSegment("horizon-switch-${titleId.uppercase(Locale.ROOT).also { require(titlePattern.matches(it)) }}")
        .addPathSegment("").build()

    fun verify() {
        request("PROPFIND", config.base, folderQuery, depth = "0").use { response ->
            ensure(response, "open folder", 207)
            val document = listingXml(response)
            check(document.getElementsByTagNameNS("DAV:", "collection").length > 0) { "WebDAV folder required" }
        }
    }

    fun list(): List<Remote> = request("PROPFIND", folder, listingQuery, depth = "1").use { response ->
        if (response.code == 404) return emptyList()
        ensure(response, "list", 207)
        val hrefs = listingXml(response).getElementsByTagNameNS("DAV:", "href")
        (0 until hrefs.length).mapNotNull { i ->
            val link = folder.resolve(hrefs.item(i).textContent.trim()) ?: return@mapNotNull null
            if (link.scheme != folder.scheme || link.host != folder.host || link.port != folder.port ||
                link.query != null || !link.encodedPath.startsWith(folder.encodedPath)) return@mapNotNull null
            Remote.parse(link.encodedPath.removePrefix(folder.encodedPath))
        }.distinctBy { it.pathName }.sortedWith(compareByDescending<Remote> { it.time }.thenByDescending { it.pathName })
    }

    fun upload(archive: File): Remote {
        check(sxSnapshotTime(archive.name) != null && archive.length() in 1..SX_MAX_ARCHIVE)
        val hash = archive.inputStream().use { it.sha256(SX_MAX_ARCHIVE) }
        val remote = checkNotNull(Remote.parse("${archive.name.removeSuffix(".zip")}-$hash.zip"))
        request("MKCOL", folder, emptyBody).use { ensure(it, "create folder", 201, 405) }
        request("PUT", file(remote), archive.asRequestBody(zipType), newFile = true).use { response ->
            if (response.code != 412) {
                ensure(response, "upload", 201, 204, 200)
                return remote
            }
        }
        check(download(remote) { it.sha256(SX_MAX_ARCHIVE) } == hash) { "Existing cloud version has different contents" }
        return remote
    }

    fun <T> download(remote: Remote, reader: (InputStream) -> T): T =
        request("GET", file(remote)).use { response ->
            ensure(response, "download", 200)
            val body = checkNotNull(response.body)
            check(body.contentLength() <= SX_MAX_ARCHIVE)
            body.byteStream().use(reader)
        }

    private fun file(remote: Remote): HttpUrl = folder.newBuilder().addPathSegment(remote.pathName).build()

    private fun request(
        method: String, url: HttpUrl, body: RequestBody? = null, depth: String? = null, newFile: Boolean = false,
    ): Response {
        val request = Request.Builder().url(url).method(method, body)
            .header("Authorization", Credentials.basic(config.user, config.password, Charsets.UTF_8))
        if (depth != null) request.header("Depth", depth)
        if (newFile) request.header("If-None-Match", "*")
        return http.newCall(request.build()).execute()
    }

    private fun ensure(response: Response, action: String, vararg expected: Int) {
        if (response.code !in expected) throw Rejected(response.code, action)
    }

    private fun listingXml(response: Response): org.w3c.dom.Document {
        val bytes = checkNotNull(response.body).byteStream().use { input ->
            val buffer = ByteArray(MAX_LISTING + 1)
            var size = 0
            while (size < buffer.size) {
                val count = input.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
            }
            check(size <= MAX_LISTING)
            buffer.copyOf(size)
        }
        val xml = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        check(!xml.contains("<!DOCTYPE"))
        return DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> throw SAXException("External entities are unavailable") }
        }.parse(InputSource(StringReader(xml)))
    }

    companion object {
        private const val MAX_LISTING = 512 * 1024
        private val titlePattern = Regex("[0-9A-F]{16}")
        private val remoteName = Regex("([0-9]{13}-[a-f0-9-]{36})-([a-f0-9]{64})\\.zip")
        private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS).build()
        fun boundClient(socketFactory: SocketFactory, dns: Dns): OkHttpClient =
            client.newBuilder().socketFactory(socketFactory).dns(dns).build()
        private val emptyBody = ByteArray(0).toRequestBody()
        private val xmlType = "application/xml; charset=utf-8".toMediaType()
        private val zipType = "application/zip".toMediaType()
        private val folderQuery = """<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
            .toRequestBody(xmlType)
        private val listingQuery = """<d:propfind xmlns:d="DAV:"><d:prop><d:getcontentlength/></d:prop></d:propfind>"""
            .toRequestBody(xmlType)
    }
}

internal fun InputStream.sha256(limit: Long, copy: java.io.OutputStream? = null): String {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var bytes = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        bytes += count
        if (bytes > limit) throw IOException("Save archive exceeds limit")
        hash.update(buffer, 0, count)
        copy?.write(buffer, 0, count)
    }
    check(bytes > 0) { "Empty archive" }
    return hash.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
