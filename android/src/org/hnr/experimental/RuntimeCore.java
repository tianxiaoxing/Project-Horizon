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
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

final class RuntimeCore {
    static final int MAX_IMAGE = 16 * 1024 * 1024;
    static final int MAX_SAVE = 4096;
    private static final int ENTRY = 0x80;
    private static final int SAVE_SVC = 0x7f00;
    private static final int FRAME_SVC = 0x7f01;
    private static final int SAVE_REQUEST_SIZE = 24;
    private static final int FRAME_REQUEST_SIZE = 24;
    private static final int MAX_SERVICE_CALLS = 32;
    private static final int MAX_FRAMES = 8;

    // The host binds this port to one validated program. Guest memory never supplies paths or IDs.
    interface SavePort {
        byte[] read() throws IOException;
        void write(byte[] bytes) throws IOException;
    }

    interface VideoPort {
        void present(int width, int height, int[] argb) throws IOException;
    }

    enum SaveResult {
        OK(0), BAD_REQUEST(1), UNSUPPORTED(2), BAD_ADDRESS(3),
        QUOTA(4), NOT_FOUND(5), BUFFER_TOO_SMALL(6), IO_ERROR(7);

        final int code;
        SaveResult(int code) { this.code = code; }
    }

    static final class Fault extends IOException {
        Fault(String code) { super(code); }
    }

    static final class Program {
        final String id;
        private final byte[] image;
        private final int textEnd;
        private final int roStart, roEnd, dataStart, memoryEnd;

        private Program(String id, byte[] image, int textEnd, int roStart, int roEnd,
                        int dataStart, int memoryEnd) {
            this.id = id;
            this.image = image;
            this.textEnd = textEnd;
            this.roStart = roStart;
            this.roEnd = roEnd;
            this.dataStart = dataStart;
            this.memoryEnd = memoryEnd;
        }

        void writeImage(OutputStream output) throws IOException { output.write(image); }
        int imageSize() { return image.length; }

        int run(AtomicBoolean stopped, int budget) throws Fault {
            return run(stopped, budget, null);
        }

        int run(AtomicBoolean stopped, int budget, SavePort saves) throws Fault {
            return run(stopped, budget, saves, null);
        }

        int run(AtomicBoolean stopped, int budget, SavePort saves, VideoPort video) throws Fault {
            if (budget < 1 || budget > 100000) throw new Fault("BUDGET_RANGE");
            if (stopped.get()) throw new Fault("STOPPED");
            GuestMemory memory = new GuestMemory(this);
            long[] registers = new long[32]; // index 31 is the zero register
            int calls = 0;
            int frames = 0;
            int pc = ENTRY;
            for (int step = 0; step < budget; step++) {
                if (stopped.get()) throw new Fault("STOPPED");
                if (pc < ENTRY || pc > textEnd - 4 || (pc & 3) != 0) throw new Fault("FETCH_BOUNDS");
                int instruction = memory.imageWords.getInt(pc);
                int rd = instruction & 31;
                if ((instruction & 0xffe00000) == 0xd2800000) {
                    set(registers, rd, (instruction >>> 5) & 0xffff);
                } else if ((instruction & 0x9f000000) == 0x10000000) {
                    int immediate = ((instruction >>> 5) & 0x7ffff) << 2 | ((instruction >>> 29) & 3);
                    set(registers, rd, pc + ((immediate << 11) >> 11));
                } else if ((instruction & 0xfc000000) == 0x14000000) {
                    pc += (instruction << 6) >> 4;
                    continue;
                } else if ((instruction & 0xfe000000) == 0xb4000000) {
                    boolean nonZero = (instruction & 0x01000000) != 0;
                    if ((registers[rd] != 0) == nonZero) {
                        pc += (instruction << 8) >> 11;
                        continue;
                    }
                } else if (isMemoryOperation(instruction)) {
                    transfer(memory, registers, instruction, rd);
                } else if ((instruction & 0xffe0001f) == 0xd4000001) {
                    int svc = (instruction >>> 5) & 0xffff;
                    if (svc == 7) return (int) registers[0];
                    SaveResult result;
                    if (svc == SAVE_SVC) {
                        result = ++calls <= MAX_SERVICE_CALLS
                            ? handleSave(memory, registers, saves) : SaveResult.QUOTA;
                    } else if (svc == FRAME_SVC) {
                        result = ++frames <= MAX_FRAMES
                            ? handleFrame(memory, registers, video) : SaveResult.QUOTA;
                    } else {
                        throw new Fault("SVC_UNSUPPORTED");
                    }
                    registers[0] = result.code;
                    if (result != SaveResult.OK) registers[1] = 0;
                } else {
                    throw new Fault("INSTRUCTION_UNSUPPORTED");
                }
                pc += 4;
            }
            throw new Fault("BUDGET_EXHAUSTED");
        }
    }

