// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CoreTest {
    private interface Action { void run() throws Exception; }

    private static RuntimeCore.Program load(byte[] bytes) throws Exception {
        return RuntimeCore.load(new ByteArrayInputStream(bytes));
    }

    private static void expect(String status, Action action) throws Exception {
        try { action.run(); }
        catch (RuntimeCore.Fault fault) {
            if (status.equals(fault.getMessage())) return;
            throw fault;
        }
        throw new AssertionError(status);
    }

    private static byte[] withWord(byte[] bytes, int offset, int word) {
        byte[] copy = bytes.clone();
        ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, word);
        return copy;
    }

    public static void main(String[] args) throws Exception {
        byte[] a = Files.readAllBytes(Path.of(args[0]));
        byte[] b = Files.readAllBytes(Path.of(args[1]));
        RuntimeCore.Program first = load(a), second = load(b);
        AtomicBoolean running = new AtomicBoolean(false);
        if (first.id.equals(second.id) || first.run(running, 2) != 42 || second.run(running, 2) != 7) {
            throw new AssertionError("sample identities and exit codes");
        }
        if (!first.id.equals(load(a).id)) throw new AssertionError("deduplication identity");
        expect("SIZE", () -> load(new byte[127]));
        expect("SIZE", () -> load(new byte[RuntimeCore.MAX_IMAGE + 1]));
        expect("SEGMENT", () -> load(withWord(a, 0x30, 0xfffff000)));
        expect("SEGMENT", () -> load(withWord(a, 0x30, 0x1000)));
        expect("MEMORY_LIMIT", () -> load(withWord(a, 0x38, -1)));
        expect("INSTRUCTION_UNSUPPORTED", () -> load(withWord(a, 0x80, 0)).run(running, 2));
        expect("SVC_UNSUPPORTED", () -> load(withWord(a, 0x84, 0xd4000001)).run(running, 2));
        expect("BUDGET_EXHAUSTED", () -> first.run(running, 1));
        expect("STOPPED", () -> first.run(new AtomicBoolean(true), 2));
        expect("BUDGET_EXHAUSTED", () -> load(withWord(a, 0x80, 0x14000000)).run(running, 10));
        expect("FETCH_BOUNDS", () -> load(withWord(a, 0x80, 0x17ffffff)).run(running, 2));
        expect("FETCH_BOUNDS", () -> load(withWord(a, 0x80, 0x15ffffff)).run(running, 2));
        if (first.run(running, 2) != 42) throw new AssertionError("retry after stop and faults");
        System.out.println("PASS: Java core checks (desktop JVM): samples, identity, 12 fault cases, retry");
    }
}
