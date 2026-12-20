package org.projecthorizon.sx

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import com.nx.android.domain.PortablePack
import com.nx.android.domain.Ported
import org.json.JSONObject
import org.projecthorizon.library.GameStore
import org.projecthorizon.library.HnrRuntime
import java.io.File
import java.util.UUID
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

internal class SxTransfer(
    private val context: Context,
    private val cancelled: () -> Boolean,
    private val report: (String) -> Unit,
) {
    data class Source(val uri: Uri, val name: String, val hash: String)
    data class Receipt(val uri: Uri, val name: String, val hash: String, val source: Source?, val pack: String, val id: String) {
        val code get() = hash.take(SxArchive.CODE_LENGTH)
        val direct get() = uri.scheme == "file"
    }

    private val resolver = context.contentResolver
    private val prefs = preferences(context)

    private fun archive(label: String): SxArchive {
        var last = -1L
        report(label)
        return SxArchive { bytes ->
            check(!cancelled()) { "任务已取消" }
            val mb = bytes / 1048576
            if (mb / 64 > last) {
                last = mb / 64
                report("$label · $mb MB")
            }
        }
    }

    private fun open(uri: Uri) = requireNotNull(resolver.openInputStream(uri)) { "无法读取文件，请检查目录授权" }

    private fun unbound(uri: Uri): Boolean {
        GameStore.load(context)
        return GameStore.readable && GameStore.records.none { HnrRuntime.uses(it, uri) }
    }

    private fun canDelete(source: Source): Boolean {
        val uri = source.uri
        if (uri.authority != "com.android.externalstorage.documents" ||
            !DocumentsContract.isDocumentUri(context, uri) || !source.name.endsWith(".xci", true) ||
            !unbound(uri)) return false
        return resolver.query(uri, arrayOf(Document.COLUMN_FLAGS, Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            it.moveToFirst() && it.getInt(0) and Document.FLAG_SUPPORTS_DELETE != 0 && it.getString(1) == source.name
        } == true
    }

    fun export(port: Ported): Receipt {
        val host = SxLibrary.host(context, port) ?: error("运行文件不完整，无法导出")
        val tree = directory(context) ?: error("请先设置游戏备份目录")
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val name = PortablePack.folderName(port.name).take(42) + "-" + port.titleId +
            (if (port.edge) "-Edge" else "-Base") + ".hznx"
        val uri = DocumentsContract.createDocument(resolver, root, "application/octet-stream", name)
            ?: error("无法在指定目录创建文件，请重新选择目录")
        val hash = try {
            val writer = archive("正在导出")
            val digest = writer.write(port, host, requireNotNull(resolver.openOutputStream(uri, "w")) { "无法写入备份" })
            check(archive("正在回读验证").fingerprint(open(uri)) == digest) { "备份写入不完整" }
            digest
        } catch (e: Exception) {
            try {
                if (!DocumentsContract.deleteDocument(resolver, uri)) Log.w("Horizon", "Partial backup remains")
            } catch (cleanup: Exception) {
                Log.w("Horizon", "Cannot remove incomplete backup", cleanup)
            }
            throw e
        }
        return remember(port, uri, HnrRuntime.name(context, uri), hash)
    }

    private fun remember(port: Ported, uri: Uri, display: String, hash: String): Receipt {
        val saved = JSONObject().put("uri", uri.toString()).put("name", display).put("hash", hash)
        val edit = prefs.edit().putBoolean(hash, true)
        if (uri.scheme != "file") edit.putString("latest:" + port.pack.path, saved.toString())
        check(edit.commit()) {
            "备份已写入，但无法保存校验记录。请重新导出"
        }
        val sourceFile = File(port.pack.parentFile!!.parentFile, "xci.json")
        val eligible = try {
            if (sourceFile.isFile) JSONObject(sourceFile.readText()).let {
                Source(Uri.parse(it.getString("uri")), it.getString("name"), it.getString("hash")).takeIf(::canDelete)
            } else null
        } catch (e: Exception) {
            Log.w("Horizon", "Cannot confirm source, keeping it", e)
            null
        }
        return Receipt(uri, display, hash, eligible, port.pack.path, port.titleId)
    }

    private fun directRoot(): File {
        check(SxDirect.hasAccess(context)) { "需要在系统设置中允许文件访问，原游戏未移动" }
        return SxDirect.local(requireNotNull(directory(context)) { "请先选择固定目录" }, true)
    }

    private fun verifyFolder(dir: File, hash: String) {
        val scratch = File(SxGuest.scope(context), "verify-" + UUID.randomUUID())
        check(scratch.mkdir())
        try {
            val index = File(dir, SxDirect.INDEX)
            check(index.canonicalFile == index)
            val (port, _) = archive("回读直读目录").read(index.inputStream(), scratch, dir, fromIndex = true) { it == hash }
            val host = File(scratch, "runtimes/" + port.titleId.lowercase() + "/" + requireNotNull(port.marker).hostName)
            check(SxHostElf.matchesDevice(host)) { "运行库验证失败" }
        } finally {
            if (!scratch.deleteRecursively()) Log.w("Horizon", "Could not remove verification files")
        }
    }

    private fun createIndex(port: Ported, host: File, dir: File): String {
        val index = File(dir, SxDirect.INDEX)
        check(index.createNewFile()) { "目录已存在，未覆盖" }
        val hash = archive("写入固定目录").write(port, host, index.outputStream(), dir)
        verifyFolder(dir, hash)
        check(!cancelled()) { "已取消迁移" }
        return hash
    }

    @OptIn(ExperimentalPathApi::class)
    private fun removeStaging(dir: File) {
        try {
            if (dir.canonicalFile == dir) dir.toPath().deleteRecursively()
        } catch (e: java.io.IOException) {
            Log.w("Horizon", "Could not remove unfinished transfer", e)
        }
    }

    fun move(port: Ported): Receipt {
        check(direct(context)) { "请先启用固定目录直读" }
        check(SxDirect.folder(port) == null) { "游戏已在固定目录运行" }
        val host = SxLibrary.host(context, port) ?: error("运行文件不完整，取消移动")
        val dir = SxDirect.create(directRoot(), port.name + "-" + port.titleId)
        var committed = false
        try {
            val hash = createIndex(port, host, dir)
            val index = File(dir, SxDirect.INDEX)
            val receipt = remember(port, Uri.fromFile(index), dir.name, hash)
            SxDirect.bind(port, dir, hash)
            try {
                val linked = SxLibrary.resolve(context, port.pack.path, port.titleId)
                check(linked != null && SxLibrary.host(context, linked) == host) { "目录未就绪，原数据仍在" }
                check(!cancelled()) { "已取消迁移" }
                SxDirect.prepare(linked)
                committed = true
            } finally {
                if (!committed) SxDirect.undoBinding(port)
            }
            // Only remove this completed job's disposable build tree and the two verified payloads.
            val job = SxDirect.job(port)
            for (file in listOf(File(job, "work"), File(port.pack, "RomFS"), File(port.pack, "aoc"))) {
                if (file.exists()) {
                    check(file.canonicalFile == file && file.toPath().startsWith(job.toPath())) { "路径异常，未清理原数据" }
                    removeStaging(file)
                    check(!file.exists()) { "已切换直读，部分内部缓存未能释放" }
                }
            }
            return receipt
        } finally {
            if (!committed) removeStaging(dir)
        }
    }

    fun deleteOriginal(receipt: Receipt) {
        val source = requireNotNull(receipt.source)
        check(prefs.getBoolean(receipt.hash, false) && canDelete(source)) { "原文件受保护或已变化，已保留" }
        if (receipt.direct) {
            verifyFolder(File(requireNotNull(receipt.uri.path)).parentFile!!, receipt.hash)
        } else check(archive("重新验证备份").fingerprint(open(receipt.uri)) == receipt.hash) { "备份已变化，已保留原文件" }
        check(archive("核对原始 XCI").fingerprint(open(source.uri)) == source.hash) { "原文件内容已变化，已保留" }
        val pack = SxLibrary.resolve(context, receipt.pack, receipt.id)
        check(pack != null && SxLibrary.host(context, pack) != null && canDelete(source) && !cancelled()) {
            "无法确认游戏或原文件状态，已保留"
        }
        check(DocumentsContract.deleteDocument(resolver, source.uri)) { "系统未允许删除原文件" }
    }

    fun restore(uri: Uri, code: String, fromIndex: Boolean = false): String {
        require(uri.scheme == "content")
        val index = if (fromIndex) {
            check(SxDirect.hasAccess(context)) { "请先开启目录直读所需的文件访问权限" }
            SxDirect.local(uri, false).also {
                check(it.name == SxDirect.INDEX && it.isFile) { "请选择游戏目录内的 Horizon.hzdir" }
            }
        } else null
        val jobs = File(SxGuest.scope(context), "jobs")
        check(jobs.canonicalFile == jobs && (jobs.isDirectory || jobs.mkdir()))
        val job = File(jobs, UUID.randomUUID().toString())
        check(job.mkdir())
        var registered = false
        var created: File? = null
        try {
            if (!fromIndex && direct(context)) {
                val name = HnrRuntime.name(context, uri).substringBeforeLast('.')
                created = SxDirect.create(directRoot(), name)
            }
            val dir = index?.parentFile ?: created
            val (port, hash) = archive(if (fromIndex) "校验直读目录" else "正在恢复")
                .read(index?.inputStream() ?: open(uri), job, dir, fromIndex) { digest ->
                trusted(digest, prefs.getBoolean(digest, false), code)
            }
            // DLC and patches can differ despite identical title, display version and profile.
            val existing = SxLibrary.packs(context).firstOrNull {
                it.titleId.equals(port.titleId, true) && SxLibrary.host(context, it) != null &&
                    (prefs.getString("restored:" + it.pack.path, null) == hash ||
                        SxDirect.hash(it) == hash || latest(context, it)?.hash == hash)
            }
            if (existing != null && dir != null && SxDirect.folder(existing) == null) {
                return "已有应用内副本，请在游戏卡片选择「移到固定目录」"
            }
            if (existing != null) return "已有相同备份的可用游戏，无需重复恢复 · " + existing.name
            if (dir != null) {
                val directHash = if (fromIndex) hash else {
                    val runtime = File(job, "runtimes/" + port.titleId.lowercase())
                    val binary = File(runtime, requireNotNull(port.marker).hostName)
                    check(SxHostElf.matchesDevice(binary)) { "运行库与本机不兼容" }
                    createIndex(port, binary, dir)
                }
                SxDirect.bind(port, dir, directHash)
                SxDirect.prepare(port)
                remember(port, Uri.fromFile(File(dir, SxDirect.INDEX)), dir.name, directHash)
            }
            val host = SxLibrary.host(context, port) ?: error("运行库与本机或当前 nx2Arm 不兼容")
            check(host.canRead() && host.setReadOnly()) { "无法保护运行库" }
            check(!cancelled()) { "恢复已取消" }
            check(prefs.edit().putBoolean(hash, true).putString("restored:" + port.pack.path, hash).commit()) {
                "无法保存校验记录"
            }
            val marker = File(job, "completed.pending").apply { writeText(port.pack.canonicalPath) }
            check(marker.renameTo(File(job, "completed"))) { "未能登记游戏" }
            registered = true
            return "已恢复 " + port.name + if (dir == null) " · 可从游戏库启动" else " · 从固定目录运行"
        } finally {
            if (!registered) created?.let(::removeStaging)
            if (!registered && !job.deleteRecursively()) Log.w("Horizon", "Incomplete restore remains in private jobs")
        }
    }

    companion object {
        private fun preferences(context: Context) = context.getSharedPreferences("horizon.nx.backups", Context.MODE_PRIVATE)
        fun directory(context: Context) = preferences(context).getString("tree", null)?.let(Uri::parse)
        fun direct(context: Context) = directory(context) != null && preferences(context).getBoolean("direct", false)
        fun directReceipt(port: Ported): Receipt? {
            val dir = SxDirect.folder(port) ?: return null
            return Receipt(Uri.fromFile(File(dir, SxDirect.INDEX)), dir.name, requireNotNull(SxDirect.hash(port)),
                null, port.pack.path, port.titleId)
        }
        fun latest(context: Context, port: Ported): Receipt? {
            val prefs = preferences(context)
            val text = prefs.getString("latest:" + port.pack.path, null) ?: return null
            return try {
                val data = JSONObject(text)
                val hash = data.getString("hash")
                if (!prefs.getBoolean(hash, false)) return null
                Receipt(Uri.parse(data.getString("uri")), data.getString("name"), hash, null, port.pack.path, port.titleId)
            } catch (e: org.json.JSONException) {
                Log.w("Horizon", "Invalid backup receipt", e)
                null
            }
        }
        fun select(context: Context, uri: Uri?, direct: Boolean = false) {
            if (uri != null) context.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            preferences(context).edit().putString("tree", uri?.toString()).putBoolean("direct", direct).apply()
        }
        fun trusted(hash: String, local: Boolean, code: String) =
            if (code.isBlank()) local else code.length == SxArchive.CODE_LENGTH && hash.startsWith(code, ignoreCase = true)
    }
}
