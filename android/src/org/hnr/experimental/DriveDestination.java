// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import java.io.IOException;

final class DriveDestination {
    final Uri tree;
    final String path;
    DriveDestination(Context c) {
        Uri saved=GameFolder.current(c);
        String folder=c.getSharedPreferences("drives",0).getString("folder","");
        tree=folder.isEmpty() && saved!=null && GameFolder.writable(c,saved)?saved:null;
        path=tree!=null?DocumentsContract.getTreeDocumentId(tree):"Download/"+(folder.isEmpty()?"HNR/Games":folder)+"/";
    }
    DriveDestination(Uri tree,String path) {this.tree=tree;this.path=path;}

    static boolean valid(String name) {
        if(name.length()>120 || name.isEmpty()) return false;
        for(String part:name.split("/",-1))
            if(part.isEmpty() || part.startsWith(".") || part.matches("(?s).*[\\\\:*?\"<>|\\p{Cntrl}].*") ||
                    !part.equals(part.trim()) || part.endsWith(".")) return false;
        return true;
    }
    static Uri pending(Context c,String path,String name) throws IOException {
        if(Build.VERSION.SDK_INT<29) throw new CloudLibrary.Problem("安卓 10 以下请先授权本机游戏目录");
        if(path==null || !path.startsWith("Download/") || !path.endsWith("/") ||
                path.length()<=10 || !valid(path.substring(9,path.length()-1)))
            throw new CloudLibrary.Problem("下载目录无效");
        ContentResolver r=c.getContentResolver();
        Uri downloads=MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        try(Cursor cursor=r.query(downloads,new String[]{"_id"},"relative_path=? AND _display_name=? COLLATE NOCASE",
                new String[]{path,name},null)) {
            if(cursor==null) throw new IOException("Destination unavailable");
            if(cursor.moveToFirst()) throw new CloudLibrary.Problem("本机已有同名文件，已保留原文件");
        }
        ContentValues values=new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME,name);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,path);
        values.put(MediaStore.MediaColumns.MIME_TYPE,"application/octet-stream");
        values.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri pending=r.insert(downloads,values);
        if(pending!=null) {
            try {checkName(r,pending,name);}
            catch(IOException | RuntimeException failure) {
                if(r.delete(pending,null,null)!=1) RunReport.event(c,"下载临时条目未能清理");
                throw failure;
            }
        }
        return pending;
    }
    private static void checkName(ContentResolver r,Uri file,String name) throws IOException {
        try(Cursor row=r.query(file,new String[]{MediaStore.MediaColumns.DISPLAY_NAME},null,null,null)) {
            if(row==null || !row.moveToFirst() || !name.equals(row.getString(0)))
                throw new CloudLibrary.Problem("本机已有同名文件或系统不支持此文件名");
        }
    }
    static void publish(Context c,Uri file,String name) throws IOException {
        ContentResolver r=c.getContentResolver();
        checkName(r,file,name);
        ContentValues done=new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING,0);
        if(r.update(file,done,null,null)!=1) throw new IOException("Could not publish download");
    }
}
