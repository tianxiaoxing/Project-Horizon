package com.droiddeck.launcher.update

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeParseException

internal object HorizonReleases {
    private const val REPO = "tianxiaoxing/Project-Horizon"
    const val PAGE = "https://github.com/$REPO/releases"
    const val API = "https://api.github.com/repos/$REPO/releases?per_page=30"
    private val versionTag = Regex("v(\\d+\\.\\d+\\.\\d+\\.([1-9]\\d*))(?:-(preview|recovery))?")
    private val digestPattern = Regex("[0-9a-f]{64}")

    fun parse(items: JSONArray, packageName: String, signer: String, checkedAt: Long): AppUpdates.Catalog {
        var stable: AppUpdates.Release? = null
        var preview: AppUpdates.Release? = null
        var recovery: AppUpdates.Release? = null
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            if (item.optBoolean("draft")) continue
            val tag = item.optString("tag_name")
            val version = versionTag.matchEntire(tag) ?: continue
            val number = version.groupValues[1]
            val code = version.groupValues[2].toIntOrNull() ?: continue
            val channel = version.groupValues[3]
            val release = AppUpdates.Release(
                tag, item.optString("name"), item.optString("body"), "", 0,
                number, code, publishedAt(item.optString("published_at")), "$PAGE/tag/$tag",
                apk(item, tag, number, code, packageName, signer),
            )
            when {
                channel == "recovery" -> if (code > (recovery?.versionCode ?: 0)) recovery = release
                channel == "preview" || item.optBoolean("prerelease") -> if (code > (preview?.versionCode ?: 0)) preview = release
                else -> if (code > (stable?.versionCode ?: 0)) stable = release
            }
        }
        return AppUpdates.Catalog(stable, preview, emptyList(), checkedAt, recovery = recovery)
    }

    private fun apk(item: JSONObject, tag: String, version: String, code: Int, packageName: String, signer: String): AppUpdates.Apk? {
        if (!digestPattern.matches(signer)) return null
        val name = "Project-Horizon-$version-arm64.apk"
        val url = "$PAGE/download/$tag/$name"
        val assets = item.optJSONArray("assets") ?: return null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            if (asset.optString("name") != name || asset.optString("browser_download_url") != url ||
                asset.optString("state") != "uploaded"
            ) continue
            val size = asset.optLong("size")
            val digest = asset.optString("digest").removePrefix("sha256:").lowercase()
            if (size > 0 && digestPattern.matches(digest)) return AppUpdates.Apk(name, url, size, digest, packageName, code, signer)
        }
        return null
    }

    private fun publishedAt(raw: String): Long = try {
        Instant.parse(raw).toEpochMilli()
    } catch (_: DateTimeParseException) {
        0L
    }
}
