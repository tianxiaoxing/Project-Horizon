package org.projecthorizon.library

import android.content.Context
import android.content.Intent
import org.projecthorizon.sx.SxBuildActivity
import org.projecthorizon.sx.SxLibrary

internal object EmbeddedSwitchPorts {
    fun scan(context: Context): List<EmbeddedPort> = SxLibrary.packs(context).map { pack ->
        val builtAt = pack.pack.parentFile?.parentFile?.resolve("completed")?.lastModified() ?: 0L
        EmbeddedPort(pack.pack, pack.titleId, pack.name.ifBlank { pack.titleId }, pack.icon,
            SxLibrary.host(context, pack) != null, builtAt, pack.edge, SxLibrary.original(pack))
    }

    fun play(context: Context, port: EmbeddedPort): Intent = Intent(context, SxBuildActivity::class.java)
        .putExtra("horizon.port", port.pack.absolutePath).putExtra("horizon.titleId", port.titleId)
}
