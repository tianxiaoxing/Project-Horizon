package org.projecthorizon.library

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

internal object EmbeddedSwitchPorts {
    fun scan(context: Context): List<EmbeddedPort> = emptyList()

    fun play(context: Context, port: EmbeddedPort): Intent = throw ActivityNotFoundException()
}
