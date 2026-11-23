// SPDX-License-Identifier: MIT
package org.hnr.experimental

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/** JNI entry for the bundled register-only homebrew. */
object NativeRuntime {
    const val SAMPLE = "native-exit.nro"
    private const val SAMPLE_SIZE = 0x3000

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
    fun runBundled(source: InputStream, cancelled: AtomicBoolean): Result {
        if (!available) throw RuntimeCore.Fault("NATIVE_LIBRARY_UNAVAILABLE")
        val bytes = ByteArrayOutputStream(SAMPLE_SIZE)
        val chunk = ByteArray(4096)
        while (true) {
            val count = source.read(chunk)
            if (count == -1) break
            if (count == 0 || bytes.size() + count > SAMPLE_SIZE) {
                throw RuntimeCore.Fault("NATIVE_SAMPLE_SIZE")
            }
            bytes.write(chunk, 0, count)
        }
        if (bytes.size() != SAMPLE_SIZE) throw RuntimeCore.Fault("NATIVE_SAMPLE_SIZE")
        if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
        val result = runExitNro(bytes.toByteArray())
        if (result < 0) throw RuntimeCore.Fault(faultName(-result.toInt()))
        if (cancelled.get()) throw RuntimeCore.Fault("STOPPED")
        return Result(result.toInt(), result ushr 32 == 1L)
    }

    class Result(@JvmField val code: Int, @JvmField val nativeArm64: Boolean)

    @JvmStatic private external fun runExitNro(image: ByteArray): Long
    @JvmStatic private external fun faultName(fault: Int): String
}
