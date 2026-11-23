// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.atomic.AtomicBoolean;

final class RuntimeCore {
    static final int MAX_IMAGE = 16 * 1024 * 1024;

    static final class Fault extends IOException {
        Fault(String code) { super(code); }
    }

    static final class Program {
        final String id;
        private final byte[] image;
        private final int textEnd;

        private Program(String id, byte[] image, int textEnd) {
            this.id = id;
            this.image = image;
            this.textEnd = textEnd;
        }

        void writeImage(OutputStream output) throws IOException { output.write(image); }
        int imageSize() { return image.length; }

        int run(AtomicBoolean stopped, int budget) throws Fault {
            if (budget < 1 || budget > 100000) throw new Fault("BUDGET_RANGE");
            ByteBuffer words = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN);
            int exitCode = 0;
            int pc = 0x80;
            for (int step = 0; step < budget; step++) {
                if (stopped.get()) throw new Fault("STOPPED");
                if (pc < 0x80 || pc > textEnd - 4) throw new Fault("FETCH_BOUNDS");
                int instruction = words.getInt(pc);
                if ((instruction & 0xffe00000) == 0xd2800000) {
                    if ((instruction & 31) == 0) exitCode = (instruction >>> 5) & 0xffff;
                } else if ((instruction & 0xfc000000) == 0x14000000) {
                    // Sign extend imm26 and scale by four without reading outside text.
                    pc += (instruction << 6) >> 4;
                    continue;
                } else if ((instruction & 0xffe0001f) == 0xd4000001) {
                    if (((instruction >>> 5) & 0xffff) == 7) return exitCode;
                    throw new Fault("SVC_UNSUPPORTED");
                } else {
                    throw new Fault("INSTRUCTION_UNSUPPORTED");
                }
                pc += 4;
            }
            throw new Fault("BUDGET_EXHAUSTED");
        }
    }

    private static long u32(ByteBuffer words, int offset) {
        return Integer.toUnsignedLong(words.getInt(offset));
    }

    static Program load(InputStream source) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = source.read(chunk)) != -1) {
            if (count == 0) throw new Fault("READ_STALLED");
            if (buffer.size() + count > MAX_IMAGE) throw new Fault("SIZE");
            buffer.write(chunk, 0, count);
        }
        byte[] image = buffer.toByteArray();
        if (image.length < 0x80) throw new Fault("SIZE");
        ByteBuffer words = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN);
        if (words.getInt(0x10) != 0x304f524e) throw new Fault("MAGIC");
        if (words.getInt(0x14) != 0 || words.getInt(0x1c) != 0) throw new Fault("VERSION_FLAGS");
        if (u32(words, 0x18) != image.length) throw new Fault("DECLARED_SIZE");
        if (words.getInt(4) != 0) throw new Fault("MOD0_UNSUPPORTED");
        for (int offset = 0x64; offset < 0x80; offset += 4) {
            if (words.getInt(offset) != 0) throw new Fault("METADATA_UNSUPPORTED");
        }
        long end = 0;
        int textEnd = 0;
        for (int segment = 0; segment < 3; segment++) {
            long offset = u32(words, 0x20 + segment * 8);
            long size = u32(words, 0x24 + segment * 8);
            if (((offset | size) & 0xfff) != 0 || size == 0 || offset < end || offset + size > image.length) {
                throw new Fault("SEGMENT");
            }
            end = offset + size;
            if (segment == 0) {
                if (offset != 0) throw new Fault("TEXT");
                textEnd = (int) end;
            }
        }
        if (end != image.length || end + u32(words, 0x38) > MAX_IMAGE) throw new Fault("MEMORY_LIMIT");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(image);
            StringBuilder id = new StringBuilder(64);
            for (byte value : digest) {
                id.append(Character.forDigit((value >>> 4) & 15, 16));
                id.append(Character.forDigit(value & 15, 16));
            }
            return new Program(id.toString(), image, textEnd);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
