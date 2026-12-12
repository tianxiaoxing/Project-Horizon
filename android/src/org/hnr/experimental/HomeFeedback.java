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
    static final int MOVE=0, OK=1, BACK=2, ERROR=3, LAUNCH=4, RETURN=5;
    private static final String[] FILES={"move","ok","back","error","launch","return"};
    private final int[] samples=new int[FILES.length];
    private final SoundPool pool;
    private final AudioManager audio;
    private final SharedPreferences settings;
    private final View home;
    private int loaded;
    private boolean reported;

    HomeFeedback(View view) {
        home=view;
        Context c=view.getContext();
        settings=c.getSharedPreferences("desktop",0);
        audio=c.getSystemService(AudioManager.class);
        AudioAttributes attrs=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        pool=new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attrs).build();
        pool.setOnLoadCompleteListener((p,id,status)->{
            if(status!=0) {
                Log.w("HNR","Cue decode failed "+status);
                RunReport.event(c,"菜单音效解码失败 · "+status);
            } else loaded++;
        });
        for(int i=0;i<FILES.length;i++) {
            try(AssetFileDescriptor fd=c.getAssets().openFd("ui-"+FILES[i]+".wav")) {
                samples[i]=pool.load(fd,1);
            } catch(IOException e) {
                Log.w("HNR","Cue unavailable "+FILES[i],e);
                RunReport.event(c,"菜单音效资源不可用 · "+FILES[i]);
            }
        }
    }

    boolean enabled(String key) {return settings.getBoolean(key,true);}
    void toggle(String key) {
        settings.edit().putBoolean(key,!enabled(key)).apply();
        play(OK);
    }
    void play(int cue) {
        if(enabled("haptic")) {
            int feel=HapticFeedbackConstants.VIRTUAL_KEY;
            if(cue==MOVE) feel=HapticFeedbackConstants.CLOCK_TICK;
            else if(Build.VERSION.SDK_INT>=30) feel=cue==ERROR?HapticFeedbackConstants.REJECT:
                    cue==BACK || cue==RETURN?HapticFeedbackConstants.GESTURE_END:HapticFeedbackConstants.CONFIRM;
            home.performHapticFeedback(feel);
        }
        if(loaded==FILES.length && enabled("sound") && audio.getRingerMode()==AudioManager.RINGER_MODE_NORMAL) {
            int stream=pool.play(samples[cue],.72f,.72f,1,0,1f);
            if(!reported) {
                reported=true;
                RunReport.event(home.getContext(),"菜单音效已加载 "+loaded+" 项 · "+
                        (stream!=0?"系统已接受播放":"系统未接受播放"));
            }
        }
    }
    void close() { pool.release(); }
}
