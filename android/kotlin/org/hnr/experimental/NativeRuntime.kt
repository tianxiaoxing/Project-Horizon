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
    private const val DEBUG_LIMIT = 1024

    private val available = try {
        System.loadLibrary("hnr_runtime")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic fun status(): String =
        if (available) "JNI 运行核心可用" else "JNI 运行核心不可用"

    @JvmStatic
    @Throws(IOException::class)
    fun runBundled(source: InputStream, cancelled: AtomicBoolean, sample: String): Result {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        val sampleSize = when (sample) {
            SAMPLE, TLS_SAMPLE, LOADER_SAMPLE -> 0x3000
            IPC_SAMPLE -> 0x5000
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
        return execute(bytes.toByteArray(), cancelled, allowNative = true)
    }

    @JvmStatic
    @Throws(RuntimeCore.Fault::class)
    fun validateImported(image: ByteArray) {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        val fault = inspectNro(image)
        if (fault != 0) throw RuntimeCore.Fault(faultName(fault))
    }

    @JvmStatic
    @Throws(RuntimeCore.Fault::class)
    fun runImported(image: ByteArray, cancelled: AtomicBoolean): Result =
        execute(image, cancelled, allowNative = false)

    private fun execute(image: ByteArray, cancelled: AtomicBoolean, allowNative: Boolean): Result {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
        val debug = ByteArray(DEBUG_LIMIT)
        val result = runNro(image, debug, allowNative)
        if (result < 0) throw RuntimeCore.Fault(faultName(-result.toInt()))
        if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
        val length = (result ushr 33).toInt()
        if (length > debug.size) throw RuntimeCore.Fault("NATIVE_DEBUG_LENGTH")
        val text = String(debug, 0, length, Charsets.UTF_8)
        return Result(result.toInt(), (result ushr 32 and 1L) != 0L, text)
    }

    class Result(
        @JvmField val code: Int,
        @JvmField val nativeArm64: Boolean,
        @JvmField val debugOutput: String
    )

    @JvmStatic private external fun runNro(image: ByteArray, debug: ByteArray, allowNative: Boolean): Long
    @JvmStatic private external fun inspectNro(image: ByteArray): Int
    @JvmStatic private external fun faultName(fault: Int): String
}
