// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
import android.view.animation.Transformation;
import java.io.*;
import java.nio.*;

/** Selected qlaunch 23.5.0 resources packaged by MenuAssets.py, never external input. */
final class MenuResources {
    private final Context context;
    final boolean available;

    MenuResources(Context context) {
        this.context=context;
        boolean installed=false;
        try(InputStream check=context.getAssets().open("Waiticon_Wait.bflan")) {
            installed=check.read()=='F';
        } catch(IOException e) { Log.i("HNR","Using standard desktop resources"); }
        available=installed;
    }
    private ByteBuffer load(String file) {
        try(InputStream in=context.getAssets().open(file)) {
            byte[] data=new byte[in.available()];
            new DataInputStream(in).readFully(data);
            return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        } catch(IOException e) { throw new IllegalStateException("Missing packaged resource "+file,e); }
    }
    // The selected masks are block-linear R8 or BC4. Address bytes inside a 64x8 GOB.
    private static int address(int x,int y,int stride,int block) {
        return 96+((y/(8*block))*stride+x/64)*512*block+(y/8%block)*512+
                (x%64/32)*256+(y%8/2)*64+(x%32/16)*32+(y%2)*16+x%16;
    }
    Bitmap mask(String name,int color) {
        ByteBuffer data=load(name+".brti");
        int w=data.getInt(36),h=data.getInt(40),block=1<<data.getInt(52);
        boolean bc=data.getInt(28)==0x1d01;
        int stride=((bc?(w+3)/4*8:w)+63)/64;
        int[] pixels=new int[w*h];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
            int a;
            if(!bc) a=data.get(address(x,y,stride,block))&255;
            else {
                long packed=data.getLong(address(x/4*8,y/4,stride,block));
                int lo=(int)packed&255,hi=(int)(packed>>8)&255;
                int i=(int)(packed>>>(16+3*(y%4*4+x%4)))&7;
                a=i==0?lo:i==1?hi:lo>hi?((8-i)*lo+(i-1)*hi)/7:
                        i<6?((6-i)*lo+(i-1)*hi)/5:i==6?0:255;
            }
            pixels[y*w+x]=(color&0xffffff)|(a<<24);
        }
        return Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
    }

    // FLPA X/Y use identical scale curves. FLTS drives the wait texture rotation.
    Animation motion(String name,boolean rotate) {
        ByteBuffer data=load(name+".bflan");
        int section=20+data.getInt(24);
        int duration=data.getShort(section+8);
        int pane=section+data.getInt(section+20);
        int transform=pane+data.getInt(pane+32);
        int track=transform+data.getInt(transform+8);
        int count=data.getShort(track+4),first=track+data.getInt(track+8);
        Animation animation=new Animation() {
            @Override protected void applyTransformation(float t,Transformation target) {
                float frame=t*duration;
                int p=first;
                while(p<first+12*(count-2) && frame>data.getFloat(p+12)) p+=12;
                float start=data.getFloat(p), span=data.getFloat(p+12)-start;
                float u=Math.min(1,Math.max(0,(frame-start)/span)),v=1-u;
                float value=(1+2*u)*v*v*data.getFloat(p+4)+(1+2*v)*u*u*data.getFloat(p+16)
                        +span*u*v*(v*data.getFloat(p+8)-u*data.getFloat(p+20));
                if(rotate) target.getMatrix().setRotate(-value,cx,cy);
                else target.getMatrix().setScale(value,value,cx,cy);
            }
            private float cx,cy;
            @Override public void initialize(int w,int h,int parentW,int parentH) {
                super.initialize(w,h,parentW,parentH);
                cx=w*.5f; cy=h*.5f;
            }
        };
        animation.setDuration(Math.round(duration*1000f/60));
        animation.setInterpolator(new LinearInterpolator());
        if(rotate) animation.setRepeatCount(Animation.INFINITE);
        return animation;
    }
}