    private static void set(long[] registers, int index, long value) {
        if (index != 31) registers[index] = value;
    }

    private static boolean isMemoryOperation(int instruction) {
        int opcode = instruction & 0xff800000;
        return opcode == 0x39000000 || opcode == 0xf9000000;
    }

    private static void transfer(GuestMemory memory, long[] registers, int instruction, int rd) throws Fault {
        int width = instruction < 0 ? 8 : 1;
        int rn = (instruction >>> 5) & 31;
        if (rn == 31) throw new Fault("STACK_UNSUPPORTED");
        long base = registers[rn];
        if (base < 0 || base > MAX_IMAGE) throw new Fault("MEMORY_BOUNDS");
        long address = base + ((instruction >>> 10) & 0xfff) * width;
        if ((instruction & 0x00400000) != 0) {
            set(registers, rd, memory.read(address, width));
        } else {
            memory.write(address, width, registers[rd]);
        }
    }

    private static final class GuestMemory {
        final Program program;
        final ByteBuffer imageWords;
        private final ByteBuffer writable;

        GuestMemory(Program program) {
            this.program = program;
            imageWords = ByteBuffer.wrap(program.image).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
            byte[] data = Arrays.copyOfRange(program.image, program.dataStart, program.memoryEnd);
            writable = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        }

        private static boolean within(long address, int size, int start, int end) {
            return address >= start && size >= 0 && address < end && address <= (long) end - size;
        }

        boolean canWrite(long address, int size) {
            return within(address, size, program.dataStart, program.memoryEnd);
        }

        boolean canRead(long address, int size) {
            return canWrite(address, size) || within(address, size, ENTRY, program.textEnd)
                || within(address, size, program.roStart, program.roEnd);
        }

        long read(long address, int width) throws Fault {
            if (!canRead(address, width)) throw new Fault("MEMORY_BOUNDS");
            boolean mutable = canWrite(address, width);
            ByteBuffer source = mutable ? writable : imageWords;
            int offset = (int) address - (mutable ? program.dataStart : 0);
            if (width == 1) return Byte.toUnsignedInt(source.get(offset));
            if (width == 4) return Integer.toUnsignedLong(source.getInt(offset));
            return source.getLong(offset);
        }

        void write(long address, int width, long value) throws Fault {
            if (!canWrite(address, width)) throw new Fault("MEMORY_WRITE");
            int offset = (int) address - program.dataStart;
            if (width == 1) writable.put(offset, (byte) value);
            else writable.putLong(offset, value);
        }

        byte[] copyOut(long address, int size) {
            if (canWrite(address, size)) {
                int offset = (int) address - program.dataStart;
                return Arrays.copyOfRange(writable.array(), offset, offset + size);
            }
            return Arrays.copyOfRange(program.image, (int) address, (int) address + size);
        }

        int[] copyPixels(long address, int count) {
            boolean mutable = canWrite(address, count * Integer.BYTES);
            ByteBuffer source = mutable ? writable : imageWords;
            int start = (int) address - (mutable ? program.dataStart : 0);
            int[] pixels = new int[count];
            for (int i = 0; i < count; i++) pixels[i] = source.getInt(start + i * Integer.BYTES);
            return pixels;
        }

        void copyIn(long address, byte[] bytes) {
            System.arraycopy(bytes, 0, writable.array(), (int) address - program.dataStart, bytes.length);
        }
    }

