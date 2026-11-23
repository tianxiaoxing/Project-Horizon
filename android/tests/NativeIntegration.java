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
            String media = checkMedia();
            output.putString("stream", "\n" + String.join("\n", debug, ipc, tls, loader, imported, graphics, media) + "\n");
            finish(Activity.RESULT_OK, output);
        } catch (Throwable error) {
            output.putString("stream", "\n" + error + "\n");
            finish(Activity.RESULT_CANCELED, output);
        }
    }

    private static final class MediaTrace implements NativeRuntime.MediaSink {
        final AtomicBoolean cancellation = new AtomicBoolean();
        final boolean stopEarly;
        int frames, blocks, samples;

        MediaTrace(boolean stopEarly) { this.stopEarly = stopEarly; }
        @Override public int input() { return frames == 0 ? 0 : 2; }
        @Override public boolean onFrame(NativeRuntime.Frame frame) {
            if (frame.width != 96 || frame.height != 54 ||
                frame.pixels[25 * 96 + (frames == 0 ? 26 : 66)] != 0xfff3b36e) {
                throw new AssertionError("Unexpected live frame " + frames);
            }
            frames++;
            return true;
        }
        @Override public boolean onAudio(short[] pcm) {
            if (pcm.length != 3200 || pcm[10] != 6000 || pcm[30] != -6000 ||
                frames != blocks + 1) throw new AssertionError("Unexpected PCM block " + blocks);
            samples += pcm.length;
            if (++blocks == 2 && stopEarly) cancellation.set(true);
            return true;
        }
    }

    private String checkMedia() throws Exception {
        MediaTrace complete = new MediaTrace(false);
        try (InputStream image = getTargetContext().getAssets().open(NativeRuntime.MEDIA_SAMPLE)) {
            NativeRuntime.Result result = NativeRuntime.runBundled(image, complete.cancellation, NativeRuntime.MEDIA_SAMPLE, 0, complete);
            if (result.code != 42 || !"HNR media stream drained".equals(result.debugOutput) || result.frame != null ||
                complete.frames != 8 || complete.blocks != 8 || complete.samples != 25600) {
                throw new AssertionError("Media stream did not complete");
            }
        }

        MediaTrace early = new MediaTrace(true);
        boolean stopped = false;
        try (InputStream image = getTargetContext().getAssets().open(NativeRuntime.MEDIA_SAMPLE)) {
            NativeRuntime.runBundled(image, early.cancellation, NativeRuntime.MEDIA_SAMPLE, 0, early);
        } catch (RuntimeCore.Fault fault) {
            if (!"STOPPED".equals(fault.getMessage())) throw fault;
            stopped = true;
        }
        if (!stopped || early.frames != 2 || early.blocks != 2) throw new AssertionError("Media stop did not take effect");

        boolean audioTrackQueued;
        try (MediaPlayback playback = new MediaPlayback(new AtomicBoolean(), () -> 0, frame -> { })) {
            audioTrackQueued = playback.onAudio(new short[800]);
        }
        return "PASS native-media.nro: 8 live frames, 25600 PCM samples and cooperative stop / AudioTrack "
            + (audioTrackQueued ? "queued silence" : "route unavailable");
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
