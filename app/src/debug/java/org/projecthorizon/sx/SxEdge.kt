package org.projecthorizon.sx

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

internal object SxEdge {
    // The signed APK supplies the archive. Keep it under this job's disposable input folder.
    fun unpack(source: InputStream, inputs: File): File {
        val configs = File(inputs, "configs")
        val edge = File(configs, "edge")
        check(edge.mkdirs()) { "无法创建 Edge 工作目录" }
        ZipInputStream(source).use { zip ->
            check(zip.nextEntry?.name == "manifest.json") { "缺少 Edge 清单" }
            val manifest = zip.readBytes()
            val config = JSONObject(String(manifest, Charsets.UTF_8))
            check(config.getString("schema") == "nx2a.config.v2" && config.getString("title") == "edge" &&
                config.getString("base_code_version") == "0.5.0@cedaee93") { "Edge 与内置基础版不匹配" }
            val files = config.getJSONObject("files")
            val remaining = files.keys().asSequence().toMutableSet()
            check(remaining.isNotEmpty()) { "Edge 清单为空" }
            val sha = MessageDigest.getInstance("SHA-256")
            while (true) {
                val path = zip.nextEntry?.name ?: break
                val dest = File(edge, path)
                check(remaining.remove(path) && dest.canonicalFile == dest &&
                    (path.startsWith("overlay/nxnative/") || path.startsWith("overlay/porter/"))) { "无效的 Edge 文件" }
                val data = zip.readBytes()
                val digest = java.math.BigInteger(1, sha.digest(data)).toString(16).padStart(64, '0')
                check(digest == files.getString(path)) { "Edge 文件校验失败，无法开始转换" }
                dest.parentFile!!.mkdirs()
                dest.writeBytes(data)
            }
            check(remaining.isEmpty()) { "Edge 文件不完整" }
            File(edge, "manifest.json").writeBytes(manifest)
        }
        return configs
    }
}
