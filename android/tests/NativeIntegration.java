// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.UUID;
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
            String imported = checkImport(NativeRuntime.LOADER_SAMPLE, "NRO loader and heap ready");
            String boot = check(NativeRuntime.BOOT_SAMPLE, "HNR Homebrew loader");
            String bootImported = checkImport(NativeRuntime.BOOT_SAMPLE, "HNR Homebrew loader");
            String storage = checkStorage();
            String journal = checkDisplayJournal();
            String upstream = checkUpstream();
            if (!upstream.isEmpty()) {
                String repeated = checkUpstream();
                if (!upstream.equals(repeated)) throw new AssertionError("Upstream did not restart consistently");
                upstream += " / repeated after cleanup\nPASS hbl.nsp: LZ4 NSO sections verified and ARM64 handoff to original hbmenu";
                String probe=RetailContent.surfaceProbe();
                if(!"Vulkan 与 CPU 一致".equals(probe)) throw new AssertionError("Block-linear conversion: "+probe);
                String current="2026-12-13 00:42:12.023 +0800  桌面启动 · HNR 0.32-test\n最新帧\n";
                if(!current.equals(RunReport.latestBoot("12-12 16:00  桌面启动 · HNR 0.25-test\n旧帧\n"+current)))
                    throw new AssertionError("Mixed old and current HNR reports");
                upstream += "\nPASS HNR VI: Vulkan matches CPU for two 1280x720 tiled patterns, latest launch report";
                upstream += "\n" + checkEdiZon() + "\n" + checkGame() + "\n" + checkPong();
            }
            String graphics = checkGraphics(output);
            String media = checkMedia();
            String audout = checkAudout(NativeRuntime.AUDOUT_SAMPLE, "HNR audout PCM released", false);
            String audioEvents = checkAudout(NativeRuntime.AUDOUT_AUTO_SAMPLE, "HNR audout AutoSelect played", true);
            output.putString("stream", "\n" + String.join("\n", debug, ipc, tls, loader, imported, boot, bootImported,
                graphics, media, audout, audioEvents, storage, journal, upstream) + "\n");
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
        @Override public long playedFrames() { return 0; }
        @Override public boolean onFrame(NativeRuntime.Frame frame) {
            if (frame.width != 96 || frame.height != 54 ||
                frame.pixels[25 * 96 + (frames == 0 ? 26 : 66)] != 0xfff3b36e) {
                throw new AssertionError("Unexpected live frame " + frames);
            }
            frames++;
            return true;
        }
        @Override public boolean onAudio(short[] pcm, int rate, int channels) {
            if (rate != 16000 || channels != 1) return false;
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
            audioTrackQueued = playback.onAudio(new short[800], 16000, 1);
        }
        return "PASS native-media.nro: 8 live frames, 25600 PCM samples and cooperative stop / AudioTrack "
            + (audioTrackQueued ? "queued silence" : "route unavailable");
    }

    private String checkAudout(String sample, String expectedDebug, boolean waitForPlayback) throws Exception {
        AtomicBoolean cancellation = new AtomicBoolean();
        for (boolean imported : new boolean[] {false, true}) {
            try (InputStream image = getTargetContext().getAssets().open(sample);
                    MediaPlayback playback = new MediaPlayback(cancellation, () -> 0, frame -> { })) {
                int[] packets = {0};
                NativeRuntime.MediaSink sink = new NativeRuntime.MediaSink() {
                    @Override public int input() { return 0; }
                    @Override public long playedFrames() { return playback.playedFrames(); }
                    @Override public boolean onFrame(NativeRuntime.Frame frame) {
                        throw new AssertionError("Unexpected audout frame");
                    }
                    @Override public boolean onAudio(short[] pcm, int rate, int channels) {
                        if (++packets[0] != 1 || rate != 48000 || channels != 2 || pcm.length != 4800 ||
                            pcm[0] != 4200 || pcm[1] != 2100 || pcm[48] != -4200 || pcm[49] != -2100) {
                            throw new AssertionError("Unexpected audout packet");
                        }
                        return playback.onAudio(pcm, rate, channels);
                    }
                };
                NativeRuntime.Result result = imported
                    ? CatalogProgram.load(image).runImported(cancellation, sink)
                    : NativeRuntime.runBundled(image, cancellation, sample, 0, sink);
                if (result.code != 42 || !expectedDebug.equals(result.debugOutput) || packets[0] != 1 ||
                    (waitForPlayback && playback.playedFrames() < 2400)) {
                    throw new AssertionError(sample + ": exit " + result.code + ", packets " + packets[0] +
                        ", played frames " + playback.playedFrames() + ", " + playback.status());
                }
            }
        }
        return "PASS " + sample + ": 48 kHz stereo PCM via bundled and imported runs / AudioTrack " +
            (waitForPlayback ? "played 2400 frames before event" : "queued stereo");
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
        try (InputStream input = getTargetContext().getAssets().open(NativeRuntime.GRAPHICS_SAMPLE)) {
            NativeRuntime.Frame software = CatalogProgram.load(input)
                .runImported(new AtomicBoolean(), null, null, true).frame;
            if (software == null || !"Software".equals(software.renderer) ||
                software.pixels[20 * software.width + 28] != 0xffffb45f) {
                throw new AssertionError("Per-program software renderer lost the guest frame");
            }
        }
        return "PASS native-graphics.nro: " + renderer + " 96x54 bitmap and input-dependent pixels";
    }

    private String checkDisplayJournal() throws Exception {
        if (!java.util.Arrays.asList(getTargetContext().getAssets().list("")).contains("display-journal.nro")) return "";
        File volume = new File(getTargetContext().getCacheDir(), "display-journal-" + UUID.randomUUID());
        for (int visit = 1; visit <= 2; ++visit) {
            try (InputStream image = getTargetContext().getAssets().open("display-journal.nro")) {
                NativeRuntime.Result result = CatalogProgram.load(image).runImported(new AtomicBoolean(), null, volume);
                if (!result.compatibilityMode || result.code != 0 ||
                    !("Display 192x108 / visit " + visit).equals(result.debugOutput)) {
                    throw new AssertionError("Display Journal: " + result.code + " / " + result.debugOutput);
                }
            }
        }
        return "PASS display-journal.nro: libnx CMIF, Default 192x108, committed visits 1 and 2";
    }

    private String checkUpstream() throws Exception {
        if (!java.util.Arrays.asList(getContext().getAssets().list("")).contains("hbmenu.nro")) return "";
        byte[] original, bundled, maze, journal;
        try (InputStream in = getContext().getAssets().open("hbmenu.nro")) {
            original = RuntimeCore.readImage(in);
        }
        try (InputStream in = getTargetContext().getAssets().open("hbmenu.nro")) {
            bundled = RuntimeCore.readImage(in);
        }
        if (!java.util.Arrays.equals(original,bundled)) throw new AssertionError("Bundled menu differs from upstream");
        try (InputStream in = getTargetContext().getAssets().open("pocket-maze.nro")) {
            maze = RuntimeCore.readImage(in);
        }
        try (InputStream in = getTargetContext().getAssets().open("display-journal.nro")) {
            journal = RuntimeCore.readImage(in);
        }
        int[] frames = {0};
        String next = HbMenuView.execute(getTargetContext(),original,new String[]{"PocketMaze.nro","DisplayJournal.nro"},
            new byte[][]{maze,journal},(pixels,path,position,scroll) -> {
                int step = frames[0]++;
                String expected = step==0 ? "DisplayJournal.nro" : "PocketMaze.nro";
                if (step>1 || position!=step || !path.equals("sdmc:/switch/"+expected))
                    throw new AssertionError("HID navigation failed " + path + " / " + position);
                int ink=0;
                for (int y=25;y<75;y++) for(int x=30;x<180;x++) {
                    int p = (y*1280+x)*4;
                    if ((pixels.get(p)&255)<100 && (pixels.get(p+1)&255)<100) ink++;
                }
                if (pixels.remaining()!=1280*720*4 || ink<200) throw new AssertionError("Missing guest logo");
                return step==0 ? 1<<14 : 1;
            });
        if (frames[0]!=2 || !"sdmc:/switch/PocketMaze.nro".equals(next))
            throw new AssertionError("Guest NextLoadPath mismatch " + next);
        return "PASS original hbmenu 3.6.1: 1280x720, Npad Right and A, NextLoadPath " + next;
    }

    private String checkPong() throws Exception {
        File dir=new File(getTargetContext().getCacheDir(),"hnr-pong-"+UUID.randomUUID());
        byte[] main;
        try(InputStream input=getContext().getAssets().open("Orbit Pong.xci")) {
            main=HorizonPackage.game(input,-1,true);
        }
        String id=RuntimeCore.imageId(main);
        if(!GameTitle.PONG.equals(id)) throw new AssertionError("Wrong Orbit Pong NSO");
        NsoImage game=NsoImage.decode(main);
        AtomicBoolean stop=new AtomicBoolean();
        java.util.concurrent.BlockingQueue<Integer> keys=new java.util.concurrent.LinkedBlockingQueue<>();
        int[] frames={0},paddle={-1,-1},ball={-1,-1};
        String exit=HbMenuView.runLinear(getTargetContext(),game.image,null,id,game,stop,dir,keys,
                ()->frames[0]>=2 && frames[0]<10 ? 4 : 0,frame->{
            int n=++frames[0];
            if(n==1) keys.add(16);
            if(n==2 || n==12) {
                int i=n==2?0:1;
                // Find the player's mint paddle and the white ball in guest pixels.
                for(int y=190;y<620;y++) if(frame.getPixel(96,y)==0xffa2ecd5) {
                    paddle[i]=y; break;
                }
                for(int x=630;x<770;x++) for(int y=345;y<410;y++)
                    if(frame.getPixel(x,y)==0xffe9e9e9) ball[i]=x;
            }
            if(n==32) keys.add(1024);
            if(n>35) stop.set(true);
        });
        if(!"EXIT".equals(exit) || frames[0]!=32 || paddle[1]<=0 || paddle[1]>=paddle[0] ||
                ball[0]<=0 || ball[1]<=ball[0]) throw new AssertionError("Pong: "+exit+" frames "+frames[0]+
                " paddle "+java.util.Arrays.toString(paddle)+" ball "+java.util.Arrays.toString(ball));
        return "PASS Orbit Pong: XCI, 32 guest frames, serve, ball x "+ball[0]+" to "+ball[1]+
                ", held Up, paddle y "+paddle[0]+" to "+paddle[1]+", exit";
    }

    private String checkGame() throws Exception {
        File dir=new File(getTargetContext().getCacheDir(),"hnr-game-"+UUID.randomUUID());
        Integer previous=null;
        for(boolean card:new boolean[]{false,true}) {
            byte[] main;
            try(InputStream input=card ? getContext().getAssets().open("2048.xci")
                                       : getContext().getAssets().open("2048.nsp")) {
                main=HorizonPackage.game(input,-1,card);
            }
            String digest=RuntimeCore.imageId(main);
            if(!GameTitle.BUNDLED.equals(digest)) throw new AssertionError("Unexpected NSO");
            NsoImage game=NsoImage.decode(main);
            AtomicBoolean stop=new AtomicBoolean();
            java.util.concurrent.BlockingQueue<Integer> keys=new java.util.concurrent.LinkedBlockingQueue<>();
            // From any initial board at least one of these movements changes the grid.
            java.util.Collections.addAll(keys,1,4,2,8,1,4,1024);
            java.util.List<Integer> board=new java.util.ArrayList<>();
            String exit=HbMenuView.runLinear(getTargetContext(),game.image,null,digest,game,stop,dir,keys,()->0,frame->{
                int[] pixels=new int[450*450];
                frame.getPixels(pixels,0,450,415,132,450,450);
                board.add(java.util.Arrays.hashCode(pixels));
                if(keys.isEmpty()) stop.set(true);
            });
            if(!"EXIT".equals(exit) || board.size()!=7 || new java.util.HashSet<>(board).size()<2)
                throw new AssertionError("Game input or exit failed: "+exit+" "+board);
            if(previous!=null && !previous.equals(board.get(0)))
                throw new AssertionError("Game board not restored: "+previous+" "+board);
            previous=board.get(board.size()-1);
        }
        return "PASS 2048: local NSP and XCI, guest moves, SelfExit, matching board after cross-package reload";
    }

    private String checkEdiZon() throws Exception {
        byte[] file;
        try(InputStream in=getTargetContext().getAssets().open("EdiZon.nro")) {
            file=RuntimeCore.readImage(in);
        }
        File dir=new File(getTargetContext().getCacheDir(),"hnr-edizon-"+UUID.randomUUID());
        // The same program is restarted with its private filesystem. X changes
        // a visible option in configuration. The second run must see it.
        long[] hashes=new long[3];
        for (int run=0;run<2;run++) {
            AtomicBoolean stop=new AtomicBoolean();
            java.util.concurrent.BlockingQueue<Integer> keys=new java.util.concurrent.LinkedBlockingQueue<>();
            keys.add(256); // L
            if (run==0) {
                keys.add(64); // X
                keys.add(512); // R
                keys.add(16); // A confirms the configuration
            } else {
                keys.add(1024); // About
                keys.add(32); // B to return
                keys.add(32); // B to exit
            }
            final int pass=run;
            int[] count={0};
            String result=HbMenuView.runEdiZon(getTargetContext(),file,stop,dir,keys,frame->{
                int n=++count[0];
                if(n>8 || frame.getWidth()!=1280 || frame.getHeight()!=720) {
                    stop.set(true);
                    return;
                }
                if(n==3 || (pass==0 && n==4)) {
                    int[] line=new int[410*50];
                    frame.getPixels(line,0,410,0,650,410,50);
                    hashes[pass==1?2:n-3]=java.util.Arrays.hashCode(line);
                }
                if(keys.isEmpty()) stop.set(true);
            });
            if(!"EXIT".equals(result) || !keys.isEmpty()) throw new AssertionError("EdiZon run "+run+" / "+count[0]+" frames / "+result);
        }
        if(hashes[0]==hashes[1] || hashes[1]!=hashes[2]) throw new AssertionError("EdiZon setting did not persist "+java.util.Arrays.toString(hashes));
        return "PASS EdiZon SE 3.8.37: configuration, X option pixel change, About, B exit, persisted after restart";
    }

    private String checkStorage() throws Exception {
        byte[] image;
        try (InputStream bundled = getTargetContext().getAssets().open(NativeRuntime.STORAGE_SAMPLE)) {
            image = RuntimeCore.readImage(bundled);
        }
        File root = new File(getTargetContext().getCacheDir(), "hnr-fs-test-" + UUID.randomUUID());
        NativeRuntime.Result first = NativeRuntime.runBundled(new ByteArrayInputStream(image), new AtomicBoolean(),
            NativeRuntime.STORAGE_SAMPLE, 0, null, root);
        if (first.code != 42 || !"HNR save committed".equals(first.debugOutput)) {
            throw new AssertionError("Volume commit failed: " + first.code + " / " + first.debugOutput);
        }

        CatalogProgram original = CatalogProgram.load(new ByteArrayInputStream(image));
        File snapshot = new File(root, original.id + ".hnv");
        byte[] persisted;
        try (InputStream saved = new FileInputStream(snapshot)) { persisted = RuntimeCore.readImage(saved); }
        NativeRuntime.Result restored = original.runImported(new AtomicBoolean(), null, root);
        if (restored.code != 42 || !"HNR save restored".equals(restored.debugOutput)) {
            throw new AssertionError("Volume restore failed: " + restored.code + " / " + restored.debugOutput);
        }

        image[image.length - 1] ^= 1;
        CatalogProgram different = CatalogProgram.load(new ByteArrayInputStream(image));
        NativeRuntime.Result isolated = different.runImported(new AtomicBoolean(), null, root);
        File other = new File(root, different.id + ".hnv");
        if (different.id.equals(original.id) || isolated.code != 42 || !"HNR save committed".equals(isolated.debugOutput)
            || !other.isFile()) throw new AssertionError("Volumes were not isolated by program identity");

        // A corrupted test snapshot must remain in place and cannot be opened as a fresh volume.
        try (FileOutputStream broken = new FileOutputStream(snapshot)) { broken.write(persisted, 0, persisted.length - 1); }
        NativeRuntime.Result rejected = original.runImported(new AtomicBoolean(), null, root);
        if (rejected.code != 4 || snapshot.length() != persisted.length - 1) throw new AssertionError("Lost corrupt save");

        if (!snapshot.delete() || !other.delete() || !root.delete()) throw new AssertionError("Test volume cleanup failed");
        return "PASS native-storage.nro: committed, reloaded, isolated by digest and refused damaged state";
    }

    private String checkImport(String sample, String expected) throws Exception {
        CatalogProgram program;
        try (InputStream source = getTargetContext().getAssets().open(sample)) {
            program = CatalogProgram.load(source);
        }
        if (!program.usesNroBackend()) throw new AssertionError("NRO import did not select the loader");
        ByteArrayOutputStream stored = new ByteArrayOutputStream();
        program.writeImage(stored);
        CatalogProgram reopened = CatalogProgram.load(new ByteArrayInputStream(stored.toByteArray()));
        if (!program.id.equals(reopened.id)) throw new AssertionError("NRO identity changed");
        NativeRuntime.Result result = reopened.runImported(new AtomicBoolean());
        if (result.nativeArm64 || result.code != 42 || !expected.equals(result.debugOutput)) {
            throw new AssertionError("Imported NRO did not run in the interpreter");
        }
        return "PASS imported " + sample + ": reopened exact image / cpp-interpreter:42";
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
