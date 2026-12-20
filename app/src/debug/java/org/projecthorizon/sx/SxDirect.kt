package org.projecthorizon.sx

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import com.nx.android.domain.PortablePack
import com.nx.android.domain.Ported
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal object SxDirect {
    const val INDEX = "Horizon.hzdir"
    private const val LINK = "direct.json"

    fun hasAccess(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 30)
        Environment.isExternalStorageManager()
    else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun local(uri: Uri, tree: Boolean): File {
        require(uri.scheme == "content" && uri.authority == "com.android.externalstorage.documents") {
            "目录直读只支持本机存储或 SD 卡，请从系统文件管理器的存储设备下选择"
        }
        val id = if (tree) DocumentsContract.getTreeDocumentId(uri) else DocumentsContract.getDocumentId(uri)
        val volume = id.substringBefore(':')
        val base = when {
            volume.equals("primary", true) -> Environment.getExternalStorageDirectory()
            volume.matches(Regex("[0-9a-fA-F]{4}-[0-9a-fA-F]{4}")) -> File("/storage", volume)
            else -> error("请选择手机存储或可移动 SD 卡上的文件夹")
        }.canonicalFile
        val relative = id.substringAfter(':', "")
        require(relative.split('/').none { it.isBlank() || it == "." || it == ".." } &&
            relative.none { it.isISOControl() || it == '\\' } && !relative.startsWith("Android/", true)) {
            "请在文档或游戏目录里新建专用文件夹"
        }
        val resolved = File(base, relative)
        check(resolved == resolved.canonicalFile && resolved.toPath().startsWith(base.toPath())) { "目录路径异常" }
        return resolved
    }

    fun create(root: File, label: String): File {
        check(root.isDirectory && root.canonicalFile == root && root.canRead() && root.canWrite()) {
            "固定目录无法读写，请检查存储权限和 SD 卡"
        }
        val title = PortablePack.folderName(label).filterNot(Char::isISOControl).take(40)
        val target = File(root, title + "-" + UUID.randomUUID().toString().take(10))
        check(target.path.toByteArray().size < 400 && target.canonicalFile == target) { "目录路径过长或无效" }
        check(target.mkdir()) { "无法新建游戏目录，请检查可用空间和权限" }
        // Keep Android's media scanner out of large game trees while they are populated.
        try {
            File(target, ".nomedia").createNewFile()
        } catch (e: java.io.IOException) {
            target.delete()
            throw e
        }
        return target
    }

    fun job(port: Ported) = port.pack.parentFile!!.parentFile!!
    private fun record(port: Ported): JSONObject? {
        val file = File(job(port), LINK)
        return if (file.isFile) JSONObject(file.readText()) else null
    }

    fun folder(port: Ported): File? = record(port)?.let { File(it.getString("path")) }
    fun hash(port: Ported) = record(port)?.getString("sha256")
    fun undoBinding(port: Ported) = Files.deleteIfExists(File(job(port), LINK).toPath())

    fun readable(port: Ported): Boolean {
        val info = record(port) ?: return false
        val dir = File(info.getString("path"))
        val rom = File(dir, "RomFS")
        val index = File(dir, INDEX)
        if (dir.canonicalFile != dir || rom.canonicalFile != rom || rom.path != port.romfsAt ||
            !rom.isDirectory || !rom.canRead() || !index.isFile || !index.canRead() ||
            index.length() != info.getLong("size")) return false
        if (info.getBoolean("dlc")) {
            val aoc = File(dir, "aoc")
            if (aoc.canonicalFile != aoc || !aoc.isDirectory || !aoc.canRead()) return false
        }
        val sample = info.optString("sample")
        if (sample.isEmpty()) return true
        val file = File(dir, sample)
        return file == file.canonicalFile && file.isFile && file.canRead() && file.length() == info.getLong("bytes")
    }

    fun bind(port: Ported, dir: File, hash: String) {
        val index = File(dir, INDEX)
        check(index.isFile && index.canRead() && index.canonicalFile == index)
        val rom = File(dir, "RomFS")
        check(rom.isDirectory && rom.canRead() && rom.canonicalFile == rom)
        val info = JSONObject().put("path", dir.path).put("sha256", hash)
            .put("size", index.length()).put("dlc", File(dir, "aoc").isDirectory)
        rom.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.firstOrNull { it.isFile }?.let {
            info.put("sample", it.relativeTo(dir).path).put("bytes", it.length())
        }
        atomicText(File(job(port), LINK), info.toString())
    }

    // nx2Arm reads env.txt after applying the JNI defaults. Override only the two data paths.
    fun prepare(port: Ported) {
        val info = record(port) ?: return
        check(readable(port)) { "固定目录不可用，请重新连接存储设备或授权" }
        val dir = File(info.getString("path"))
        val env = File(port.pack, PortablePack.ENV)
        val old = if (env.isFile) env.readText() else ""
        val rows = old.lineSequence().filterNot {
            it.substringBefore('=').trim() in setOf("DM_ROMFS", "DM_AOC_DIR")
        }.joinToString("\n").trimEnd('\n')
        val next = buildString {
            if (rows.isNotEmpty()) appendLine(rows)
            appendLine("DM_ROMFS=" + File(dir, "RomFS").path)
            if (info.getBoolean("dlc")) appendLine("DM_AOC_DIR=" + File(dir, "aoc").path)
        }
        if (next != old) atomicText(env, next)
    }

    fun atomicText(file: File, value: String) {
        val temp = File.createTempFile("direct-", ".tmp", file.parentFile)
        try {
            temp.outputStream().use { it.write(value.toByteArray()); it.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp.toPath())
        }
    }
}
