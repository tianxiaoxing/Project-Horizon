package com.droiddeck.launcher.update

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.R
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.session.OfflineMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.projecthorizon.library.PeanutsRuntime

internal object HorizonComponents {
    const val PEANUTS = "igawa6/peanuts-native"
    const val NX = "zFitness/nx2arm"
    const val DECK = "Droid-Deck/DroidDeck"
    const val PC = "Droid-Deck/DroidDeck-Components"
    const val DECK_BASE = "0.7.11"
    const val NX_BASE = "v0.5.0-alpha01"
    private const val PEANUTS_MIN_BUILD = 101100
    private const val DAY = 86_400_000L
    const val FIRMWARE_PR = 3484
    const val FIRMWARE_COMMIT = "6da10cf98681d29b1e1ef547d552c5220f8dd9bd"

    enum class FeatureDelivery(val label: Int) {
        LAB(R.string.horizon_component_lab),
        FULL_APK(R.string.horizon_component_full),
        ADAPT(R.string.horizon_component_adapt)
    }

    enum class Policy(val label: Int) {
        MANUAL(R.string.horizon_component_manual),
        NOTIFY(R.string.horizon_component_notify),
        AUTO(R.string.horizon_component_auto)
    }

    data class Release(val tag: String, val notes: String, val apk: AppUpdates.Apk? = null, val assets: List<String>)
    data class Feature(val title: String, val commit: String, val pr: Int?)
    data class StorePack(val name: String, val date: String, val matchesHost: Boolean, val tag: String)
    data class Result(val release: Release? = null, val error: Boolean = false, val packs: List<StorePack> = emptyList())

    var policy by mutableStateOf(Policy.AUTO)
        private set
    var results by mutableStateOf<Map<String, Result>>(emptyMap())
        private set
    var features by mutableStateOf<List<Feature>>(emptyList())
        private set
    var featureError by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set

    private fun prefs(context: Context) = context.getSharedPreferences("horizon-components", Context.MODE_PRIVATE)

    fun loadPolicy(context: Context) {
        policy = Policy.entries.firstOrNull { it.name == prefs(context).getString("policy", null) } ?: Policy.AUTO
    }

    fun setPolicy(context: Context, value: Policy) {
        policy = value
        prefs(context).edit().putString("policy", value.name).apply()
    }

    suspend fun check(context: Context, userInitiated: Boolean, all: Boolean = true) {
        if (refreshing || !userInitiated && (policy == Policy.MANUAL || OfflineMode.enabled(context))) return
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        if (!userInitiated && now - prefs.getLong("last-check", 0L) in 0 until DAY) return
        if (!userInitiated) prefs.edit().putLong("last-check", now).apply()
        refreshing = true
        try {
            val repositories = if (all) listOf(PEANUTS, NX, DECK, PC) else listOf(PEANUTS)
            for (repo in repositories) {
                val result = withContext(Dispatchers.IO) {
                    catchLookup(repo) {
                        val releases = "https://api.github.com/repos/$repo/releases"
                        if (repo == PC) {
                            Result(packs = storePacks(JSONArray(AppUpdates.get(context, "$releases?per_page=30"))))
                        } else Result(readRelease(repo, JSONObject(AppUpdates.get(context, "$releases/latest"))))
                    } ?: Result(error = true)
                }
                results = results + (repo to result)
            }
            val deck = results[DECK]?.release
            if (all && userInitiated && deck != null) {
                val found = withContext(Dispatchers.IO) { catchLookup(DECK) { discover(context, deck.tag) } }
                featureError = found == null
                if (found != null) features = found
            }
        } finally {
            refreshing = false
        }
    }

    private inline fun <T> catchLookup(repo: String, fetch: () -> T): T? = try {
        fetch()
    } catch (e: java.io.IOException) {
        Log.w("HorizonComponents", "Could not check $repo", e)
        null
    } catch (e: org.json.JSONException) {
        Log.w("HorizonComponents", "Invalid metadata for $repo", e)
        null
    }

    // Components publishes each pack independently. GitHub's latest tag is not a PC runtime version.
    internal fun storePacks(releases: JSONArray): List<StorePack> {
        val pins = mapOf("Ubisoft" to BuildConfig.PACK_UBISOFT_SHA256, "Rockstar" to BuildConfig.PACK_ROCKSTAR_SHA256,
            "Epic" to BuildConfig.PACK_EPIC_SHA256, "Xbox" to BuildConfig.PACK_XBOX_SHA256)
        val published = (0 until releases.length()).mapNotNull(releases::optJSONObject)
            .filterNot { it.optBoolean("draft") || it.optBoolean("prerelease") }
            .sortedByDescending { it.optString("published_at") }
        return pins.mapNotNull { (label, pin) ->
            val name = label.lowercase()
            val release = published.firstOrNull { it.optString("tag_name").startsWith("pack-$name-") }
                ?: return@mapNotNull null
            val tag = release.getString("tag_name")
            val assets = release.optJSONArray("assets") ?: return@mapNotNull null
            val asset = (0 until assets.length()).mapNotNull(assets::optJSONObject).singleOrNull {
                it.optString("name") == "$name.tar.zst" && it.optString("state") == "uploaded" &&
                    it.optString("browser_download_url") == "https://github.com/$PC/releases/download/$tag/$name.tar.zst"
            } ?: return@mapNotNull null
            val sha = asset.optString("digest").removePrefix("sha256:")
            if (!Regex("[a-f0-9]{64}").matches(sha) || tag != "pack-$name-" + sha.take(16)) return@mapNotNull null
            StorePack(label, release.optString("published_at").take(10), sha == pin, tag)
        }
    }

