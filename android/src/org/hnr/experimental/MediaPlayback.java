// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.SystemClock;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/** One worker-owned Android audio track for one guest media session. */
final class MediaPlayback implements NativeRuntime.MediaSink, NativeRuntime.ButtonEvents, AutoCloseable {
    private final AtomicBoolean cancelled;
    private final IntSupplier input;
    private final Consumer<NativeRuntime.Frame> frames;
    private java.util.concurrent.BlockingQueue<Integer> buttons;
    private AudioTrack track;
    private boolean failed;
    private long submittedSamples;
    private int sampleRate;
    private int channelCount;
    private String renderer;

    MediaPlayback(AtomicBoolean cancelled, IntSupplier input, Consumer<NativeRuntime.Frame> frames) {
        this.cancelled = cancelled;
        this.input = input;
        this.frames = frames;
    }

    void useButtons(java.util.concurrent.BlockingQueue<Integer> events) { buttons = events; }

    @Override public int waitButton() {
        if (buttons == null) return -1;
        try {
            while (!cancelled.get()) {
                Integer key = buttons.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (key != null) return key;
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            cancelled.set(true);
        }
        return -1;
    }

    @Override public int input() { return input.getAsInt(); }

    @Override public boolean onFrame(NativeRuntime.Frame frame) {
        if (cancelled.get()) return false;
        renderer = frame.renderer;
        frames.accept(frame);
        return true;
    }

    @Override public boolean onAudio(short[] samples, int rate, int channels) {
        if (cancelled.get() || failed) return false;
        if ((rate != 16000 || channels != 1) && (rate != 48000 || channels != 2)) return false;
        if (samples.length == 0 || samples.length % channels != 0) return false;
        if (track != null && (sampleRate != rate || channelCount != channels)) return false;
        try {
            if (track == null && !open(rate, channels)) {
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

    private boolean open(int rate, int channels) {
        sampleRate = rate;
        channelCount = channels;
        int mask = channels == 2 ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
        int minimum = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) return false;
        track = new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                .setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(Math.max(minimum, rate * channels * 2 / 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build();
        if (track.getState() != AudioTrack.STATE_INITIALIZED) return false;
        if (Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(1);
        track.play();
        return true;
    }

    @Override public long playedFrames() {
        if (track == null || failed) return 0;
        try {
            return Integer.toUnsignedLong(track.getPlaybackHeadPosition());
        } catch (IllegalStateException error) {
            failed = true;
            return 0;
        }
    }

    String status() {
        String video = renderer == null ? "" : "图形后端 " + renderer + "\n";
        if (failed) return video + "音频输出不可用";
        if (submittedSamples == 0) return video.trim();
        return video + "已送入音频设备 " + submittedSamples + " 个采样";
    }

    @Override public void close() {
        if (track == null) return;
        try {
            long deadline = SystemClock.elapsedRealtime() + 250;
            while (!failed && !cancelled.get() && SystemClock.elapsedRealtime() < deadline &&
                   playedFrames() < submittedSamples / channelCount) {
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
