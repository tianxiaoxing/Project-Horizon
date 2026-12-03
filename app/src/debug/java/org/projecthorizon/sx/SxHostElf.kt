package org.projecthorizon.sx

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN

internal object SxHostElf {
    val pageSize by lazy { Os.sysconf(OsConstants._SC_PAGESIZE) }

    fun matchesDevice(file: File, page: Long = pageSize): Boolean = runCatching {
        if (page <= 0) return false
        RandomAccessFile(file, "r").use { reader ->
            val data = ByteArray(64)
            val elf = ByteBuffer.wrap(data).order(LITTLE_ENDIAN)
            reader.readFully(data)
            if (!data.copyOfRange(0, 6).contentEquals(byteArrayOf(127, 69, 76, 70, 2, 1)) ||
                elf.getShort(16).toInt() != 3 || elf.getShort(18).toInt() != 183) return false
            val offset = elf.getLong(32)
            val size = elf.getShort(54).toInt() and 0xffff
            val count = elf.getShort(56).toInt() and 0xffff
            if (offset < 64 || size != 56 || count == 0 || offset > reader.length() - size.toLong() * count) {
                return false
            }
            var foundLoad = false
            reader.seek(offset)
            repeat(count) {
                reader.readFully(data, 0, size)
                if (elf.getInt(0) == 1) {
                    foundLoad = true
                    val alignment = elf.getLong(48)
                    val fileOffset = elf.getLong(8)
                    val virtual = elf.getLong(16)
                    if (alignment < page || alignment % page != 0L || fileOffset < 0 ||
                        fileOffset % page != java.lang.Long.remainderUnsigned(virtual, page)) return false
                }
            }
            foundLoad
        }
    }.getOrDefault(false)
}
