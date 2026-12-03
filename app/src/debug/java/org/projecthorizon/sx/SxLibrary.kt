package org.projecthorizon.sx

import android.content.Context
import com.nx.android.data.library.LibraryFileScanner
import com.nx.android.domain.Ported
import java.io.File

object SxLibrary {
    private val TITLE_ID = Regex("[0-9A-Fa-f]{16}")
    private val JOB_ID = Regex("[0-9a-f-]{36}")

    fun packs(context: Context): List<Ported> {
        val jobs = File(SxGuest.scope(context), "jobs")
        return jobs.listFiles().orEmpty().filter {
            JOB_ID.matches(it.name) && it.canonicalFile.parentFile == jobs && File(it, "completed").isFile
        }.mapNotNull { job ->
            val result = runCatching { File(job, "completed").readText() }.getOrNull()
            result?.let { resultPack(job, it) }
        }
            .sortedWith(compareBy({ it.name.lowercase() }, { it.pack.name }))
    }

    fun resultPack(job: File, path: String): Ported? = runCatching {
        val dir = File(job, "ports").canonicalFile
        val pack = File(path).canonicalFile
        if (!pack.isDirectory || !pack.name.endsWith("-data") || pack.parentFile != dir) return null
        LibraryFileScanner.portFromPack(pack, File(job, "runtimes"))
    }.getOrNull()

    fun resolve(context: Context, path: String, titleId: String): Ported? {
        if (!TITLE_ID.matches(titleId)) return null
        return packs(context).firstOrNull {
            it.pack.canonicalPath == path && it.titleId.equals(titleId, ignoreCase = true)
        }
    }

    fun host(context: Context, pack: Ported): File? = runCatching {
        if (!TITLE_ID.matches(pack.titleId) || pack.hostDeclared || !pack.runnable) return null
        val job = pack.pack.canonicalFile.parentFile?.parentFile ?: return null
        if (job.parentFile != File(SxGuest.scope(context), "jobs") || !JOB_ID.matches(job.name)) return null
        val runtimes = File(job, "runtimes").canonicalFile
        val runtime = File(runtimes, pack.titleId.lowercase()).canonicalFile
        if (runtime.parentFile != runtimes || runtimes.parentFile != job) return null
        val marker = pack.marker ?: return null
        if (pack.romfsAt.isNotEmpty() && !File(pack.romfsAt).canonicalFile.toPath()
                .startsWith(File(job, "work").canonicalFile.toPath())) return null
        val host = File(runtime, marker.hostName)
        if (host.canonicalFile != host || !host.isFile) return null
        host.takeIf { SxHostElf.matchesDevice(it) }
    }.getOrNull()
}
