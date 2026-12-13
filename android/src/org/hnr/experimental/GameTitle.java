// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import java.util.*;

final class GameTitle {
    // Only these homebrew test fixtures need special input profiles.
    static final String BUNDLED="029459b2493cf4197743adb6c76fad06888b696166f904280c3d10327cf10444";
    static final String PONG="d3a4ca0db6aeb05b364c64738944b141d0c18bbd0b13d3ff456b6b9507135d40";
    final String id, title, format;
    android.graphics.Bitmap cover;
    String embeddedTitle;
    String displayName() { return embeddedTitle==null?title:embeddedTitle; }
    final android.net.Uri source;
    GameTitle(String id,String title,String format,android.net.Uri source) {
        this.source=source;
        this.id=id;
        this.title=title;
        this.format=format;
    }
    static GameTitle imported(String name, byte[] nso) {
        int suffix=name.length()-4;
        String label=name.substring(0,Math.min(suffix,64)).replaceAll("[\\p{Cntrl}\\p{Cf}]","").trim();
        return new GameTitle(RuntimeCore.imageId(nso),label.isEmpty()?"Homebrew":label,
                name.substring(suffix+1).toUpperCase(Locale.ROOT),null);
    }
    static void restore(Context c,List<GameTitle> titles) {
        Map<String,?> all=c.getSharedPreferences("game-library",0).getAll();
        for(String key:new TreeSet<>(all.keySet())) {
            String label=String.valueOf(all.get(key));
            if(key.matches("[0-9a-f]{64}") && label.length()>3)
                titles.add(new GameTitle(key,label.substring(3),label.substring(0,3),null));
        }
        RetailLibrary.restore(c,titles);
    }
}
