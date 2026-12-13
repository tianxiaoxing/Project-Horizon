// SPDX-License-Identifier: MIT
package org.hnr.experimental;

/** All times use nanoseconds on the presentation worker. */
final class FramePacing {
    private static final long PERIOD=16_666_667L;
    private long nextTick,lastSource;
    private double interval;
    private int samples;
    private boolean direct;

    // Advance a deadline instead of skipping a fixed number of vsyncs.
    // 90 and 144 Hz displays do not divide evenly into 60 Hz.
    boolean due(long now) {
        if (now+1_500_000L < nextTick) return false;
        if (nextTick==0 || now-nextTick>=PERIOD-1_500_000L) nextTick=now;
        nextTick+=PERIOD;
        return true;
    }

    void source(long now) {
        long elapsed=now-lastSource;
        if (lastSource==0 || elapsed<=0 || elapsed>110_000_000L) {
            direct=false;
            samples=0;
            interval=0;
        } else {
            // Average arrivals, not quantized vsync times. Use different entry
            // and exit thresholds so occasional missed ticks don't toggle modes.
            samples=Math.min(8,samples+1);
            interval+=(elapsed-interval)/samples;
            if (samples>=5 && interval<=20_000_000L) direct=true;
            else if (interval>=23_000_000L) direct=false;
        }
        lastSource=now;
    }

    boolean direct() {return direct;}
    int steps() {
        if (direct || interval==0) return 1;
        return Math.min(4,Math.max(1,(int)Math.floor(interval/PERIOD+.85)));
    }
}
