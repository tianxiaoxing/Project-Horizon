package org.projecthorizon.sx

import android.content.Context
import android.util.AtomicFile
import com.droiddeck.launcher.stores.CredentialCipher
import java.io.File
import java.io.FileNotFoundException
import org.json.JSONObject

internal class SxDavSettings(context: Context) {
    private val store = AtomicFile(File(context.noBackupFilesDir, "sx-webdav.json"))

    fun load(): SxWebDav.Config? {
        val envelope = try { JSONObject(String(store.readFully(), Charsets.UTF_8)) }
        catch (_: FileNotFoundException) { return null }
        val config = JSONObject(CredentialCipher.open(envelope, CredentialCipher.Keystore))
        return SxWebDav.Config(config.getString("base"), config.getString("user"), config.getString("password"))
    }

    fun save(config: SxWebDav.Config) {
        val configJson = JSONObject().put("base", config.base.toString())
            .put("user", config.user).put("password", config.password)
        val data = CredentialCipher.seal(configJson.toString(), CredentialCipher.Keystore).toString()
        val stream = store.startWrite()
        try {
            stream.write(data.toByteArray(Charsets.UTF_8))
            store.finishWrite(stream)
        } catch (failure: Exception) {
            store.failWrite(stream)
            throw failure
        }
    }
}
