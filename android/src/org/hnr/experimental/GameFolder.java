// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;

/** A single persisted SAF tree. Children use its grant and never own a grant. */
final class GameFolder {
    private static final String[] FIELDS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
    private static final int READ=Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final int WRITE=Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final String PREF="game-folder";
    final List<GameTitle> found=new ArrayList<>();
    int updates, skipped, duplicates, covers, invalidCovers;
    boolean limited;

    static Uri current(Context c) {
        String value=c.getSharedPreferences(PREF,0).getString("uri",null);
        return value==null?null:Uri.parse(value);
    }
    static boolean scanned(GameTitle g) {
        return g.source!=null && DocumentsContract.isTreeUri(g.source);
    }
    static long individual(List<GameTitle> titles) {
        return titles.stream().filter(g->!scanned(g)).count();
    }
    static String identity(Context c,Uri uri) {
        return DocumentsContract.isDocumentUri(c,uri)
                ? uri.getAuthority()+"/"+DocumentsContract.getDocumentId(uri):uri.toString();
    }
    static boolean writable(Context c,Uri root) {
        for(android.content.UriPermission grant:c.getContentResolver().getPersistedUriPermissions())
            if(grant.getUri().equals(root) && grant.isWritePermission()) return true;
        return false;
    }
    static void release(Context c,Uri uri) {
        try { c.getContentResolver().releasePersistableUriPermission(uri,writable(c,uri)?READ|WRITE:READ); }
        catch(SecurityException e) { android.util.Log.i("HNR","Folder permission already revoked"); }
    }
    static GameFolder scan(Context c,Uri root,List<GameTitle> games,int grantFlags) throws IOException {
        Uri old=current(c);
        boolean change=!Objects.equals(old,root);
        GameFolder result=new GameFolder();
        boolean acquired=false;
        try {
            if(root!=null) {
                if(!DocumentsContract.isTreeUri(root)) throw new IOException("Invalid tree");
                if(change || grantFlags!=0) {
                    c.getContentResolver().takePersistableUriPermission(root,READ|(grantFlags&WRITE));
                    acquired=change;
                }
                result.read(c,root,games);
            }
            if(change) {
                if(!c.getSharedPreferences(PREF,0).edit().putString("uri",root==null?null:root.toString()).commit())
                    throw new IOException("Saving folder failed");
                acquired=false;
                if(old!=null) release(c,old);
            }
            return result;
        } finally {
            if(acquired) release(c,root);
        }
    }
    private void read(Context c,Uri root,List<GameTitle> games) throws IOException {
        Set<String> seen=new HashSet<>(), existing=new HashSet<>();
        for(GameTitle g:games) if(g.source!=null && !scanned(g)) existing.add(identity(c,g.source));
        ArrayDeque<String> queue=new ArrayDeque<>();
        queue.add(DocumentsContract.getTreeDocumentId(root));
        Map<GameTitle,Uri> artwork=new HashMap<>();
        int count=0;
        while(!queue.isEmpty()) {
            String folder=queue.remove();
            if(!seen.add(folder)) continue;
            Map<String,Uri> pictures=new HashMap<>();
            Map<GameTitle,String> stems=new HashMap<>();
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(root,folder);
            try(Cursor rows=c.getContentResolver().query(children,FIELDS,null,null,null)) {
                if(rows==null || rows.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))
                    throw new IOException("Folder unavailable");
                while(rows.moveToNext()) {
                    if(++count>20000 || found.size()>=256) { limited=true; break; }
                    String id=rows.getString(0),filename=rows.getString(1);
                    if(id==null || filename==null) continue;
                    if(Document.MIME_TYPE_DIR.equals(rows.getString(2))) { queue.add(id); continue; }
                    String name=filename.toLowerCase(Locale.ROOT);
                    if(name.endsWith(".jpg") || name.endsWith(".png") || name.endsWith(".webp")) {
                        pictures.put(name.substring(0,name.lastIndexOf('.')),DocumentsContract.buildDocumentUriUsingTree(root,id));
                        continue;
                    }
                    if(!name.endsWith(".xci") && !name.endsWith(".nsp") && !name.endsWith(".nsz")) continue;
                    Uri uri=DocumentsContract.buildDocumentUriUsingTree(root,id);
                    if(!existing.add(identity(c,uri))) { duplicates++; continue; }
                    long size=rows.isNull(3)?-1:rows.getLong(3);
                    try(InputStream raw=c.getContentResolver().openInputStream(uri)) {
                        if(raw==null) throw new IOException("No stream");
                        PushbackInputStream in=new PushbackInputStream(raw,HorizonPackage.PREFIX);
                        String format=HorizonPackage.identify(in,name);
                        if("NSP".equals(format)) {
                            HorizonPackage.Pfs pfs=new HorizonPackage.Pfs(in,size);
                            if(pfs.updateOnly) { updates++; continue; }
                            if(pfs.archives+pfs.compressed==0 && !pfs.files.containsKey("main")) { skipped++; continue; }
                            format=pfs.format();
                        } else if(!"XCI".equals(format)) { skipped++; continue; }
                        GameTitle game=RetailLibrary.document(uri,HorizonPackage.gameName(filename,format));
                        if(c.getSharedPreferences("excluded-games",0).getBoolean(game.id,false)) continue;
                        found.add(game);
                        stems.put(game,name.substring(0,name.length()-4));
                    } catch(IOException | SecurityException invalid) { skipped++; }
                }
            } catch(IOException | SecurityException e) {
                if(seen.size()==1) throw e;
                skipped++;
            }
            for(Map.Entry<GameTitle,String> entry:stems.entrySet()) {
                Uri pic=pictures.get(entry.getValue());
                if(pic!=null) artwork.put(entry.getKey(),pic);
            }
            if(limited) break;
        }
        covers=embeddedCovers(c,found);
        for(Map.Entry<GameTitle,Uri> entry:artwork.entrySet()) {
            if(entry.getKey().cover!=null) continue;
            try {
                entry.getKey().cover=cover(c,entry.getValue(),found.size()>48?160:384);
                covers++;
            } catch(IOException | SecurityException e) { invalidCovers++; }
        }
        found.sort(Comparator.comparing(g->g.title,String.CASE_INSENSITIVE_ORDER));
    }
    // Seek just the metadata partition on regular files. Do not spool a
    // forward-only cloud stream to find a cover, and never block launch on art.
    static int embeddedCovers(Context c,List<GameTitle> games) {
        int loaded=0, failures=0;
        TitleIcon reader;
        try { reader=new TitleIcon(new File(RetailContent.system(c),"suyu/keys/prod.keys")); }
        catch(IOException e) { RunReport.event(c,"封面 · 读取本机配置失败"); return 0; }
        if(!reader.available()) return 0;
        for(GameTitle game:games) {
            if(game.source==null) continue;
            try(android.content.res.AssetFileDescriptor asset=c.getContentResolver().openAssetFileDescriptor(game.source,"r")) {
                if(asset==null || asset.getLength()<3072) continue;
                try(FileInputStream in=asset.createInputStream()) {
                    byte[] bytes=reader.read(in.getChannel(),asset.getStartOffset(),asset.getLength(),"XCI".equals(game.format));
                    if(reader.displayTitle()!=null) game.embeddedTitle=reader.displayTitle();
                    if(bytes==null) continue;
                    BitmapFactory.Options opt=new BitmapFactory.Options();
                    opt.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
                    if(opt.outWidth!=256 || opt.outHeight!=256) { failures++; continue; }
                    opt.inJustDecodeBounds=false;
                    opt.inSampleSize=games.size()>48?2:1;
                    Bitmap image=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
                    if(image==null) { failures++; continue; }
                    game.cover=image;
                    loaded++;
                }
            } catch(IOException | SecurityException | java.security.GeneralSecurityException | UnsupportedOperationException error) {
                failures++;
            }
        }
        if(loaded+failures>0) RunReport.event(c,"游戏内嵌封面 "+loaded+" · 读取异常 "+failures);
        return loaded;
    }

    // Decode only a same-stem sibling of a recognized game, on the scan worker.
    private static Bitmap cover(Context c,Uri pic,int side) throws IOException {
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        try(InputStream in=c.getContentResolver().openInputStream(pic)) {
            BitmapFactory.decodeStream(in,null,options);
        }
        if(options.outWidth<1 || options.outHeight<1 || options.outWidth>16384 || options.outHeight>16384)
            throw new IOException("Invalid cover dimensions");
        options.inJustDecodeBounds=false;
        int longest=Math.max(options.outWidth,options.outHeight);
        options.inSampleSize=1;
        while(longest/options.inSampleSize>=side*2) options.inSampleSize*=2;
        try(InputStream in=c.getContentResolver().openInputStream(pic)) {
            Bitmap image=BitmapFactory.decodeStream(in,null,options);
            if(image==null) throw new IOException("Invalid cover");
            return android.media.ThumbnailUtils.extractThumbnail(image,side,side);
        }
    }

    String summary() {
        return "目录游戏 "+found.size()+" 款"+(covers==0?"":" · 封面 "+covers)+
                (invalidCovers==0?"":" · 无效封面 "+invalidCovers)+(duplicates==0?"":" · 已收录 "+duplicates)+
                (updates==0?"":" · 更新包 "+updates)+(skipped==0?"":" · 跳过 "+skipped)+
                (limited?" · 已达扫描上限，请选择较小的目录":"");
    }
}
