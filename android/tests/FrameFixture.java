// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** Builds an original landscape stored as guest ARGB pixels. */
public final class FrameFixture {
    private static final int WIDTH = 160;
    private static final int HEIGHT = 90;
    private static final int PACKET = 0x1000;
    private static final int PIXELS = 0x1020;
    private static final int HORIZON = 53;

    private static int blend(int a, int b, double fraction) {
        int red = mix((a >>> 16) & 255, (b >>> 16) & 255, fraction);
        int green = mix((a >>> 8) & 255, (b >>> 8) & 255, fraction);
        int blue = mix(a & 255, b & 255, fraction);
        return 0xff000000 | (red << 16) | (green << 8) | blue;
    }

    private static int mix(int a, int b, double fraction) {
        return (int) Math.round(a + (b - a) * fraction);
    }

    private static int landscape(int x, int y) {
        if (y < HORIZON) {
            int sky = blend(0x182b58, 0xe89c7c, y / (double) HORIZON);
            int dx = x - 112, dy = y - 36;
            if (dx * dx + dy * dy < 144) sky = blend(0xfff0b1, 0xfcad69, (dy + 12) / 24.0);
            int ridge = 44 - Math.max(0, 18 - Math.abs(x - 39) / 2);
            ridge -= (int) Math.round(3 * StrictMath.sin(x * 0.19));
            if (x < 93 && y >= ridge + Math.max(0, x - 62) / 3) return 0xff323557;
            return sky;
        }
        int sea = blend(0x735472, 0x101e43, (y - HORIZON) / (double) (HEIGHT - HORIZON));
        int distance = Math.abs(x - 112);
        boolean reflection = distance < (y - HORIZON) * 3 / 4 + 5 && ((y * 7 + x / 8) % 11 < 5);
        return reflection ? blend(sea, 0xffbb84, 0.45) : sea;
    }

    private static byte[] make(byte[] base) {
        int data = (PIXELS + WIDTH * HEIGHT * Integer.BYTES + 4095) & ~4095;
        ByteBuffer image = ByteBuffer.wrap(Arrays.copyOf(base, data + 4096)).order(ByteOrder.LITTLE_ENDIAN);
        image.putInt(0x18, image.capacity());
        image.putInt(0x2c, data - PACKET);
        image.putInt(0x30, data);
        image.position(SaveFixture.ENTRY);
        image.putInt(SaveFixture.adr(0, SaveFixture.ENTRY, PACKET));
        image.putInt(SaveFixture.movz(1, 24)).putInt(0xd40fe021).putInt(SaveFixture.EXIT);
        image.position(PACKET);
        image.putInt(1).putInt(WIDTH).putInt(HEIGHT).putInt(WIDTH).putLong(PIXELS);
        image.position(PIXELS);
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) image.putInt(landscape(x, y));
        }
        return image.array();
    }

    public static void main(String[] args) throws Exception {
        byte[] image = make(Files.readAllBytes(Path.of(args[0])));
        RuntimeCore.Program program = RuntimeCore.load(new ByteArrayInputStream(image));
        AtomicBoolean displayed = new AtomicBoolean();
        int result = program.run(new AtomicBoolean(), 4, null, (width, height, pixels) -> {
            if (width != WIDTH || height != HEIGHT || pixels.length != WIDTH * HEIGHT ||
                pixels[36 * width + 112] != landscape(112, 36) || pixels[0] == pixels[pixels.length - 1]) {
                throw new AssertionError("frame dimensions or pixel content");
            }
            displayed.set(true);
        });
        if (result != 0 || !displayed.get()) throw new AssertionError("frame call did not complete");
        Files.write(Path.of(args[1]), image);
        System.out.println("PASS: generated guest frame reached the video port at 160x90");
    }
}
