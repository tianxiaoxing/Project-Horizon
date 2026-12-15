// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.util.Locale;

/** Samples the original Vulkan stream before any display interpolation. */
final class FrameMeter extends View {
    private static final long SECOND=1_000_000_000L, WINDOW=2*SECOND;
    private static final int LEFT=1<<16,RIGHT=1<<17;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long[] source=new long[512],output=new long[512];
    private final int[] markers=new int[512];
    private int pending;
    private final boolean smooth;
    private int next,out,held,action,pressCount;
    private long first,start;
    private String before;
    private final Runnable finish=this::finishAction;

    FrameMeter(Context context,boolean smooth) {
        super(context);
        this.smooth=smooth;
        setVisibility(GONE);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
    }

    void toggle() {
        setVisibility(getVisibility()==VISIBLE?GONE:VISIBLE);
    }

    synchronized void frame(boolean generatedStream) {
        long time=System.nanoTime();
        if (generatedStream) output[out++ & 511]=time;
        else {
            if (next==0) first=time;
            markers[next & 511]=pending;
            pending=0;
            source[next++ & 511]=time;
        }
    }

    synchronized void input(int bits,int lx,int ly,int rx,int ry) {
        int sticks=Math.max(Math.abs(lx),Math.abs(ly))>8192?LEFT:0;
        if (Math.max(Math.abs(rx),Math.abs(ry))>8192) sticks|=RIGHT;
        int active=(bits&(VirtualPad.X|VirtualPad.Y))|sticks;
        int down=active&~held;
        held=active;
        if (down==0 || first==0) return;
        pending|=down;
        long now=System.nanoTime();
        if (start!=0 && now>=start+WINDOW) finishAction();
        if (start==0) {
            start=now;
            before=summary(start-WINDOW,start);
            main.postDelayed(finish,2001);
        }
        action|=down;
        pressCount++;
    }

    private synchronized void finishAction() {
        main.removeCallbacks(finish);
        if (start==0) return;
        StringBuilder name=new StringBuilder();
        if ((action&VirtualPad.Y)!=0) name.append("Y ");
        if ((action&VirtualPad.X)!=0) name.append("X ");
        if ((action&LEFT)!=0) name.append("左摇杆 ");
        if ((action&RIGHT)!=0) name.append("右摇杆 ");
        RunReport.event(getContext(),"操作采样 · "+name+"× "+pressCount+" · 前后各 2 秒（原帧） · 前 "+before+
                " · 后 "+summary(start,start+WINDOW));
        start=0;
        action=pressCount=0;
    }

    void stop() { main.removeCallbacks(finish); }
    synchronized void resetSamples() {
        stop();
        next=out=held=action=pressCount=pending=0;
        first=start=0;
    }

    // Return the count of completed frames, and the longest gap clipped
    // to this interval. Account for time without any new submission.
    private static int count(long[] samples,int cursor,long since,long until) {
        int total=0;
        for(int i=1;i<=Math.min(cursor,samples.length);i++) {
            long t=samples[(cursor-i)&511];
            if(t<=since) break;
            if(t<=until) total++;
        }
        return total;
    }
    private long worst(long since,long until) {
        long last=until,peak=0;
        for(int i=1;i<=Math.min(next,source.length);i++) {
            long t=source[(next-i)&511];
            if(t<=since) break;
            if(t<=last) {peak=Math.max(peak,last-t);last=t;}
        }
        return Math.max(peak,last-since);
    }
    private String summary(long from,long to) {
        if (from<first) return "采样不足";
        int low=Integer.MAX_VALUE;
        for(long t=from;t<to;t+=SECOND/2)
            low=Math.min(low,count(source,next,t,t+SECOND/2));
        return String.format(Locale.ROOT,"%.1f 帧/秒，最慢半秒 %d 帧，最长 %.1f ms",
                count(source,next,from,to)*.5,low,worst(from,to)*1e-6);
    }

    @Override protected synchronized void onDraw(Canvas c) {
        long now=System.nanoTime();
        int fps=count(source,next,now-SECOND,now);
        long ms=first==0?0:Math.round(worst(Math.max(first,now-SECOND),now)*1e-6);
        int shown=count(output,out,now-SECOND,now);
        float w=getWidth(),h=getHeight(),unit=Math.min(h/48f,w/180f);
        paint.setColor(0xd50d1a20);
        c.drawRoundRect(0,0,w,h,unit*9,unit*9,paint);
        paint.setTextSize(unit*14);
        paint.setColor(0xff7af9df);
        c.drawText("原帧 "+fps,unit*8,h*.43f,paint);
        if(smooth) {
            paint.setColor(Color.WHITE);
            c.drawText("输出 "+shown,unit*66,h*.43f,paint);
        }
        paint.setTextAlign(Paint.Align.RIGHT);
        paint.setColor(ms>66?0xffff9874:0xffd1e1ed);
        c.drawText(ms+" ms",w-unit*8,h*.43f,paint);
        paint.setTextAlign(Paint.Align.LEFT);
        // Each bar measures one of the most recent 48 real-frame intervals.
        float stride=(w-unit*16)/48f;
        for(int i=1;i<=Math.min(next-1,48);i++) {
            float gap=(source[(next-i)&511]-source[(next-i-1)&511])*1e-6f;
            paint.setColor(gap>66?0xffff8667:gap>42?0xffffcf69:0xff53d4bd);
            float x=w-unit*8-stride*i;
            c.drawRect(x,h*.84f-h*.35f*Math.min(1,gap/90f),x+stride*.8f,h*.84f,paint);
            // Mark the interval containing the press, not a guessed animation start.
            int key=markers[(next-i)&511];
            if ((key&(VirtualPad.X|VirtualPad.Y))!=0) {
                paint.setColor((key&VirtualPad.X)!=0?0xff68bbff:0xffff95d0);
                c.drawCircle(x+stride*.4f,h*.913f,stride*.76f,paint);
            }
        }
        postInvalidateDelayed(250);
    }
}
