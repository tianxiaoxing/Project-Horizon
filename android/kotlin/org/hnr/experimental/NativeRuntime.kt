// SPDX-License-Identifier: MIT
package org.hnr.experimental

import java.io.ByteArrayOutputStream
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
    const val GRAPHICS_SAMPLE = "native-graphics.nro"
    const val MEDIA_SAMPLE = "native-media.nro"
    const val AUDOUT_SAMPLE = "native-audout.nro"
    const val AUDOUT_AUTO_SAMPLE = "native-audout-auto.nro"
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
        source: InputStream, cancelled: AtomicBoolean, sample: String, buttons: Int = 0, media: MediaSink? = null
    ): Result {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        val sampleSize = when (sample) {
            SAMPLE, TLS_SAMPLE, LOADER_SAMPLE, BOOT_SAMPLE, GRAPHICS_SAMPLE -> 0x3000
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
        return execute(bytes.toByteArray(), cancelled, allowNative = true, buttons, media)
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
    fun runImported(image: ByteArray, cancelled: AtomicBoolean, media: MediaSink? = null): Result =
        execute(image, cancelled, allowNative = false, media = media)

    private fun execute(
        image: ByteArray, cancelled: AtomicBoolean, allowNative: Boolean, buttons: Int = 0, media: MediaSink? = null
    ): Result {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
        val debug = ByteArray(DEBUG_LIMIT)
        val frame = IntArray(FRAME_HEADER + FRAME_WIDTH * FRAME_HEIGHT)
        val result = runNro(image, debug, frame, allowNative, Signals(cancelled, buttons, media), media != null)
        if (result < 0) throw RuntimeCore.Fault(faultName(-result.toInt()))
        if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
        val length = (result ushr 33).toInt()
        if (length > debug.size) throw RuntimeCore.Fault("NATIVE_DEBUG_LENGTH")
        val text = String(debug, 0, length, Charsets.UTF_8)
        return Result(result.toInt(), (result ushr 32 and 1L) != 0L, text, readFrame(frame))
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
        @JvmField val frame: Frame?
    )

    class Frame(
        @JvmField val width: Int,
        @JvmField val height: Int,
        @JvmField val renderer: String,
        @JvmField val pixels: IntArray
    )

    interface MediaSink {
        fun input(): Int
        fun onFrame(frame: Frame): Boolean
        fun onAudio(samples: ShortArray, rate: Int, channels: Int): Boolean
        fun playedFrames(): Long
    }

    private class Signals(
        private val cancellation: AtomicBoolean, private val defaultButtons: Int, private val media: MediaSink?
    ) {
        fun stopped(): Boolean = cancellation.get()
        fun input(): Int = media?.input() ?: defaultButtons
        fun onFrame(data: IntArray): Boolean {
            val frame = readFrame(data) ?: return false
            return media?.onFrame(frame) ?: false
        }
        fun onAudio(samples: ShortArray, rate: Int, channels: Int): Boolean = media?.onAudio(samples, rate, channels) ?: false

        fun playedFrames(): Long = media?.playedFrames() ?: 0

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
        image: ByteArray, debug: ByteArray, frame: IntArray, allowNative: Boolean, signals: Signals, streamed: Boolean
    ): Long
    @JvmStatic private external fun inspectNro(image: ByteArray): Int
    @JvmStatic private external fun faultName(fault: Int): String
}
