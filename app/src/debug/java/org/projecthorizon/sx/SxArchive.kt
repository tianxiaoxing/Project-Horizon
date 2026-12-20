package org.projecthorizon.sx

import com.nx.android.domain.PortablePack
import com.nx.android.domain.Ported
import org.json.JSONObject
import java.io.*
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** A sequential, uncompressed container. A single RomFS file can exceed 4 GiB on SAF. */
internal class SxArchive(
    private val cancelled: () -> Boolean = { false },
    private val progress: (Int, Long) -> Unit = { _, _ -> },
    private val tick: (Long) -> Unit = {},
) {
    private val buffer = ByteArray(512 * 1024)
    private var total = 0L
    private var files = 0
    private fun complete(size: Long) {
        total += size
        tick(total)
        if (++files % 512 == 0) progress(files, total)
    }
    private val magic = "Horizon/nx2Arm/1"

    private fun stream(input: InputStream, out: OutputStream?, length: Long? = null) {
        var left = length ?: Long.MAX_VALUE
        while (left > 0) {
            tick(total)
            val count = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (count < 0) {
                check(length == null) { "文件提前结束" }
                return
            }
            out?.write(buffer, 0, count)
            left -= count
            total += count
        }
    }

    fun fingerprint(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(input, digest).use { stream(it, null) }
        return hex(digest.digest())
    }

    private fun payload(folder: File?, path: String): File? {
        if (folder == null || path.substringAfter("pack/", "").substringBefore('/') !in setOf("RomFS", "aoc")) return null
        val f = File(folder, path.removePrefix("pack/"))
        check(f.canonicalFile == f && !Files.isSymbolicLink(f.toPath())) { "游戏目录含链接或路径冲突" }
        return f
    }

    fun write(pack: Ported, host: File, output: OutputStream, directory: File? = null): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DataOutputStream(DigestOutputStream(output.buffered(buffer.size), digest)).use { out ->
          SxPayloadQueue(cancelled).use { queue ->
            val id = pack.titleId.lowercase()
            val rom = if (pack.romfsAt.isEmpty()) File(pack.pack, PortablePack.ROMFS) else File(pack.romfsAt)
            check(rom.isDirectory && rom.canonicalFile == rom) { "找不到游戏的 RomFS" }
            out.writeUTF(if (directory == null) magic else LINKED_MAGIC)
            out.writeUTF(id)
            var count = 0
            fun entry(path: String, size: Long) {
                check(++count <= MAX_ENTRIES && valid(path)) { "不支持的数据包路径或文件过多" }
                out.writeUTF(path)
                out.writeLong(size)
            }
            fun put(file: File, path: String, depth: Int = 0) {
                check(depth <= 128 && !Files.isSymbolicLink(file.toPath())) { "不支持目录链接或过深的路径" }
                val dest = payload(directory, path)
                if (file.isDirectory) {
                    queue.drain()
                    if (dest != null && file != dest) check(dest.mkdir()) { "无法创建游戏子目录，文件名可能冲突" }
                    entry(path, -1)
                    for (child in file.listFiles() ?: error("无法读取游戏目录")) {
                        if (path == "pack" && child.name in setOf(PortablePack.SAVES, PortablePack.ROMFS, "aoc")) continue
                        put(child, "$path/" + child.name, depth + 1)
                    }
                    return
                }
                check(file.isFile && !file.name.endsWith(".keys", true)) { "发现不能导出的文件" }
                if (path == "pack/nx2a-data.json" || path == "runtime/build.json") {
                    check(file.length() in 1..MAX_META) { "游戏清单异常" }
                    val json = JSONObject(file.readText())
                    val portable = if (path.startsWith("pack/")) PortablePack.manifestForExport(json)
                        else json.apply { if (opt("romfs") is String) put("romfs", "") }
                    val bytes = portable.toString().toByteArray()
                    entry(path, bytes.size.toLong())
                    out.write(bytes)
                } else {
                    val size = file.length()
                    if (dest != null) {
                        check(valid(path)) { "不支持的数据包路径" }
                        queue.enqueue(file, dest.takeUnless { it == file }, size) { hash ->
                            entry(path, size)
                            out.write(hash)
                            complete(size)
                        }
                    } else {
                        entry(path, size)
                        file.inputStream().use { input ->
                            stream(input, out, size)
                            check(input.read() == -1) { "导出期间文件已变化" }
                        }
                    }
                }
            }
            put(pack.pack, "pack")
            put(rom, "pack/RomFS")
            val aoc = File(SxDirect.folder(pack) ?: directory?.takeIf { rom.parentFile == it } ?: pack.pack, "aoc")
            if (aoc.exists()) put(aoc, "pack/aoc")
            queue.drain()
            entry("runtime", -1)
            put(File(host.parentFile, "build.json"), "runtime/build.json")
            put(host, "runtime/" + host.name)
            out.writeUTF("")
          }
        }
        return hex(digest.digest())
    }

    /** job is a new, unpublished directory. Never register or load files before the receipt matches. */
    fun read(input: InputStream, job: File, directory: File? = null, fromIndex: Boolean = false,
             trusted: (String) -> Boolean): Pair<Ported, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        DataInputStream(DigestInputStream(input.buffered(buffer.size), digest)).use { src ->
          SxPayloadQueue(cancelled).use { queue ->
            require(!fromIndex || directory != null)
            check(src.readUTF() == (if (fromIndex) LINKED_MAGIC else magic)) { "请选择 Horizon 的 .hznx 或直读目录内的 .hzdir 文件" }
            val id = src.readUTF()
            check(id.matches(Regex("[0-9a-f]{16}"))) { "游戏编号不正确" }
            val pack = File(job, "ports/$id-data")
            val runtime = File(job, "runtimes/$id")
            check(pack.parentFile!!.mkdir() && runtime.parentFile!!.mkdir())
            var count = 0
            var remaining = (job.usableSpace - 64L * 1024 * 1024).coerceAtLeast(0)
            var free = directory?.usableSpace ?: 0L
            var romSeen = false
            while (true) {
                val path = src.readUTF()
                if (path.isEmpty()) break
                check(++count <= MAX_ENTRIES && valid(path)) { "数据包内路径无效" }
                val root = if (path.substringBefore('/') == "pack") pack else runtime
                val data = payload(directory, path)
                val target = data ?: if ('/' in path) File(root, path.substringAfter('/')) else root
                val size = src.readLong()
                if (path == "pack/RomFS" && size == -1L) romSeen = true
                if (data != null && fromIndex) {
                    if (size == -1L) check(data.isDirectory && data.canRead()) { "直读目录不完整" }
                    else {
                        check(size >= 0 && data.isFile && data.length() == size) { "直读文件缺失或长度变化" }
                        val expected = ByteArray(32).also { src.readFully(it) }
                        queue.enqueue(data, null, size) { hash ->
                            check(hash.contentEquals(expected)) { "直读游戏内容校验失败" }
                            complete(size)
                        }
                    }
                    continue
                }
                if (size == -1L) {
                    check(target.mkdir()) { "无法创建目录或目录重复" }
                } else {
                    check(size in 0..(if (data != null) free else remaining)) { "设备可用空间不足或备份长度异常" }
                    if (path in setOf("pack/env.txt", "pack/nx2a-data.json", "runtime/build.json"))
                        check(size <= MAX_META) { "数据包清单过大" }
                    check(target.createNewFile()) { "文件重复" }
                    target.outputStream().use { stream(src, it, size) }
                    if (data == null) remaining -= size else free -= size
                }
            }
            queue.drain()
            check(src.read() == -1) { "数据包尾部异常" }
            val hash = hex(digest.digest())
            check(trusted(hash)) { "备份校验失败。换机或重装后，请填入导出时单独保存的恢复码" }
            check(romSeen && File(directory ?: pack, "RomFS").isDirectory &&
                PortablePack.readManifest(pack)?.optString("title_id").equals(id, true)) { "游戏资源不完整" }
            val env = File(pack, PortablePack.ENV)
            if (env.isFile) env.writeText(PortablePack.envForFolder(env.readText(), pack))
            val result = SxLibrary.resultPack(job, pack.path) ?: error("数据包不可用")
            check(result.romfsAt.isEmpty() && result.runnable && !result.hostDeclared) { "当前环境无法运行此备份" }
            return (if (directory == null) result else result.copy(romfsAt = File(directory, "RomFS").path)) to hash
          }
        }
    }

    companion object {
        const val CODE_LENGTH = 32
        const val LINKED_MAGIC = "Horizon/nx2Arm/folder/1"
        const val MAX_ENTRIES = 1_000_000
        private const val MAX_META = 4L * 1024 * 1024
        fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
        fun valid(path: String): Boolean {
            if (path.length !in 1..4096 || '\\' in path || '\u0000' in path) return false
            if (path == "runtime" || path == "runtime/build.json" ||
                path == "runtime/libdmhost.so" || path == "runtime/libdmplay.so") return true
            val parts = path.split('/')
            return parts.size <= 130 && parts.first() == "pack" &&
                parts.none { it.isEmpty() || it == "." || it == ".." } &&
                parts.getOrNull(1) != PortablePack.SAVES && !path.endsWith(".keys", true)
        }
    }
}