    internal fun readRelease(repo: String, json: JSONObject): Release {
        val tag = json.getString("tag_name")
        val assets = json.optJSONArray("assets") ?: JSONArray()
        val available = (0 until assets.length()).map(assets::getJSONObject)
        val apk = if (repo == PEANUTS) peanutsApk(tag, available) else null
        return Release(tag, json.optString("body"), apk, available.map { it.getString("name") })
    }

    private fun peanutsApk(tag: String, assets: List<JSONObject>): AppUpdates.Apk? {
        val version = Regex("v(\\d{1,2})\\.(\\d{1,2})\\.(\\d{1,2})(?:\\.(\\d{1,2}))?-\\d{1,2}").matchEntire(tag)
            ?: return null
        val (major, minor, patch, hotfix) = version.destructured
        // 0.2.2.1-1 is Android build 200201. The final dash suffix is packaging only.
        val code = major.toInt() * 10_000_000 + minor.toInt() * 100_000 + patch.toInt() * 100 +
            (hotfix.toIntOrNull() ?: 0)
        if (code < PEANUTS_MIN_BUILD) return null
        val name = "PeanutsNative-" + tag.substringBefore('-').removePrefix("v") + ".apk"
        val url = "https://github.com/$PEANUTS/releases/download/$tag/$name"
        val asset = assets.singleOrNull { it.optString("name") == name && it.optString("state") == "uploaded" &&
            it.optString("browser_download_url") == url } ?: return null
        val size = asset.optLong("size")
        val sha = asset.optString("digest").removePrefix("sha256:")
        if (size !in 1..512L * 1024 * 1024 || !Regex("[a-f0-9]{64}").matches(sha)) return null
        return AppUpdates.Apk(name, url, size, sha, PeanutsRuntime.PACKAGE, code, PeanutsRuntime.SIGNER)
    }

    suspend fun delivery(context: Context, feature: Feature): FeatureDelivery {
        if (feature.commit == FIRMWARE_COMMIT) return FeatureDelivery.LAB
        return withContext(Dispatchers.IO) {
            catchLookup(DECK) {
                if (!Regex("[0-9a-f]{40}").matches(feature.commit)) return@catchLookup FeatureDelivery.ADAPT
                val commit = JSONObject(AppUpdates.get(context, "https://api.github.com/repos/$DECK/commits/${feature.commit}"))
                val files = commit.getJSONArray("files")
                for (i in 0 until files.length()) {
                    val name = files.getJSONObject(i).getString("filename")
                    if (name.endsWith("AndroidManifest.xml") || name.endsWith(".gradle") || name.endsWith(".gradle.kts") ||
                        "/cpp/" in name || "/jniLibs/" in name || name.endsWith(".rs") ||
                        name.endsWith("/App.kt") || name.endsWith("/AppLanguage.kt") || name.endsWith("/lab/LabOverlay.kt")) {
                        return@catchLookup FeatureDelivery.FULL_APK
                    }
                }
                FeatureDelivery.ADAPT
            } ?: FeatureDelivery.ADAPT
        }
    }

    private fun discover(context: Context, tag: String): List<Feature> {
        if (!Regex("[0-9]+\\.[0-9]+\\.[0-9]+").matches(tag) || tag == DECK_BASE) return emptyList()
        val path = "https://api.github.com/repos/$DECK"
        val diff = JSONObject(AppUpdates.get(context, "$path/compare/$DECK_BASE...$tag?per_page=20"))
        val commits = diff.getJSONArray("commits")
        val recent = (0 until commits.length()).map { index ->
            val commit = commits.getJSONObject(index)
            val title = commit.getJSONObject("commit").getString("message").lineSequence().first()
            Feature(title, commit.getString("sha"), Regex("\\(#(\\d+)\\)$").find(title)?.groupValues?.get(1)?.toIntOrNull())
        }
        val pr = JSONObject(AppUpdates.get(context, "$path/pulls/$FIRMWARE_PR"))
        val verified = if (pr.optString("merge_commit_sha") == FIRMWARE_COMMIT && !pr.isNull("merged_at")) {
            Feature(pr.getString("title"), FIRMWARE_COMMIT, FIRMWARE_PR)
        } else null
        return (listOfNotNull(verified) + recent).distinctBy { it.commit }
    }
}
