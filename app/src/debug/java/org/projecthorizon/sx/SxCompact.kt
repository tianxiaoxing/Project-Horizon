package org.projecthorizon.sx

import com.nx.android.domain.Ported
import org.json.JSONObject
import java.io.*
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest

/** Keep the v1 recovery file byte-for-byte intact. Only static, identical inputs are expendable. */
internal object SxCompact {
    private val assets = Regex("""shaders\.dmsv|mods/[\w.-]+\.(patched\.bin|sites\.tsv)|profile/[a-fA-F0-9]{16}/shader_map\.tsv""")
    private fun record(port: Ported) = File(SxDirect.job(port), "compact.json")
    fun enabled(port: Ported) = record(port).isFile

    private fun index(port: Ported): File {
        val file = File(requireNotNull(SxDirect.folder(port)), SxDirect.INDEX)
        check(file.canonicalFile == file && file.isFile) { "找不到固定目录索引" }
        return file
    }

    private fun asset(port: Ported, name: String) = File(port.pack, name).also {
        check(assets.matches(name) && it.canonicalFile == it && !Files.isSymbolicLink(it.toPath())) { "运行文件路径异常" }
    }

    // Stream the small index only. Never touch the multi-GB RomFS when reclaiming duplicate files.
    fun inspect(port: Ported, payload: ((String, Long) -> Unit)? = null): JSONObject {
        val result = JSONObject()
        val digest = MessageDigest.getInstance("SHA-256")
        val stream = object : DigestInputStream(index(port).inputStream().buffered(256 * 1024), digest) {
            var position = 0L
            override fun read(): Int = super.read().also { if (it >= 0) position++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, len).also { if (it > 0) position += it }
        }
        DataInputStream(stream).use { src ->
            check(src.readUTF() == SxArchive.LINKED_MAGIC && src.readUTF() == port.titleId.lowercase()) { "直读索引不匹配" }
            val buffer = ByteArray(256 * 1024)
            var count = 0
            while (true) {
                val path = src.readUTF()
                if (path.isEmpty()) break
                val size = src.readLong()
                check(++count <= SxArchive.MAX_ENTRIES && SxArchive.valid(path) && size >= -1) { "直读索引格式异常" }
                val name = path.removePrefix("pack/")
                if (name.substringBefore('/') in setOf("RomFS", "aoc")) {
                    if (size >= 0) src.readFully(buffer, 0, 32)
                    payload?.invoke(name, size)
                } else if (size >= 0) {
                    val offset = stream.position
                    val sha = if (payload == null && size >= 256 * 1024 && assets.matches(name))
                        MessageDigest.getInstance("SHA-256") else null
                    var left = size
                    while (left > 0) {
                        val n = minOf(left, buffer.size.toLong()).toInt()
                        src.readFully(buffer, 0, n)
                        sha?.update(buffer, 0, n)
                        left -= n
                    }
                    if (sha != null) result.put(name, JSONObject().put("at", offset).put("size", size)
                        .put("sha", SxArchive.hex(sha.digest())))
                }
            }
            check(src.read() == -1 && SxArchive.hex(digest.digest()) == SxDirect.hash(port)) {
                "直读索引已变化，已保留原文件"
            }
        }
        return result
    }

    fun enable(port: Ported): Long {
        val info = inspect(port)
        SxDirect.atomicText(record(port), info.toString())
        return trim(port)
    }

    /** Restore the original fixed filenames required by nx2Arm, with a private digest per range. */
    fun prepare(port: Ported) {
        if (!enabled(port)) return
        val files = JSONObject(record(port).readText())
        val buffer = ByteArray(256 * 1024)
        index(port).inputStream().use { src ->
            for (name in files.keys()) {
                val target = asset(port, name)
                val item = files.getJSONObject(name)
                if (target.exists()) continue
                val temp = File(SxDirect.job(port), "runtime.pending")
                try {
                    var left = item.getLong("size")
                    check(left + 32L * 1024 * 1024 <= port.pack.usableSpace) { "应用内空间不足，无法临时展开运行文件" }
                    src.channel.position(item.getLong("at"))
                    val digest = MessageDigest.getInstance("SHA-256")
                    temp.outputStream().use { out ->
                        while (left > 0) {
                            val n = src.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                            check(n > 0) { "直读索引不完整" }
                            out.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            left -= n
                        }
                    }
                    check(SxArchive.hex(digest.digest()) == item.getString("sha")) { "直读运行文件校验失败，请检查固定目录" }
                    Files.move(temp.toPath(), target.toPath())
                } finally {
                    Files.deleteIfExists(temp.toPath())
                }
            }
        }
    }

    fun trim(port: Ported): Long {
        if (!enabled(port)) return 0
        Files.deleteIfExists(File(SxDirect.job(port), "runtime.pending").toPath())
        val dir = requireNotNull(SxDirect.folder(port))
        if (!SxDirect.readable(port.copy(romfsAt = File(dir, "RomFS").path))) return 0
        val files = JSONObject(record(port).readText())
        var freed = 0L
        val fingerprint = SxArchive()
        for (name in files.keys()) {
            val file = asset(port, name)
            val item = files.getJSONObject(name)
            if (file.isFile && file.length() == item.getLong("size") &&
                fingerprint.fingerprint(file.inputStream()) == item.getString("sha")) {
                Files.delete(file.toPath())
                freed += item.getLong("size")
            }
        }
        return freed
    }
}
