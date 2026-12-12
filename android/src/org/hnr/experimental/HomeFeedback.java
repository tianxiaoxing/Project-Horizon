// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.Build;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.View;
import java.io.IOException;

final class HomeFeedback {
    static final int MOVE=0, OK=1, BACK=2, ERROR=3, LAUNCH=4, RETURN=5, ON=6, OFF=7, DIALOG=8, SETTINGS=9;
    private static final String[] FILES={"move","ok","back","error","launch","return","on","off","dialog","settings"};
    private final int[] samples=new int[FILES.length];
    private final SoundPool pool;
    private final AudioManager audio;
    private final SharedPreferences settings;
    private final View home;
    private final boolean[] ready=new boolean[FILES.length];
    private final boolean original;
    private int loaded, pending=-1;
    private long queuedAt;
    private boolean closed;
    private boolean reported;

    HomeFeedback(View view,boolean original) {
        this.original=original;
        home=view;
        Context c=view.getContext();
        settings=c.getSharedPreferences("desktop",0);
        audio=c.getSystemService(AudioManager.class);
        AudioAttributes attrs=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        pool=new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attrs).build();
        pool.setOnLoadCompleteListener((p,id,status)->{
            if(closed) return;
            if(status!=0) {
                Log.w("HNR","Cue decode failed "+status);
                RunReport.event(c,"菜单音效解码失败 · "+status);
            } else {
                for(int i=0;i<samples.length;i++) if(samples[i]==id) {
                    ready[i]=true;
                    loaded++;
                    if(i==pending && android.os.SystemClock.uptimeMillis()-queuedAt<500 && enabled("sound"))
                        sound(i);
                    break;
                }
            }
        });
        for(int i=0;i<(original?FILES.length:6);i++) {
            try(AssetFileDescriptor fd=c.getAssets().openFd("ui-"+FILES[i]+".wav")) {
                samples[i]=pool.load(fd,1);
                if(samples[i]==0) throw new IOException("SoundPool rejected resource");
            } catch(IOException e) {
                Log.w("HNR","Cue unavailable "+FILES[i],e);
                RunReport.event(c,"菜单音效资源不可用 · "+FILES[i]);
            }
        }
    }

    boolean enabled(String key) {return settings.getBoolean(key,true);}
    void toggle(String key) {
        settings.edit().putBoolean(key,!enabled(key)).apply();
        play(enabled(key)?ON:OFF);
    }
    void play(int cue) {
        if(enabled("haptic")) {
            int feel=HapticFeedbackConstants.VIRTUAL_KEY;
            if(cue==MOVE) feel=HapticFeedbackConstants.CLOCK_TICK;
            else if(Build.VERSION.SDK_INT>=30) feel=cue==ERROR?HapticFeedbackConstants.REJECT:
                    cue==BACK || cue==RETURN?HapticFeedbackConstants.GESTURE_END:HapticFeedbackConstants.CONFIRM;
            home.performHapticFeedback(feel);
        }
        pending=-1;
        if(closed || !enabled("sound")) return;
        if(!original && cue>RETURN) cue=OK;
        if(ready[cue]) sound(cue);
        else {
            pending=cue;
            queuedAt=android.os.SystemClock.uptimeMillis();
        }
    }
    private void sound(int cue) {
        pending=-1;
        int stream=pool.play(samples[cue],1f,1f,1,0,1f);
        if(!reported || stream==0) {
            reported=true;
            RunReport.event(home.getContext(),description()+" · "+(stream!=0?"已提交播放":"播放请求失败"));
        }
    }
    private String description() {
        return (original?"qlaunch 原声":"HNR 音效")+" · 已加载 "+loaded+" · 媒体音量 "+
                audio.getStreamVolume(AudioManager.STREAM_MUSIC)+"/"+audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
    }
    String preview() {
        if(!enabled("sound")) return "菜单音效已关闭";
        reported=false;
        play(LAUNCH);
        return description();
    }
    void close() { closed=true; pool.release(); }
}
