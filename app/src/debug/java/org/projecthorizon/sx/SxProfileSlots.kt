package org.projecthorizon.sx

import android.util.Log
import java.io.File
import java.io.IOException
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import org.json.JSONException
import org.json.JSONObject

internal class SxProfileSlots(home: File) {
    private val root = home.canonicalFile
    private val current = File(root, "profiles")
    private val previous = File(root, "profiles-previous")
    private val switching = File(root, ".profiles-switching")

    companion object {
        private val lock = Any()
    }

    fun recover() = synchronized(lock) { finishSwitch() }

    data class Status(val count: Int, val sha256: String?, val hasPrevious: Boolean)

    fun read(): Status = synchronized(lock) {
        finishSwitch()
        val receipt = File(current, "manifest.json")
        val data = if (!receipt.isFile) null else try {
            JSONObject(receipt.readText())
        } catch (e: JSONException) {
            Log.w("SxProfileSlots", "Invalid installed profile receipt", e)
            null
        }
        Status(data?.optInt("count")?.coerceAtLeast(0) ?: 0,
            data?.optString("sha256"), previous.isDirectory)
    }

    fun usesDigest(sha256: String): Boolean = read().sha256 == sha256

    fun install(candidate: File) = synchronized(lock) {
        finishSwitch()
        check(candidate.isDirectory && File(candidate, "manifest.json").isFile) { "兼容配置 ZIP 没有生成有效的导入记录" }
        if (!current.isDirectory && !current.mkdirs()) throw IOException("无法准备兼容配置目录")
        switchTo(candidate)
    }

    fun restore() = synchronized(lock) {
        finishSwitch()
        check(previous.isDirectory) { "没有可恢复的上一份兼容配置" }
        switchTo(previous)
    }

    private fun switchTo(candidate: File) {
        move(current, switching)
        try {
            move(candidate, current)
        } finally {
            finishSwitch()
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun finishSwitch() {
        if (!switching.isDirectory) return
        if (current.isDirectory) {
            previous.toPath().deleteRecursively()
            move(switching, previous)
        } else {
            move(switching, current)
        }
    }

    private fun move(from: File, to: File) {
        if (to.exists() || !from.renameTo(to)) throw IOException("无法切换兼容配置目录")
    }
}
