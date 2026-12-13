// SPDX-License-Identifier: MIT
package org.hnr.experimental;

public final class FramePacingTest {
    public static void main(String[] args) {
        for (int hz : new int[]{48,60,72,90,120,144,165}) {
            FramePacing p=new FramePacing();
            int n=0;
            for(int i=0;i<hz*20;i++) if(p.due(1_000_000_000L+i*1_000_000_000L/hz)) n++;
            if (Math.abs(n-20*Math.min(60,hz))>1) throw new AssertionError(hz+" Hz, "+n+" ticks");
        }
        FramePacing p=new FramePacing();
        long now=1_000_000_000L;
        for(int hz:new int[]{30,60,30,20,60}) {
            for(int i=0;i<80;i++) p.source(now+=1_000_000_000L/hz+(i%2==0?1:-1)*1_500_000);
            if (p.direct()!=(hz==60) || p.steps()!=60/hz) throw new AssertionError("rate "+hz);
        }
        p.source(now+500_000_000L);
        if(p.direct() || p.steps()!=1) throw new AssertionError("stale history after a long pause");
        System.out.println("Frame pacing OK: 48/60/72/90/120/144/165 Hz, mixed rates and pause");
    }
}
