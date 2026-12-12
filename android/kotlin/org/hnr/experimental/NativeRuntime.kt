// SPDX-License-Identifier: MIT
package org.hnr.experimental

import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/** JNI entry for built-in and restricted imported homebrew. */
object NativeRuntime {
    const val SAMPLE = "native-exit.nro"
    const val IPC_SAMPLE = "native-ipc.nro"
    const val TLS_SAMPLE = "native-tls.nro"
    const val LOADER_SAMPLE = "native-loader.nro"
    const val BOOT_SAMPLE = "native-boot.nro"
    const val STORAGE_SAMPLE = "native-storage.nro"
    const val GRAPHICS_SAMPLE = "native-graphics.nro"
    const val MEDIA_SAMPLE = "native-media.nro"
    const val AUDOUT_SAMPLE = "native-audout.nro"
    const val AUDOUT_AUTO_SAMPLE = "native-audout-auto.nro"
    private const val VOLUME_LIMIT = 512 * 1024
    private val volumeLock = Any()
    private const val DEBUG_LIMIT = 1024
    private const val FRAME_WIDTH = 192
    private const val FRAME_HEIGHT = 108
    private const val FRAME_HEADER = 3

    private val available = try {
        System.loadLibrary("hnr_runtime")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic fun status(): String =
        if (available) "JNI 运行核心可用" else "JNI 运行核心不可用"

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun runBundled(
        source: InputStream, cancelled: AtomicBoolean, sample: String, buttons: Int = 0,
        media: MediaSink? = null, volumeRoot: File? = null
    ): Result {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        val sampleSize = when (sample) {
            SAMPLE, TLS_SAMPLE, LOADER_SAMPLE, BOOT_SAMPLE, GRAPHICS_SAMPLE, STORAGE_SAMPLE -> 0x3000
            IPC_SAMPLE -> 0x5000
            MEDIA_SAMPLE -> 0x4000
            AUDOUT_SAMPLE, AUDOUT_AUTO_SAMPLE -> 0x6000
            else -> throw RuntimeCore.Fault("NATIVE_SAMPLE_UNKNOWN")
        }
        val bytes = ByteArrayOutputStream(sampleSize)
        val chunk = ByteArray(4096)
        while (true) {
            val count = source.read(chunk)
            if (count == -1) break
            if (count == 0 || bytes.size() + count > sampleSize) {
                throw RuntimeCore.Fault("NATIVE_SAMPLE_SIZE")
            }
            bytes.write(chunk, 0, count)
        }
        if (bytes.size() != sampleSize) throw RuntimeCore.Fault("NATIVE_SAMPLE_SIZE")
        return execute(bytes.toByteArray(), cancelled, allowNative = true, buttons, media, volumeRoot)
    }

    @JvmStatic
    @Throws(RuntimeCore.Fault::class)
    fun validateImported(image: ByteArray) {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        val fault = inspectNro(image)
        if (fault != 0) throw RuntimeCore.Fault(faultName(fault))
    }

    @JvmStatic
    @JvmOverloads
    @Throws(RuntimeCore.Fault::class)
    fun runImported(
        image: ByteArray, cancelled: AtomicBoolean, media: MediaSink? = null, volumeRoot: File? = null,
        software: Boolean = false
    ): Result = execute(image, cancelled, allowNative = false, media = media, volumeRoot = volumeRoot, software = software)

    private fun execute(
        image: ByteArray, cancelled: AtomicBoolean, allowNative: Boolean, buttons: Int = 0,
        media: MediaSink? = null, volumeRoot: File? = null, software: Boolean = false
    ): Result {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
        val debug = ByteArray(DEBUG_LIMIT)
        val frame = IntArray(FRAME_HEADER + FRAME_WIDTH * FRAME_HEIGHT)
        val volume = volumeRoot?.let { ProgramVolume(it, VolumeIdentity(RuntimeCore.imageId(image))) }
        val signals = Signals(cancelled, buttons, media, volume)
        val result = if (volume == null) {
            runNro(image, debug, frame, allowNative, signals, media != null, software)
        } else synchronized(volumeLock) {
            if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
            runNro(image, debug, frame, allowNative, signals, media != null, software)
        }
        if (result < 0) {
            val end = debug.indexOf(0).let { if (it < 0) debug.size else it }
            val code = faultName(-result.toInt())
            val detail = String(debug, 0, end, Charsets.UTF_8)
            throw RuntimeCore.Fault(if (detail.isEmpty()) code else "$code / $detail")
        }
        if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
        val length = (result ushr 33 and 0x7ffL).toInt()
        if (length > debug.size) throw RuntimeCore.Fault("NATIVE_DEBUG_LENGTH")
        val text = String(debug, 0, length, Charsets.UTF_8)
        return Result(result.toInt(), (result ushr 32 and 1L) != 0L, text, readFrame(frame), (result ushr 45 and 1L) != 0L)
    }

    private fun readFrame(data: IntArray): Frame? {
        val width = data[0]
        val height = data[1]
        if (width == 0 && height == 0) return null
        if (width !in 1..FRAME_WIDTH || height !in 1..FRAME_HEIGHT) {
            throw RuntimeCore.Fault("NATIVE_FRAME_SIZE")
        }
        val renderer = when (data[2]) {
            1 -> "Vulkan"
            2 -> "Software"
            else -> throw RuntimeCore.Fault("NATIVE_FRAME_BACKEND")
        }
        return Frame(width, height, renderer, data.copyOfRange(FRAME_HEADER, FRAME_HEADER + width * height))
    }

    class Result(
        @JvmField val code: Int,
        @JvmField val nativeArm64: Boolean,
        @JvmField val debugOutput: String,
        @JvmField val frame: Frame?,
        @JvmField val compatibilityMode: Boolean
    )

    class Frame(
        @JvmField val width: Int,
        @JvmField val height: Int,
        @JvmField val renderer: String,
        @JvmField val pixels: IntArray
    )

    interface ButtonEvents { fun waitButton(): Int }

    interface MediaSink {
        fun input(): Int
        fun onFrame(frame: Frame): Boolean
        fun onAudio(samples: ShortArray, rate: Int, channels: Int): Boolean
        fun playedFrames(): Long
    }

    internal data class VolumeIdentity(val contentDigest: String, val stableApplicationId: String? = null) {
        init {
            require(contentDigest.matches(Regex("[0-9a-f]{64}")))
            require(stableApplicationId == null || stableApplicationId.matches(Regex("[a-z0-9][a-z0-9._-]{2,63}")))
        }

        fun fileName(): String = stableApplicationId?.let { "app-$it.hnv" } ?: "$contentDigest.hnv"
    }

    private class ProgramVolume(private val directory: File, private val identity: VolumeIdentity) {
        private fun file(key: Long): File {
            if (key == 0L) return File(directory, identity.fileName())
            return File(File(directory, identity.fileName() + ".system"), java.lang.Long.toHexString(key) + ".hnv")
        }

        fun read(key: Long): ByteArray? {
            val snapshot = AtomicFile(file(key))
            try {
                snapshot.openRead().use { input ->
                    val output = ByteArrayOutputStream()
                    val chunk = ByteArray(4096)
                    while (true) {
                        val count = input.read(chunk)
                        if (count == -1) return if (output.size() == 0) null else output.toByteArray()
                        if (count == 0 || output.size() > VOLUME_LIMIT - count) return null
                        output.write(chunk, 0, count)
                    }
                }
            } catch (_: FileNotFoundException) {
                return if (snapshot.baseFile.exists()) null else ByteArray(0)
            } catch (_: IOException) {
                return null
            }
        }

        fun commit(key: Long, data: ByteArray): Boolean {
            val target = file(key)
            val parent = target.parentFile ?: return false
            if (data.size > VOLUME_LIMIT || (!parent.isDirectory && !parent.mkdirs())) return false
            if (key != 0L && !target.exists()) {
                val slots = parent.list { _, name -> name.endsWith(".hnv") } ?: return false
                if (slots.size >= 8) return false
            }
            val snapshot = AtomicFile(target)
            val output = try { snapshot.startWrite() } catch (_: IOException) { return false }
            try {
                output.write(data)
                output.fd.sync()
                snapshot.finishWrite(output)
            } catch (_: IOException) {
                snapshot.failWrite(output)
                return false
            }
            return read(key)?.contentEquals(data) == true
        }
    }

    @JvmStatic
    fun applicationSignals(cancelled: AtomicBoolean, directory: File, digest: String): Any =
        Signals(cancelled, 0, null, ProgramVolume(directory, VolumeIdentity(digest)))

    private class Signals(
        private val cancellation: AtomicBoolean, private val defaultButtons: Int, private val media: MediaSink?,
        private val volume: ProgramVolume?
    ) {
        fun stopped(): Boolean = cancellation.get()
        fun waitButton(): Int = (media as? ButtonEvents)?.waitButton() ?: -1
        fun input(): Int = media?.input() ?: defaultButtons
        fun onFrame(data: IntArray): Boolean {
            val frame = readFrame(data) ?: return false
            return media?.onFrame(frame) ?: false
        }
        fun onAudio(samples: ShortArray, rate: Int, channels: Int): Boolean = media?.onAudio(samples, rate, channels) ?: false

        fun playedFrames(): Long = media?.playedFrames() ?: 0
        fun readVolume(key: Long): ByteArray? = volume?.read(key)
        fun commitVolume(key: Long, data: ByteArray): Boolean = !stopped() && volume?.commit(key, data) == true

        fun pace(nanos: Long) {
            val end = System.nanoTime() + nanos
            while (!stopped()) {
                val remaining = end - System.nanoTime()
                if (remaining <= 0) return
                val slice = minOf(remaining, 20_000_000L)
                try {
                    Thread.sleep(slice / 1_000_000L, (slice % 1_000_000L).toInt())
                } catch (_: InterruptedException) {
                    cancellation.set(true)
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }

    @JvmStatic private external fun runNro(
        image: ByteArray, debug: ByteArray, frame: IntArray, allowNative: Boolean, signals: Signals, streamed: Boolean, software: Boolean
    ): Long
    @JvmStatic private external fun inspectNro(image: ByteArray): Int
    @JvmStatic private external fun faultName(fault: Int): String
}
