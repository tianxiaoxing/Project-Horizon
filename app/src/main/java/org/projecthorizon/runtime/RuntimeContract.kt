package org.projecthorizon.runtime

import android.view.Surface
import java.io.File

enum class RuntimeId { LINUX_DESKTOP, STEAM_PROTON, EDEN, NX2ANDROID }
enum class Availability { UNVERIFIED, NOT_BUILT, AVAILABLE }
data class RuntimeDescriptor(val id: RuntimeId, val availability: Availability, val reason: String)
data class RuntimeRequest(
    val content: File,
    val profileId: String,
    val buildId: String,
    val saveDirectory: File,
    val surface: Surface,
)
interface RuntimeSession : AutoCloseable {
    fun pause()
    fun resume()
    fun input(deviceId: Int, control: Int, value: Float)
    override fun close()
}
interface EmbeddedRuntime {
    val descriptor: RuntimeDescriptor
    fun start(request: RuntimeRequest): RuntimeSession
}
object RuntimeCatalog {
    val descriptors = listOf(
        RuntimeDescriptor(RuntimeId.LINUX_DESKTOP, Availability.UNVERIFIED, "Upstream retained; Horizon build and device checks pending"),
        RuntimeDescriptor(RuntimeId.STEAM_PROTON, Availability.UNVERIFIED, "Upstream retained; Horizon build and device checks pending"),
        RuntimeDescriptor(RuntimeId.EDEN, Availability.NOT_BUILT, "No embedded core linked"),
        RuntimeDescriptor(RuntimeId.NX2ANDROID, Availability.NOT_BUILT, "P2.2 external APK adapter is not an embedded runtime"),
    )
}
