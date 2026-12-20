package org.projecthorizon.library

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.util.Log
import com.droiddeck.launcher.update.SelfInstaller
import java.io.IOException

internal data class PeanutsGame(val title: String, val titleId: String?, val uri: Uri, val frontend: Boolean) {
    val entry get() = LaunchEntry(GameRuntime.PEANUTS_NATIVE, if (frontend) requireNotNull(titleId) else uri.toString())

    fun intent() = PeanutsRuntime.launchIntent(if (frontend) titleId else null, uri)
}

internal object PeanutsRuntime {
    const val PACKAGE = "dev.nxnative.android.peanuts"
    const val SIGNER = "91e91c79fa67c0e0a372106e599b49910b2237f194f5285d11b796e49d3bf4d1"
    const val ACTIVITY = "dev.peanuts.launch.LaunchActivity"
    private const val PREFS = "horizon-switch"
    private const val FOLDER = "peanuts-folder"
    private val idSuffix = Regex("""\s*\[([\da-fA-F]{16})]\s*$""")

    fun preferences(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun folder(context: Context): Uri? = preferences(context).getString(FOLDER, null)?.let(Uri::parse)

    fun changeFolder(context: Context, next: Uri?) {
        val previous = folder(context)
        val resolver = context.contentResolver
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (next != null) resolver.takePersistableUriPermission(next, read)
        // Android may have revoked access since the user last picked this directory.
        if (next == previous) return
        preferences(context).edit().putString(FOLDER, next?.toString()).apply()
        if (previous != null && resolver.persistedUriPermissions.any { it.uri == previous && it.isReadPermission }) {
            resolver.releasePersistableUriPermission(previous, read)
        }
    }

    fun isInstalled(context: Context): Boolean = packageInfo(context) != null

    fun packageInfo(context: Context) = try {
        context.packageManager.getPackageInfo(PACKAGE, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun canLaunch(context: Context): Boolean = try {
        val signed = context.packageManager.getPackageInfo(PACKAGE, SelfInstaller.signingFlags)
        SelfInstaller.archiveSignerDigests(signed).singleOrNull() == SIGNER &&
            context.packageManager.getActivityInfo(ComponentName(PACKAGE, ACTIVITY), 0).let {
            it.exported && it.enabled && it.applicationInfo.enabled && it.permission == null
        }
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun launchIntent(titleId: String?, uri: Uri): Intent =
        if (titleId != null) Intent().setClassName(PACKAGE, ACTIVITY).putExtra("title_id", titleId)
        else Intent(Intent.ACTION_VIEW, uri).setClassName(PACKAGE, ACTIVITY).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("Peanuts Native game", uri)
        }

    fun markerTitleId(text: String): String? {
        val lines = text.lineSequence().iterator()
        if (!lines.hasNext() || lines.next() != "Peanuts Native $PACKAGE" || !lines.hasNext()) return null
        return GameCore.platformId(GamePlatform.SWITCH, lines.next())
    }

    data class Scan(val games: List<PeanutsGame> = emptyList(), val error: Boolean = false)

    fun scan(context: Context): Scan {
        val folder = folder(context) ?: return Scan()
        return try {
            val resolver = context.contentResolver
            val documentId = Docs.getTreeDocumentId(folder)
            val children = Docs.buildChildDocumentsUriUsingTree(folder, documentId)
            val projection = arrayOf(Docs.Document.COLUMN_DOCUMENT_ID, Docs.Document.COLUMN_DISPLAY_NAME,
                Docs.Document.COLUMN_MIME_TYPE, Docs.Document.COLUMN_SIZE)
            val entries = resolver.query(children, projection, null, null, null)?.use { cursor ->
                buildList<PeanutsGame> {
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(1) ?: continue
                        if (cursor.getString(2) == Docs.Document.MIME_TYPE_DIR) continue
                        val frontend = name.endsWith(".nutshell", ignoreCase = true)
                        if (!frontend && !name.endsWith(".nup", ignoreCase = true)) continue
                        val uri = Docs.buildDocumentUriUsingTree(folder, cursor.getString(0))
                        val stem = name.substringBeforeLast('.')
                        val id: String? = if (frontend) {
                            if (!cursor.isNull(3) && cursor.getLong(3) > 512L) continue
                            val text = resolver.openInputStream(uri)?.use { stream ->
                                val bytes = ByteArray(513)
                                var size = 0
                                while (size < bytes.size) {
                                    val count = stream.read(bytes, size, bytes.size - size)
                                    if (count <= 0) break
                                    size += count
                                }
                                if (size < bytes.size) String(bytes, 0, size, Charsets.UTF_8) else null
                            } ?: continue
                            markerTitleId(text) ?: continue
                        } else idSuffix.find(stem)?.groupValues?.get(1)?.let { GameCore.platformId(GamePlatform.SWITCH, it) }
                        add(PeanutsGame(stem.replace(idSuffix, "").ifBlank { stem }, id, uri, frontend))
                    }
                }
            } ?: throw IOException("Document provider did not return a directory listing")
            val registered = entries.filter { it.frontend }.mapTo(hashSetOf()) { it.titleId }
            Scan(entries.filter { it.frontend || it.titleId !in registered }.distinctBy { it.entry.id })
        } catch (e: IOException) {
            Log.w("PeanutsRuntime", "Could not read frontend folder", e)
            Scan(error = true)
        } catch (e: SecurityException) {
            Log.w("PeanutsRuntime", "Frontend folder permission lost", e)
            Scan(error = true)
        } catch (e: IllegalArgumentException) {
            Log.w("PeanutsRuntime", "Frontend folder is no longer available", e)
            Scan(error = true)
        }
    }
}

internal enum class SwitchPreference { NX2ARM, PEANUTS, ASK, HNR }

internal fun switchEntry(entries: List<LaunchEntry>, defaultId: String?, preference: SwitchPreference): LaunchEntry? {
    entries.singleOrNull()?.let { return it }
    entries.firstOrNull { it.id == defaultId }?.let { return it }
    if (preference == SwitchPreference.ASK) return null
    val preferred = entries.filter {
        when (preference) {
            SwitchPreference.NX2ARM -> it.runtime.usesNx2Arm
            SwitchPreference.PEANUTS -> it.runtime == GameRuntime.PEANUTS_NATIVE
            SwitchPreference.HNR -> it.runtime == GameRuntime.HNR
            SwitchPreference.ASK -> false
        }
    }
    return preferred.singleOrNull()
}
