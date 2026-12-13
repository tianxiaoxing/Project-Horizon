// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class RetailLibrary {
    private static SharedPreferences links(Context c) {
        return c.getSharedPreferences("original-titles",Context.MODE_PRIVATE);
    }

    private static GameTitle entry(Uri uri,String label) {
        String id=RuntimeCore.imageId(uri.toString().getBytes(StandardCharsets.UTF_8));
        return new GameTitle(id,label.substring(3),label.substring(0,3),uri);
    }

    static void restore(Context c,List<GameTitle> titles) {
        for(Map.Entry<String,?> link:links(c).getAll().entrySet()) {
            Uri uri=Uri.parse(link.getKey());
            String label=String.valueOf(link.getValue());
            if("content".equals(uri.getScheme()) && label.length()>3 &&
                    (label.startsWith("NSP") || label.startsWith("NSZ") || label.startsWith("XCI")))
                titles.add(0,entry(uri,label));
        }
    }

    static GameTitle document(Uri uri,String filename) {
        String format=filename.substring(filename.length()-3).toUpperCase(Locale.ROOT);
        String name=filename.substring(0,Math.min(filename.length()-4,64))
                .replaceAll("[\\p{Cntrl}\\p{Cf}]","").trim();
        return entry(uri,format+(name.isEmpty()?format:name));
    }

    static boolean media(GameTitle game) {
        return game.source!=null && "media".equals(game.source.getAuthority());
    }

    static void downloaded(Context c,Uri uri,String name) throws IOException {
        GameTitle game=document(uri,name);
        if(!links(c).edit().putString(uri.toString(),game.format+game.title).commit())
            throw new CloudLibrary.Problem("下载已完成，但桌面条目保存失败");
    }

    static GameTitle remember(Context c,Uri uri,String filename,List<GameTitle> titles,boolean keep) throws IOException {
        if(!"content".equals(uri.getScheme())) throw new IOException("请选择本机游戏文件");
        SharedPreferences prefs=links(c);
        if(!prefs.contains(uri.toString()) && GameFolder.individual(titles)>=MainActivity.CAPACITY)
            throw new IOException("游戏库已满，请长按移除不再使用的游戏");
        GameTitle game=document(uri,filename);
        String format=game.format;
        // Re-selecting a document explicitly refreshes even a coarse timestamp.
        RetailContent.discard(c,game.id);
        if(!keep) return game;
        try {
            c.getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch(SecurityException e) {
            throw new IOException("无法保留读取权限，请使用本机文件选择器",e);
        }
        if(!prefs.edit().putString(uri.toString(),format+game.title).commit()) {
            forget(c,game);
            throw new IOException("无法保存游戏条目");
        }
        return game;
    }

    static Uri update(Context c,GameTitle game) {
        String uri=c.getSharedPreferences("game-updates",0).getString(game.id,null);
        return uri==null?null:Uri.parse(uri);
    }

    static void setUpdate(Context c,GameTitle game,Uri file) throws IOException {
        SharedPreferences prefs=c.getSharedPreferences("game-updates",0);
        Uri previous=update(c,game);
        if(file!=null) {
            if(!"content".equals(file.getScheme()) || file.equals(game.source))
                throw new IOException("请另选 NSP 或 NSZ 更新包");
            try {
                c.getContentResolver().takePersistableUriPermission(file,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch(SecurityException e) {
                throw new IOException("更新包的读取权限无法保留，请从本机目录选择",e);
            }
        }
        prefs.edit().putString(game.id,file==null?null:file.toString()).apply();
        if(previous!=null && !prefs.getAll().containsValue(previous.toString()) &&
                !links(c).contains(previous.toString())) release(c,previous);
    }

    private static void release(Context c,Uri uri) {
        try {
            c.getContentResolver().releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch(SecurityException revoked) {
            android.util.Log.i("HNR","Document access was already revoked");
        }
    }

    static void forget(Context c,GameTitle game) {
        try { RetailContent.discard(c,game.id); }
        catch(IOException e) { android.util.Log.w("HNR","Could not discard private game cache",e); }
        if(!links(c).contains(game.source.toString())) return;
        links(c).edit().remove(game.source.toString()).apply();
        if(!media(game) && !c.getSharedPreferences("game-updates",0).getAll().containsValue(game.source.toString()))
            release(c,game.source);
    }
}