    private static SaveResult handleSave(GuestMemory memory, long[] registers, SavePort saves) throws Fault {
        long packet = registers[0];
        if (registers[1] != SAVE_REQUEST_SIZE) return SaveResult.BAD_REQUEST;
        if (!memory.canRead(packet, SAVE_REQUEST_SIZE)) return SaveResult.BAD_ADDRESS;
        long version = memory.read(packet, 4);
        long command = memory.read(packet + 4, 4);
        if (version != 1 || (command != 1 && command != 2) || saves == null) return SaveResult.UNSUPPORTED;
        long address = memory.read(packet + 8, 8);
        long length = memory.read(packet + 16, 8);
        if (length < 0 || length > MAX_SAVE) return SaveResult.QUOTA;
        int size = (int) length;
        boolean valid = command == 1 ? memory.canWrite(address, size) : memory.canRead(address, size);
        if (!valid) return SaveResult.BAD_ADDRESS;
        try {
            if (command == 1) {
                byte[] bytes = saves.read();
                if (bytes == null) return SaveResult.NOT_FOUND;
                if (bytes.length > size) return SaveResult.BUFFER_TOO_SMALL;
                memory.copyIn(address, bytes);
                registers[1] = bytes.length;
            } else {
                saves.write(memory.copyOut(address, size));
                registers[1] = size;
            }
            return SaveResult.OK;
        } catch (IOException error) {
            return SaveResult.IO_ERROR;
        }
    }

    private static SaveResult handleFrame(GuestMemory memory, long[] registers, VideoPort video) throws Fault {
        long packet = registers[0];
        if (registers[1] != FRAME_REQUEST_SIZE) return SaveResult.BAD_REQUEST;
        if (!memory.canRead(packet, FRAME_REQUEST_SIZE)) return SaveResult.BAD_ADDRESS;
        if (memory.read(packet, 4) != 1 || video == null) return SaveResult.UNSUPPORTED;
        long width = memory.read(packet + 4, 4);
        long height = memory.read(packet + 8, 4);
        long stride = memory.read(packet + 12, 4);
        if (width == 0 || height == 0 || width > 256 || height > 144 || stride != width) {
            return SaveResult.BAD_REQUEST;
        }
        long pixels = memory.read(packet + 16, 8);
        int count = (int) (width * height);
        if (!memory.canRead(pixels, count * Integer.BYTES)) return SaveResult.BAD_ADDRESS;
        try {
            video.present((int) width, (int) height, memory.copyPixels(pixels, count));
            registers[1] = count;
            return SaveResult.OK;
        } catch (IOException error) {
            return SaveResult.IO_ERROR;
        }
    }

    private static long u32(ByteBuffer words, int offset) {
        return Integer.toUnsignedLong(words.getInt(offset));
    }

    static Program load(InputStream source) throws IOException {
        return loadFixture(readImage(source));
    }

    static byte[] readImage(InputStream source) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = source.read(chunk)) != -1) {
            if (count == 0) throw new Fault("READ_STALLED");
            if (buffer.size() + count > MAX_IMAGE) throw new Fault("SIZE");
            buffer.write(chunk, 0, count);
        }
        return buffer.toByteArray();
    }

    static Program loadFixture(byte[] image) throws Fault {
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
        int textEnd = 0, roStart = 0, roEnd = 0, dataStart = 0;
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
            } else if (segment == 1) {
                roStart = (int) offset;
                roEnd = (int) end;
            } else {
                dataStart = (int) offset;
            }
        }
        long memoryEnd = end + u32(words, 0x38);
        if (end != image.length || memoryEnd > MAX_IMAGE) throw new Fault("MEMORY_LIMIT");
        return new Program(imageId(image), image, textEnd, roStart, roEnd, dataStart, (int) memoryEnd);
    }

    static String imageId(byte[] image) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(image);
            StringBuilder id = new StringBuilder(64);
            for (byte value : digest) {
                id.append(Character.forDigit((value >>> 4) & 15, 16));
                id.append(Character.forDigit(value & 15, 16));
            }
            return id.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
