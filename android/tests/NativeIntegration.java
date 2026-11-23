// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

public final class NativeIntegration extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle output = new Bundle();
        try {
            String debug = check(NativeRuntime.SAMPLE, "Horizon SVC reached HNR");
            String ipc = check(NativeRuntime.IPC_SAMPLE, "en-US");
            String tls = check(NativeRuntime.TLS_SAMPLE, "en-US");
            String loader = check(NativeRuntime.LOADER_SAMPLE, "NRO loader and heap ready");
            String imported = checkImport();
            String graphics = checkGraphics(output);
            output.putString("stream", "\n" + String.join("\n", debug, ipc, tls, loader, imported, graphics) + "\n");
            finish(Activity.RESULT_OK, output);
        } catch (Throwable error) {
            output.putString("stream", "\n" + error + "\n");
            finish(Activity.RESULT_CANCELED, output);
        }
    }

    private String checkGraphics(Bundle output) throws Exception {
        String renderer = null;
        for (int input : new int[] {0, 2}) {
            try (InputStream image = getTargetContext().getAssets().open(NativeRuntime.GRAPHICS_SAMPLE)) {
                NativeRuntime.Result result = NativeRuntime.runBundled(image, new AtomicBoolean(), NativeRuntime.GRAPHICS_SAMPLE, input);
                NativeRuntime.Frame frame = result.frame;
                if (result.code != 42 || !"HNR graphics submitted".equals(result.debugOutput) || frame == null ||
                    frame.width != 96 || frame.height != 54 || frame.pixels[0] != 0xff102a38 ||
                    frame.pixels[20 * 96 + (input == 2 ? 70 : 28)] != 0xffffb45f ||
                    frame.pixels[20 * 96 + (input == 2 ? 28 : 70)] != 0xff176d79) {
                    throw new AssertionError("Guest frame pixels or input response did not match");
                }
                android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(frame.pixels, frame.width,
                    frame.height, android.graphics.Bitmap.Config.ARGB_8888);
                try {
                    if (bitmap.getPixel(input == 2 ? 70 : 28, 20) != 0xffffb45f) {
                        throw new AssertionError("Guest frame did not reach an Android bitmap");
                    }
                    if (input == 2) {
                        ByteArrayOutputStream png = new ByteArrayOutputStream();
                        if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, png)) {
                            throw new AssertionError("Could not record Android frame");
                        }
                        output.putString("frame_png", android.util.Base64.encodeToString(png.toByteArray(), android.util.Base64.NO_WRAP));
                    }
                } finally {
                    bitmap.recycle();
                }
                if (renderer != null && !renderer.equals(frame.renderer)) throw new AssertionError("Inconsistent renderer");
                renderer = frame.renderer;
            }
        }
        return "PASS native-graphics.nro: " + renderer + " 96x54 bitmap and input-dependent pixels";
    }

    private String checkImport() throws Exception {
        CatalogProgram program;
        try (InputStream source = getTargetContext().getAssets().open(NativeRuntime.LOADER_SAMPLE)) {
            program = CatalogProgram.load(source);
        }
        if (!program.usesNroBackend()) throw new AssertionError("NRO import did not select the loader");
        ByteArrayOutputStream stored = new ByteArrayOutputStream();
        program.writeImage(stored);
        CatalogProgram reopened = CatalogProgram.load(new ByteArrayInputStream(stored.toByteArray()));
        if (!program.id.equals(reopened.id)) throw new AssertionError("NRO identity changed");
        NativeRuntime.Result result = reopened.runImported(new AtomicBoolean());
        if (result.nativeArm64 || result.code != 42 || !"NRO loader and heap ready".equals(result.debugOutput)) {
            throw new AssertionError("Imported NRO did not run in the interpreter");
        }
        return "PASS imported NRO: reopened exact image / cpp-interpreter:42";
    }

    private String check(String sample, String expected) throws Exception {
        try (InputStream image = getTargetContext().getAssets().open(sample)) {
            NativeRuntime.Result result = NativeRuntime.runBundled(image, new AtomicBoolean(), sample);
            if (result.code != 42 || !expected.equals(result.debugOutput)) {
                throw new AssertionError("Unexpected " + sample + " result: " + result.code + " / " + result.debugOutput);
            }
            return "PASS " + sample + ": " + result.debugOutput + " / "
                + (result.nativeArm64 ? "arm64-native:" : "cpp-interpreter:") + result.code;
        }
    }
}
