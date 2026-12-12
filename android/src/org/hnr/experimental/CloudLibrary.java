// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A remote DocumentsProvider is responsible for its own login and network transport. */
final class CloudLibrary {
    private static final String[] FIELDS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
    private static final int READ=Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final String PREF="cloud-library";

    static final class Item {
        final Uri uri;
        final String name;
        final long length;
        final boolean directory;
        Item(Uri uri,String name,long length,boolean directory) {
            this.uri=uri;this.name=name;this.length=length;this.directory=directory;
        }
        String label() {
            return directory?"▸  "+name:name+(length<0?"":"     "+size(length));
        }
    }
    static String size(long n) {
        if(n<1048576) return Math.max(1,(n+1023)/1024)+" KiB";
        return n>=1073741824L?String.format(Locale.ROOT,"%.2f GiB",n/1073741824.):
                String.format(Locale.ROOT,"%.1f MiB",n/1048576.);
    }
    static Uri current(Context c) {
        String uri=c.getSharedPreferences(PREF,0).getString("tree",null);
        return uri==null?null:Uri.parse(uri);
    }
    static Uri folder(Uri root) {
        return DocumentsContract.buildDocumentUriUsingTree(root,DocumentsContract.getTreeDocumentId(root));
    }
    static void connect(Context c,Uri tree) throws IOException {
        Uri old=current(c);
        if(tree!=null) {
            if(tree.equals(GameFolder.current(c))) throw new IOException("Same destination");
            c.getContentResolver().takePersistableUriPermission(tree,READ);
        }
        if(!c.getSharedPreferences(PREF,0).edit().putString("tree",tree==null?null:tree.toString()).commit()) {
            if(tree!=null && !tree.equals(old)) GameFolder.release(c,tree);
            throw new IOException("Cloud preference");
        }
        if(old!=null && !old.equals(tree)) GameFolder.release(c,old);
    }
    static boolean extension(String name) {
        String n=name.toLowerCase(Locale.ROOT);
        return n.endsWith(".nsp") || n.endsWith(".xci") || n.endsWith(".nsz");
    }
    static List<Item> list(Context c,Uri parent) throws IOException {
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(parent,DocumentsContract.getDocumentId(parent));
        ArrayList<Item> result=new ArrayList<>();
        try(Cursor rows=c.getContentResolver().query(children,FIELDS,null,null,null)) {
            if(rows==null || rows.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING) ||
                    rows.getExtras().getString(DocumentsContract.EXTRA_ERROR)!=null)
                throw new IOException("Listing unavailable");
            while(rows.moveToNext()) {
                String id=rows.getString(0),name=rows.getString(1);
                boolean dir=Document.MIME_TYPE_DIR.equals(rows.getString(2));
                if(id==null || name==null || (!dir && !extension(name))) continue;
                result.add(new Item(DocumentsContract.buildDocumentUriUsingTree(parent,id),name,
                        rows.isNull(3)?-1:rows.getLong(3),dir));
            }
        }
        result.sort(Comparator.comparing((Item i)->!i.directory).thenComparing(i->i.name,String.CASE_INSENSITIVE_ORDER));
        return result;
    }
    interface Progress { void show(long bytes,long size); }
    static final class Problem extends IOException { Problem(String message) { super(message); } }

    static long download(Context c,Item game,Uri root,AtomicBoolean cancel,Progress progress) throws IOException {
        try(android.content.res.AssetFileDescriptor asset=c.getContentResolver().openAssetFileDescriptor(game.uri,"r")) {
            if(asset==null) throw new Problem("无法打开网盘文件");
            long size=game.length<0?asset.getLength():game.length;
            if(asset.getLength()>=0 && asset.getLength()!=size) throw new Problem("网盘文件大小有变化，请刷新后重试");
            try(InputStream in=asset.createInputStream()) {
                return transfer(c,game.name,size,root,null,in,cancel,progress);
            }
        }
    }
    static void validateTarget(Context c,Uri root,String name) throws IOException {
        if(!extension(name) || name.matches("(?s).*[\\\\/\\p{Cntrl}].*") || name.startsWith("."))
            throw new Problem("请选择名称完整的 XCI、NSP 或 NSZ 文件");
        Uri destination=root==null?null:folder(root);
        if(root!=null) {
            for(Item item:list(c,destination))
                if(item.name.equalsIgnoreCase(name)) throw new Problem("目标目录已有同名文件，已保留原文件");
        }
    }

    static final class Header {
        InputStream stream;
        String format;
        boolean update;
        Header(InputStream source,String name,long total) throws IOException {
            PushbackInputStream input=new PushbackInputStream(source,HorizonPackage.PREFIX);
            stream=input;
            try {
                format=HorizonPackage.identify(input,name.toLowerCase(Locale.ROOT));
                if("NSP".equals(format)) {
                    HorizonPackage.Pfs index=new HorizonPackage.Pfs(input,total);
                    format=index.format();
                    update=index.updateOnly;
                    stream=index.replay(input);
                } else if(!"XCI".equals(format)) throw new Problem("文件类型不支持");
            } catch(IOException bad) { throw new Problem("未收到完整游戏文件头，请检查网盘下载权限和文件格式"); }
        }
    }

    static long transfer(Context c,String name,long total,Uri root,String path,InputStream source,
                         AtomicBoolean cancel,Progress progress) throws IOException {
        ContentResolver resolver=c.getContentResolver();
        Uri destination=root==null?null:folder(root);
        validateTarget(c,root,name);
        long written=0;
        Uri temp=null;
        try {
            Header header=new Header(source,name,total);
            InputStream stream=header.stream;
            String format=header.format;
            boolean update=header.update;
            if(cancel.get()) throw new InterruptedIOException();
            temp=root==null?DriveDestination.pending(c,path,name):
                    DocumentsContract.createDocument(resolver,destination,"application/octet-stream",
                            "HNR-"+UUID.randomUUID()+".part");
            if(temp==null) throw new Problem("无法在目标目录新建文件");
            try(OutputStream out=resolver.openOutputStream(temp,"w")) {
                if(out==null) throw new IOException("No output stream");
                byte[] buffer=new byte[512*1024];
                long previous=0;
                for(int n;(n=stream.read(buffer))!=-1;) {
                    if(cancel.get()) throw new InterruptedIOException();
                    if(n<=0 || (total>=0 && n>total-written)) throw new Problem("网盘文件长度异常");
                    out.write(buffer,0,n);
                    written+=n;
                    long now=android.os.SystemClock.elapsedRealtime();
                    if(now-previous>=350) { progress.show(written,total); previous=now; }
                }
            }
            if(total>=0 && total!=written) throw new Problem("传输提前结束，文件长度不符");
            if(cancel.get()) throw new InterruptedIOException();
            try(android.content.res.AssetFileDescriptor check=resolver.openAssetFileDescriptor(temp,"r")) {
                if(check==null || check.getLength()!=written) throw new Problem("本机写入长度校验失败");
            }
            if(cancel.get()) throw new InterruptedIOException();
            if(root==null) {
                DriveDestination.publish(c,temp,name);
                Uri saved=temp;
                temp=null;
                if(!update) RetailLibrary.downloaded(c,saved,HorizonPackage.gameName(name,format));
            } else {
                if(DocumentsContract.renameDocument(resolver,temp,name)==null)
                    throw new Problem("本机目录不支持文件改名");
                temp=null;
            }
            return written;
        } finally {
            if(temp!=null) {
                try {
                    boolean deleted=root==null?resolver.delete(temp,null,null)>0:DocumentsContract.deleteDocument(resolver,temp);
                    if(!deleted) RunReport.event(c,"下载临时文件未清理");
                } catch(IOException | RuntimeException e) { RunReport.event(c,"下载临时文件清理失败"); }
            }
        }
    }
}
