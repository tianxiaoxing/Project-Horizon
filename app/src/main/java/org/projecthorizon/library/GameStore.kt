package org.projecthorizon.library

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal object GameStore {
    private const val FILE = "horizon-game-library"
    private const val KEY = "games-v1"
    var records by mutableStateOf<List<Game>>(emptyList())
        private set
    var readable by mutableStateOf(true)
        private set
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) ?: return
        try {
            val array = JSONArray(saved)
            records = List(array.length()) { readGame(array.getJSONObject(it)) }
        } catch (e: JSONException) {
            unreadable(e)
        } catch (e: IllegalArgumentException) {
            unreadable(e)
        }
    }

    private fun unreadable(error: Exception) {
        Log.e("HorizonLibrary", "Reading game library preferences failed", error)
        readable = false
    }

    fun update(context: Context, saved: List<Game>, remove: Set<String> = emptySet()): Boolean {
        load(context)
        if (!readable) return false
        val changed = saved.mapTo(remove.toMutableSet()) { it.id }
        val next = records.filterNot { it.id in changed } + saved
        val array = JSONArray(next.map(::writeGame))
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
        records = next
        return true
    }

    private fun readGame(json: JSONObject): Game {
        val entries = json.getJSONArray("entries")
        return Game(
            id = json.getString("id"),
            platform = GamePlatform.valueOf(json.getString("platform")),
            platformId = json.string("platformId"),
            title = json.getString("title"),
            entries = List(entries.length()) { index ->
                val entry = entries.getJSONObject(index)
                LaunchEntry(GameRuntime.valueOf(entry.getString("runtime")), entry.getString("target"))
            },
            defaultEntryId = json.string("default"),
            cover = json.string("cover")?.let(::File),
            background = json.string("background")?.let(::File),
            description = json.optString("description"),
            favorite = json.optBoolean("favorite").takeIf { json.has("favorite") },
            lastPlayed = json.optLong("lastPlayed"),
            playedMillis = json.optLong("playedMillis"),
        )
    }

    private fun writeGame(game: Game) = JSONObject().apply {
        put("id", game.id)
        put("platform", game.platform.name)
        put("platformId", game.platformId)
        put("title", game.title)
        put("entries", JSONArray(game.entries.map { entry ->
            JSONObject().put("runtime", entry.runtime.name).put("target", entry.target)
        }))
        put("default", game.defaultEntryId)
        put("cover", game.cover?.absolutePath)
        put("background", game.background?.absolutePath)
        put("description", game.description)
        put("favorite", game.favorite)
        put("lastPlayed", game.lastPlayed)
        put("playedMillis", game.playedMillis)
    }

    private fun JSONObject.string(key: String): String? = if (isNull(key)) null else getString(key)
}
