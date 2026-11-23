// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/** One worker-owned Android audio track for one guest media session. */
final class MediaPlayback implements NativeRuntime.MediaSink, AutoCloseable {
    private static final int SAMPLE_RATE = 16000;
    private final AtomicBoolean cancelled;
    private final IntSupplier input;
    private final Consumer<NativeRuntime.Frame> frames;
    private AudioTrack track;
    private boolean failed;
    private long submittedSamples;
    private String renderer;

    MediaPlayback(AtomicBoolean cancelled, IntSupplier input, Consumer<NativeRuntime.Frame> frames) {
        this.cancelled = cancelled;
        this.input = input;
        this.frames = frames;
    }

    @Override public int input() { return input.getAsInt(); }

    @Override public boolean onFrame(NativeRuntime.Frame frame) {
        if (cancelled.get()) return false;
        renderer = frame.renderer;
        frames.accept(frame);
        return true;
    }

    @Override public boolean onAudio(short[] samples) {
        if (cancelled.get() || failed) return false;
        try {
            if (track == null && !open()) {
                failed = true;
                return false;
            }
            long deadline = SystemClock.elapsedRealtime() + 350;
            int offset = 0;
            while (offset < samples.length && !cancelled.get()) {
                int count = track.write(samples, offset, samples.length - offset, AudioTrack.WRITE_NON_BLOCKING);
                if (count < 0 || SystemClock.elapsedRealtime() >= deadline) {
                    failed = true;
                    return false;
                }
                if (count == 0) {
                    SystemClock.sleep(5);
                } else {
                    offset += count;
                    submittedSamples += count;
                }
            }
            return offset == samples.length;
        } catch (RuntimeException error) {
            failed = true;
            return false;
        }
    }

    private boolean open() {
        int minimum = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) return false;
        track = new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(Math.max(minimum, 12800))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build();
        if (track.getState() != AudioTrack.STATE_INITIALIZED) return false;
        track.play();
        return true;
    }

    String status() {
        String video = renderer == null ? "" : "图形后端 " + renderer + "\n";
        return video + (failed ? "音频输出不可用" : "已送入音频设备 " + submittedSamples + " 个采样");
    }

    @Override public void close() {
        if (track == null) return;
        try {
            long deadline = SystemClock.elapsedRealtime() + 250;
            while (!failed && !cancelled.get() && SystemClock.elapsedRealtime() < deadline &&
                   Integer.toUnsignedLong(track.getPlaybackHeadPosition()) < submittedSamples) {
                SystemClock.sleep(5);
            }
            track.pause();
            track.flush();
        } catch (IllegalStateException ignored) {
            // A disconnected or uninitialized track still needs release.
        } finally {
            track.release();
        }
    }
}
