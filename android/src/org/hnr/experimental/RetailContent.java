// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.system.StructStat;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.util.Locale;

/** The core reopens a normal file. Some Android providers grant only an
 * already-open descriptor. In that case retain one identical, private copy. */
final class RetailContent implements Closeable {
    private static native String driverBlocker();
    interface Progress { void update(int percent) throws IOException; }
    final String path;
    private final AssetFileDescriptor descriptor;
    private final File link;

    private RetailContent(AssetFileDescriptor descriptor, File link, File source) {
        this.descriptor=descriptor;
        this.link=link;
        path=source.getAbsolutePath();
    }

    static File system(Context c) { return new File(c.getFilesDir(),"switch/system"); }

    private static File folder(Context c) { return new File(c.getCacheDir(),"game-source"); }

    static void discard(Context c,String id) throws IOException {
        File[] files=folder(c).listFiles();
        if(files==null) return;
        for(File file:files)
            if(file.getName().startsWith(id+"-")) java.nio.file.Files.deleteIfExists(file.toPath());
    }

    // Some providers return an offset into another file or a pipe. The full
    // core must never see bytes outside the selected document. Cache only the
    // specified stream and only reuse a file with stable, matching metadata.
    private static File copy(Context context,Uri uri,String ext,AssetFileDescriptor asset,Progress progress)
            throws IOException,ErrnoException {
        File dir=folder(context);
        StructStat stat=Os.fstat(asset.getFileDescriptor());
        long size=asset.getLength();
        boolean regular=OsConstants.S_ISREG(stat.st_mode);
        if(size<0 || size>HorizonPackage.MAX_EXEFS) {
            if(!"aarch64".equals(Os.uname().machine)) throw new IOException("完整游戏需要 ARM64 安卓设备");
            if(!new File(system(context),"suyu/keys/prod.keys").isFile())
                throw new IOException("缺少本机运行资料，尚未缓存游戏");
            String error=driverBlocker();
            if(error!=null) throw new IOException(error);
        }
        String id=RuntimeCore.imageId(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        File cache=new File(dir,id+"-"+stat.st_ino+"-"+stat.st_mtime+"-"+asset.getStartOffset()+"-"+size+ext);
        boolean reuse=regular && size>0 && stat.st_ino!=0 && stat.st_mtime>0;
        if(reuse && cache.isFile() && cache.length()==size) return cache;
        File part=new File(dir,"import.part");
        File[] previous=dir.listFiles();
        try(InputStream stream=asset.createInputStream()) {
            stage(stream,part,size,ext,previous,progress);
            if(regular) {
                StructStat after=Os.fstat(asset.getFileDescriptor());
                if(after.st_size!=stat.st_size || after.st_mtime!=stat.st_mtime)
                    throw new IOException("原文件发生变化，请重试");
            }
            if(!part.setReadOnly() || !part.renameTo(cache)) throw new IOException("无法完成游戏缓存");
            return cache;
        } finally {
            java.nio.file.Files.deleteIfExists(part.toPath());
        }
    }

    static void stage(InputStream source,File part,long size,String ext,File[] previous,Progress progress)
            throws IOException {
        final long reserve=64L*1024*1024;
        byte[] buffer=new byte[1024*1024];
        int prefix=".xci".equals(ext)?260:16;
        DataInputStream in=new DataInputStream(source);
        in.readFully(buffer,0,prefix);
        if(!validPrefix(buffer,ext)) throw new IOException("原游戏包已变化或损坏");
        progress.update(size>0?0:-2);
        // Do not evict an intact cached game when opening a stale link, or
        // when the new game would not fit even with that cache removed.
        long available=part.getParentFile().getUsableSpace();
        if(previous!=null) for(File file:previous)
            if(cached(file,part)) available+=file.length();
        if(available-reserve<Math.max(size,prefix)) throw new IOException("设备无法直接重开原文件，缓存空间不足");
        if(previous!=null) for(File file:previous)
            if(cached(file,part)) java.nio.file.Files.deleteIfExists(file.toPath());
        try(FileOutputStream out=new FileOutputStream(part)) {
            out.write(buffer,0,prefix);
            long pos=prefix, nextSpaceCheck=0;
            int last=0;
            while(size<0 || pos<size) {
                int n=in.read(buffer,0,size<0?buffer.length:(int)Math.min(buffer.length,size-pos));
                if(n<0) break;
                if(n==0) throw new IOException("读取游戏文件无进展");
                if(pos>=nextSpaceCheck) {
                    if(part.getParentFile().getUsableSpace()<reserve+n) throw new IOException("缓存空间不足");
                    nextSpaceCheck=pos+16L*1024*1024;
                }
                pos+=n;
                int percent=size>0?(int)(pos*100.0/size):-2;
                progress.update(percent==last ? -1 : percent);
                last=percent;
                out.write(buffer,0,n);
            }
            if(size>=0 && pos!=size) throw new IOException("原文件已截断");
            out.getFD().sync();
        }
    }

    private static boolean validPrefix(byte[] bytes,String ext) {
        java.nio.ByteBuffer buf=java.nio.ByteBuffer.wrap(bytes);
        return ".xci".equals(ext)?buf.getInt(256)==0x48454144:buf.getInt(0)==0x50465330;
    }

    private static boolean cached(File file,File part) {
        return file.equals(part) || file.getName().matches("[0-9a-f]{64}-.*[.](nsp|xci)");
    }

    static RetailContent open(Context context, Intent intent, Progress progress) throws IOException {
        Uri uri=intent.getData();
        String format=intent.getStringExtra("format");
        if (uri==null || !"content".equals(uri.getScheme()) ||
            !("NSP".equals(format) || "XCI".equals(format)))
            throw new IOException("游戏来源无效，请重新导入");
        AssetFileDescriptor asset;
        try {
            asset=context.getContentResolver().openAssetFileDescriptor(uri,"r");
        } catch (SecurityException | FileNotFoundException e) {
            throw new IOException("原文件已移动或读取权限失效，请重新导入",e);
        }
        if (asset==null) throw new IOException("无法打开游戏文件");
        ParcelFileDescriptor fd=asset.getParcelFileDescriptor();
        File folder=folder(context);
        String ext="."+format.toLowerCase(Locale.ROOT);
        File link=new File(folder,"current"+ext);
        boolean linked=false,opened=false;
        try {
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法建立游戏读取目录");
            StructStat stat=Os.fstat(fd.getFileDescriptor());
            long size=asset.getLength();
            if(size>=0 && size<("XCI".equals(format)?260:16))
                throw new IOException("原游戏文件已截断");
            // Direct access is valid only if reopening the descriptor exposes
            // exactly the document. A stale symlink never owns its target.
            java.nio.file.Files.deleteIfExists(link.toPath());
            if(OsConstants.S_ISREG(stat.st_mode) && asset.getStartOffset()==0 && size==stat.st_size) {
                try {
                    Os.symlink("/proc/self/fd/"+fd.getFd(),link.getPath());
                    linked=true;
                    Os.close(Os.open(link.getPath(),OsConstants.O_RDONLY,0));
                } catch(ErrnoException e) {
                    if(e.errno!=OsConstants.EACCES && e.errno!=OsConstants.EPERM && e.errno!=OsConstants.ENOENT)
                        throw e;
                    if(linked) java.nio.file.Files.deleteIfExists(link.toPath());
                    linked=false;
                }
            }
            File source=linked?link:copy(context,uri,ext,asset,progress);
            try (RandomAccessFile check=new RandomAccessFile(source,"r")) {
                if(size>=0 && check.length()!=size) throw new IOException("游戏文件长度发生变化");
                check.seek(check.length()-1);
                check.readByte();
                check.seek(0);
                byte[] prefix=new byte["XCI".equals(format)?260:16];
                check.readFully(prefix);
                if(!validPrefix(prefix,ext)) throw new IOException("原游戏包已变化或损坏");
            }
            opened=true;
            return new RetailContent(asset,linked?link:null,source);
        } catch (ErrnoException | SecurityException e) {
            throw new IOException("系统未允许直接读取，请从本机存储选择文件",e);
        } finally {
            if (!opened) {
                try { if (linked) java.nio.file.Files.deleteIfExists(link.toPath()); }
                finally { asset.close(); }
            }
        }
    }

    @Override public void close() throws IOException {
        try { if(link!=null) java.nio.file.Files.deleteIfExists(link.toPath()); }
        finally { descriptor.close(); }
    }
}
