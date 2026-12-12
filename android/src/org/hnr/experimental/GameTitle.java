// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.util.*;

final class GameTitle {
    // Only bundled homebrew uses these IDs and its own input profiles.
    static final String BUNDLED="029459b2493cf4197743adb6c76fad06888b696166f904280c3d10327cf10444";
    static final String PONG="d3a4ca0db6aeb05b364c64738944b141d0c18bbd0b13d3ff456b6b9507135d40";
    final String id, title, format;
    final boolean builtIn;
    final android.net.Uri source;
    GameTitle(String id,String title,String format,boolean builtIn) {
        this(id,title,format,builtIn,null);
    }
    GameTitle(String id,String title,String format,boolean builtIn,android.net.Uri source) {
        this.source=source;
        this.id=id;
        this.title=title;
        this.format=format;
        this.builtIn=builtIn;
    }
    static GameTitle imported(String name, byte[] nso) {
        int suffix=name.length()-4;
        String label=name.substring(0,Math.min(suffix,64)).replaceAll("[\\p{Cntrl}\\p{Cf}]","").trim();
        return new GameTitle(RuntimeCore.imageId(nso),label.isEmpty()?"Homebrew":label,
                name.substring(suffix+1).toUpperCase(Locale.ROOT),false);
    }
    static void restore(Context c,List<GameTitle> titles) {
        Map<String,?> all=c.getSharedPreferences("game-library",0).getAll();
        for(String key:new TreeSet<>(all.keySet())) {
            String label=String.valueOf(all.get(key));
            if(key.matches("[0-9a-f]{64}") && label.length()>3)
                titles.add(new GameTitle(key,label.substring(3),label.substring(0,3),false));
        }
        if(!all.containsKey(PONG)) titles.add(new GameTitle(PONG,"Orbit Pong","XCI",true));
        if(!all.containsKey(BUNDLED)) titles.add(0,new GameTitle(BUNDLED,"2048","NSP",true));
        RetailLibrary.restore(c,titles);
    }
    Bitmap cover(Context c) {
        if (BUNDLED.equals(id)) {
            try(InputStream input=c.getAssets().open("2048.jpg")) {
                return BitmapFactory.decodeStream(input);
            } catch(IOException e) { throw new IllegalStateException(e); }
        }
        Bitmap art=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(art);
        if(PONG.equals(id)) {
            canvas.drawColor(0xff0c1017);
            Paint paddle=new Paint(Paint.ANTI_ALIAS_FLAG);
            paddle.setColor(0xffa2ecd5);
            canvas.drawRoundRect(30,102,43,171,6,6,paddle);
            paddle.setColor(0xffffae87);
            canvas.drawRoundRect(213,42,226,111,6,6,paddle);
            paddle.setColor(Color.WHITE);
            canvas.drawCircle(144,96,13,paddle);
            paddle.setTextSize(25);
            paddle.setTypeface(Typeface.DEFAULT_BOLD);
            paddle.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("ORBIT PONG",128,220,paddle);
            for(int i=0;i<4;i++) {
                paddle.setAlpha(170-i*40);
                canvas.drawCircle(119-i*17,110+i*10,7-i,paddle);
            }
            return art;
        }
        canvas.drawColor(Color.HSVToColor(new float[]{Integer.parseInt(id.substring(0,4),16)%360,.64f,.69f}));
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(Color.WHITE);
        p.setTextSize(92);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        canvas.drawText(title.substring(0,title.offsetByCodePoints(0,1)),128,148,p);
        p.setTextSize(24);
        canvas.drawText(format,128,212,p);
        return art;
    }
}
