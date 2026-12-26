package org.projecthorizon.sx

import android.content.Context
import com.nx.android.data.SaveBackup
import com.nx.android.domain.PortablePack
import com.nx.android.domain.Ported
import org.json.JSONObject
import java.io.File
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.Files
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

internal object SxRemoval {
    private val names = listOf("settings.txt", "drivers.txt", SxPresentation.FILE)
    private fun settings(scope: File, port: Ported): File {
        val variant = if (port.edge) "edge" else "base"
        return File(scope, "retained-settings/" + port.titleId.uppercase() + "-$variant.json")
    }

    fun applySettings(scope: File, port: Ported) {
        val file = settings(scope, port)
        if (!file.isFile) return
        val saved = JSONObject(file.readText())
        for (name in names) if (saved.has(name)) SxDirect.atomicText(File(port.pack, name), saved.getString(name))
    }

    private fun retain(scope: File, port: Ported) {
        val saved = JSONObject()
        for (name in names) {
            val file = File(port.pack, name)
            if (file.isFile) {
                check(file.canonicalFile == file && file.length() <= 4L * 1024 * 1024) { "配置文件异常，未删除游戏" }
                saved.put(name, file.readText())
            }
        }
        if (saved.length() == 0) return
        val target = settings(scope, port)
        target.parentFile!!.mkdirs()
        SxDirect.atomicText(target, saved.toString())
    }

    fun customSave(port: Ported): Boolean {
        val env = File(port.pack, PortablePack.ENV)
        return env.isFile && env.useLines { rows -> rows.any { it.trimStart().startsWith("DM_SAVE=") } }
    }

    // A selected folder may also contain unrelated files. Never recursively remove public storage.
    private fun deleteDirect(port: Ported, folder: File, report: (String) -> Unit) {
        check(folder.canonicalFile == folder && folder.isDirectory && folder.canWrite()) { "固定目录不可写，请检查授权" }
        report("核对固定目录清单")
        val paths = ArrayList<String>()
        val dirs = ArrayList<File>()
        SxCompact.inspect(port) { name, size ->
            if (size < 0) dirs.add(File(folder, name)) else paths.add(name)
        }
        check(dirs.contains(File(folder, "RomFS"))) { "直读清单不完整" }
        for ((i, name) in paths.withIndex()) {
            if (i % 1024 == 0) report("删除直读文件 · $i / " + paths.size)
            val file = File(folder, name)
            check(file.canonicalFile == file && !file.isDirectory) { "直读文件路径已变化，已停止删除" }
            Files.deleteIfExists(file.toPath())
        }
        fun removeEmpty(dir: File) {
            check(dir.canonicalFile == dir)
            try {
                if (dir.isDirectory) Files.deleteIfExists(dir.toPath())
            } catch (_: DirectoryNotEmptyException) {
                // Files outside the verified manifest belong to the user.
            }
        }
        for (dir in dirs.asReversed()) removeEmpty(dir)
        Files.delete(File(folder, SxDirect.INDEX).toPath())
        finishFolder(folder)
    }

    // MediaProvider can write the folder path into the initially empty .nomedia marker.
    fun finishFolder(folder: File) {
        check(folder.canonicalFile == folder)
        val marker = File(folder, ".nomedia")
        if (folder.list()?.singleOrNull() == marker.name && marker.isFile && marker.canonicalFile == marker &&
            (marker.length() == 0L || (marker.length() == folder.path.toByteArray().size.toLong() &&
                marker.readText() == folder.path))) {
            Files.delete(marker.toPath())
        }
        if (folder.list()?.isEmpty() == true) Files.delete(folder.toPath())
    }

    @OptIn(ExperimentalPathApi::class)
    fun remove(context: Context, port: Ported, keepSave: Boolean, keepSettings: Boolean,
               removeFiles: Boolean, report: (String) -> Unit): String {
        val scope = SxGuest.scope(context)
        val job = SxDirect.job(port)
        val folder = SxDirect.folder(port)
        val all = SxLibrary.packs(context)
        check(job.parentFile == File(scope, "jobs") && job.canonicalFile == job &&
            all.any { it.pack == port.pack && it.titleId == port.titleId }) { "游戏已变化，请刷新后再试" }
        val others = all.filterNot { it.pack == port.pack }
        val shared = others.any { it.titleId.equals(port.titleId, true) }
        val clearSave = !keepSave && !shared && !customSave(port)
        if (removeFiles) {
            check(folder != null && SxDirect.hasAccess(context)) { "请先授权固定目录" }
            check(others.none { SxDirect.folder(it)?.canonicalFile == folder }) { "其他游戏正在使用这个直读目录" }
        }
        if (clearSave) SxSaveStore(scope, port.titleId).recover()
        if (keepSettings) retain(scope, port)
        val exports = File(port.pack, PortablePack.SAVES)
        if (exports.isDirectory && exports.list()?.isEmpty() != true) {
            check(exports.canonicalFile == exports)
            val target = File(scope, "save-exports/" + port.titleId.uppercase() + "/" + job.name)
            target.parentFile!!.mkdirs()
            Files.move(exports.toPath(), target.toPath())
        }
        if (removeFiles) deleteDirect(port, requireNotNull(folder), report)
        report("正在清理应用内游戏文件")
        job.toPath().deleteRecursively()
        if (!keepSettings && others.none { it.titleId.equals(port.titleId, true) && it.edge == port.edge })
            Files.deleteIfExists(settings(scope, port).toPath())
        if (clearSave) {
            for (slot in listOf(SaveBackup.liveDir(scope, port.titleId), SaveBackup.deviceDir(scope, port.titleId))) {
                check(slot.canonicalFile == slot)
                slot.toPath().deleteRecursively()
            }
        }
        SxTransfer.forget(context, port)
        return listOfNotNull("已删除「" + port.name + "」",
            if (folder != null && !removeFiles) "直读目录已保留" else null,
            if (clearSave) "已删除本地存档" else if (shared) "已保留共享存档" else "已保留存档",
            if (keepSettings) "已保留配置" else "已移除本副本配置").joinToString(" · ")
    }
}
