package com.nx.android.core.storage

import android.content.Context
import java.io.File

/** The app-private paths shared by the porter, library and storage features. */
class AppPaths constructor(
    context: Context,
) {
    val files = org.projecthorizon.sx.SxGuest.scope(context)
    val rootfs = File(files, "rootfs")
    val tool = File(files, "tool")
    val home = File(files, "home")
    val nxHome = File(files, "nx2a")
    val tmp = File(files, "tmp")
    val ports = File(files, "ports")
    val work = File(files, "work")
    val runtimes = File(files, "runtimes")   // the games' runtimes, one folder per title ID (the launch loads it in place)
}
