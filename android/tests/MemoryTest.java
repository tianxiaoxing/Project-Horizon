// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MemoryTest {
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static int checks;

    private static final class Slot implements RuntimeCore.SavePort {
        byte[] content;
        int reads, writes;
        @Override public byte[] read() { reads++; return content; }
        @Override public void write(byte[] bytes) { writes++; content = bytes; }
    }

    private static void check(boolean passed, String name) {
        if (!passed) throw new AssertionError(name);
        checks++;
    }

    private static RuntimeCore.Program load(byte[] bytes) throws IOException {
        return RuntimeCore.load(new ByteArrayInputStream(bytes));
    }

    private static void words(byte[] bytes, int address, int... values) {
        ByteBuffer image = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int value : values) {
            image.putInt(address, value);
            address += 4;
        }
    }

    private static void expectFault(byte[] image, String expected) throws Exception {
        try { load(image).run(RUNNING, 1000); }
        catch (RuntimeCore.Fault fault) {
            check(expected.equals(fault.getMessage()), expected + ": " + fault.getMessage());
            return;
        }
        throw new AssertionError("missing fault: " + expected);
    }

    private static byte[] request(byte[] base, int version, int command, long address, long length,
                                  int packetAddress, int packetLength) {
        byte[] image = base.clone();
        words(image, SaveFixture.ENTRY, SaveFixture.adr(0, SaveFixture.ENTRY, packetAddress),
            SaveFixture.movz(1, packetLength), SaveFixture.SAVE, SaveFixture.EXIT);
        ByteBuffer packet = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN);
        packet.position(SaveFixture.RO);
        packet.putInt(version).putInt(command).putLong(address).putLong(length);
        return image;
    }

    private static void expectStatus(byte[] image, RuntimeCore.SavePort storage,
                                     RuntimeCore.SaveResult expected) throws Exception {
        check(load(image).run(RUNNING, 1000, storage) == expected.code, "save status " + expected);
    }

    public static void main(String[] args) throws Exception {
        byte[] base = Files.readAllBytes(Path.of(args[0]));
        byte[] a = Files.readAllBytes(Path.of(args[1]));
        byte[] b = Files.readAllBytes(Path.of(args[2]));
        RuntimeCore.Program p = load(a), q = load(b);
        Slot first = new Slot(), second = new Slot();
        check(p.run(RUNNING, 1000, first) == 42 && q.run(RUNNING, 1000, second) == 7, "round trips");
        check(Arrays.equals(first.content, new byte[]{42}) && Arrays.equals(second.content, new byte[]{7}), "slot isolation");
        check(p.run(RUNNING, 1000, first) == 42 && first.writes == 2 && first.reads == 2,
            "fresh BSS and a reusable program on repeat");

        int code = SaveFixture.ENTRY;
        byte[] probe = base.clone();
        words(probe, code, SaveFixture.adr(3, code, SaveFixture.RO), 0x3900007f);
        expectFault(probe, "MEMORY_WRITE");
        words(probe, code, SaveFixture.adr(3, code, code), 0xf900007f);
        expectFault(probe, "MEMORY_WRITE");
        words(probe, code, SaveFixture.adr(3, code, 0x1ffc), 0xf9400060);
        expectFault(probe, "MEMORY_BOUNDS");
        words(probe, code, SaveFixture.adr(3, code, 0x3000), 0x39400060);
        expectFault(probe, "MEMORY_BOUNDS");
        words(probe, code, SaveFixture.adr(3, code, -1), 0x39400060);
        expectFault(probe, "MEMORY_BOUNDS");
        words(probe, code, 0xf94003e0);
        expectFault(probe, "STACK_UNSUPPORTED");
        words(probe, code, SaveFixture.adr(3, code, SaveFixture.DATA), SaveFixture.movz(4, 0x1234),
            0xf9000064, 0xf9400060, SaveFixture.EXIT);
        check(load(probe).run(RUNNING, 1000) == 0x1234, "64-bit load and store");
        words(probe, code, SaveFixture.adr(3, code, SaveFixture.DATA), 0xf9400060, SaveFixture.EXIT);
        check(load(probe).run(RUNNING, 1000) == 0, "original data remains unchanged");

        int ro = SaveFixture.RO, data = SaveFixture.DATA;
        Slot rejected = new Slot();
        expectStatus(request(base, 1, 2, data, 1, ro, 23), rejected, RuntimeCore.SaveResult.BAD_REQUEST);
        expectStatus(request(base, 2, 2, data, 1, ro, 24), rejected, RuntimeCore.SaveResult.UNSUPPORTED);
        expectStatus(request(base, 1, 9, data, 1, ro, 24), rejected, RuntimeCore.SaveResult.UNSUPPORTED);
        expectStatus(request(base, 1, 2, data, 1, ro, 24), null, RuntimeCore.SaveResult.UNSUPPORTED);
        expectStatus(request(base, 1, 2, data, 1, 0x1ff0, 24), rejected, RuntimeCore.SaveResult.BAD_ADDRESS);
        expectStatus(request(base, 1, 1, ro, 1, ro, 24), rejected, RuntimeCore.SaveResult.BAD_ADDRESS);
        expectStatus(request(base, 1, 2, 0x2fff, 2, ro, 24), rejected, RuntimeCore.SaveResult.BAD_ADDRESS);
        expectStatus(request(base, 1, 2, -1, 1, ro, 24), rejected, RuntimeCore.SaveResult.BAD_ADDRESS);
        expectStatus(request(base, 1, 2, data, -1, ro, 24), rejected, RuntimeCore.SaveResult.QUOTA);
        check(rejected.reads == 0 && rejected.writes == 0, "invalid request makes no host calls");
        expectStatus(request(base, 1, 1, data, 1, ro, 24), rejected, RuntimeCore.SaveResult.NOT_FOUND);
        rejected.content = new byte[2];
        expectStatus(request(base, 1, 1, data, 1, ro, 24), rejected, RuntimeCore.SaveResult.BUFFER_TOO_SMALL);
        expectStatus(request(base, 1, 2, data, 1, ro, 24), new RuntimeCore.SavePort() {
            @Override public byte[] read() { return null; }
            @Override public void write(byte[] bytes) throws IOException { throw new IOException("fixture"); }
        }, RuntimeCore.SaveResult.IO_ERROR);

        byte[] loop = request(base, 1, 2, data, 1, ro, 24);
        words(loop, code + 12, 0x17fffffd); // B back to the request setup
        Slot quota = new Slot();
        try { load(loop).run(RUNNING, 250, quota); throw new AssertionError("loop must terminate"); }
        catch (RuntimeCore.Fault fault) { check("BUDGET_EXHAUSTED".equals(fault.getMessage()), "loop budget"); }
        check(quota.writes == 32, "per-session service quota");
        check(p.run(RUNNING, 1000, first) == 42, "normal execution after failures");
        System.out.println("PASS: " + checks + " guest memory and save bridge checks (desktop JVM)");
    }
}
