// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/** Generates the original HNR sample described in samples/save-roundtrip.S. */
public final class SaveFixture {
    static final int ENTRY = 0x80;
    static final int RO = 0x1000;
    static final int DATA = 0x2000;
    static final int BSS = 0x3000;
    static final int FAILURE = 0xc0;
    static final int SAVE = 0xd40fe001;
    static final int EXIT = 0xd40000e1;

    static int adr(int rd, int pc, int target) {
        int delta = target - pc;
        return 0x10000000 | ((delta & 3) << 29) | (((delta >> 2) & 0x7ffff) << 5) | rd;
    }

    static int movz(int rd, int imm) { return 0xd2800000 | (imm << 5) | rd; }

    private static int cbnz(int rt, int pc, int target) {
        return 0xb5000000 | ((((target - pc) >> 2) & 0x7ffff) << 5) | rt;
    }

    static byte[] make(byte[] base, int value) {
        ByteBuffer image = ByteBuffer.wrap(base.clone()).order(ByteOrder.LITTLE_ENDIAN);
        image.putInt(0x38, 0x1000);
        image.putInt(RO, 1).putInt(RO + 4, 2).putLong(RO + 8, DATA).putLong(RO + 16, 1);
        image.putInt(RO + 24, 1).putInt(RO + 28, 1).putLong(RO + 32, BSS).putLong(RO + 40, 1);
        image.position(ENTRY);
        image.putInt(adr(3, 0x80, DATA)).putInt(movz(4, value)).putInt(0x39000064);
        image.putInt(adr(3, 0x8c, BSS)).putInt(0x39400064).putInt(cbnz(4, 0x94, FAILURE));
        image.putInt(adr(0, 0x98, RO)).putInt(movz(1, 24)).putInt(SAVE).putInt(cbnz(0, 0xa4, FAILURE));
        image.putInt(adr(0, 0xa8, RO + 24)).putInt(movz(1, 24)).putInt(SAVE).putInt(cbnz(0, 0xb4, FAILURE));
        image.putInt(0x39400060).putInt(EXIT).putInt(movz(0, 255)).putInt(EXIT);
        return image.array();
    }

    public static void main(String[] args) throws Exception {
        byte[] base = Files.readAllBytes(Path.of(args[0]));
        Files.write(Path.of(args[1]), make(base, 42));
        Files.write(Path.of(args[2]), make(base, 7));
    }
}
