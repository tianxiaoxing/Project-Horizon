// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.util.Locale;

/** The core reopens a normal file. Some Android providers grant only an
 * already-open descriptor. In that case retain one identical, private copy. */
final class RetailContent implements Closeable {
    interface Progress { void update(int percent) throws IOException; }
    final String path;
    private final ParcelFileDescriptor descriptor;
    private final File link;

    private RetailContent(ParcelFileDescriptor descriptor, File link, File source) {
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

    private static File copy(Context context,Uri uri,String ext,ParcelFileDescriptor fd,Progress progress)
            throws IOException,ErrnoException {
        File dir=folder(context);
        android.system.StructStat stat=Os.fstat(fd.getFileDescriptor());
        String id=RuntimeCore.imageId(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        File cache=new File(dir,id+"-"+stat.st_ino+"-"+stat.st_mtime+"-"+stat.st_size+ext);
        if(stat.st_mtime>0 && cache.isFile() && cache.length()==stat.st_size) return cache;
        File part=new File(dir,"import.part");
        File[] old=dir.listFiles();
        if(old!=null) for(File file:old) {
            if(file.getName().matches("[0-9a-f]{64}-.*[.](nsp|xci)") || file.equals(part))
                java.nio.file.Files.deleteIfExists(file.toPath());
        }
        if(dir.getUsableSpace()-64L*1024*1024<stat.st_size)
            throw new IOException("设备无法直接重开原文件，缓存空间不足");
        try {
            try(FileOutputStream out=new FileOutputStream(part)) {
                byte[] bytes=new byte[1024*1024];
                int last=-1;
                for(long pos=0;pos<stat.st_size;) {
                    int percent=(int)(pos*100.0/stat.st_size);
                    progress.update(percent==last ? -1 : percent);
                    last=percent;
                    int n=Os.pread(fd.getFileDescriptor(),bytes,0,
                        (int)Math.min(bytes.length,stat.st_size-pos),pos);
                    if(n<=0) throw new IOException("原文件已截断");
                    out.write(bytes,0,n);
                    pos+=n;
                }
                out.getFD().sync();
            }
            android.system.StructStat after=Os.fstat(fd.getFileDescriptor());
            if(after.st_size!=stat.st_size || after.st_mtime!=stat.st_mtime)
                throw new IOException("原文件发生变化，请重试");
            if(!part.setReadOnly() || !part.renameTo(cache)) throw new IOException("无法完成游戏缓存");
            return cache;
        } finally {
            java.nio.file.Files.deleteIfExists(part.toPath());
        }
    }

    static RetailContent open(Context context, Intent intent, Progress progress) throws IOException {
        Uri uri=intent.getData();
        String format=intent.getStringExtra("format");
        if (uri==null || !"content".equals(uri.getScheme()) ||
            !("NSP".equals(format) || "XCI".equals(format)))
            throw new IOException("游戏来源无效，请重新导入");
        ParcelFileDescriptor fd;
        try {
            fd=context.getContentResolver().openFileDescriptor(uri,"r");
        } catch (SecurityException | FileNotFoundException e) {
            throw new IOException("原文件已移动或读取权限失效，请重新导入",e);
        }
        if (fd==null) throw new IOException("无法打开游戏文件");
        File folder=folder(context);
        String ext="."+format.toLowerCase(Locale.ROOT);
        File link=new File(folder,"current"+ext);
        boolean linked=false,opened=false;
        try {
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法建立游戏读取目录");
            if (!OsConstants.S_ISREG(Os.fstat(fd.getFileDescriptor()).st_mode) || fd.getStatSize()<16)
                throw new IOException("需要可随机读取的本地游戏文件");
            // This directory belongs to :retail. A previous crashed process may
            // have left a dangling link. unlink never removes its target.
            java.nio.file.Files.deleteIfExists(link.toPath());
            File source=link;
            try {
                Os.symlink("/proc/self/fd/"+fd.getFd(),link.getPath());
                linked=true;
                Os.close(Os.open(link.getPath(),OsConstants.O_RDONLY,0));
            } catch(ErrnoException e) {
                if(e.errno!=OsConstants.EACCES && e.errno!=OsConstants.EPERM && e.errno!=OsConstants.ENOENT)
                    throw e;
                if(linked) java.nio.file.Files.deleteIfExists(link.toPath());
                linked=false;
                if(fd.getStatSize()>HorizonPackage.MAX_EXEFS) {
                    if(!"aarch64".equals(Os.uname().machine)) throw new IOException("完整游戏需要 ARM64 安卓设备");
                    if(!new File(system(context),"suyu/keys/prod.keys").isFile())
                        throw new IOException("缺少本机运行资料，尚未缓存游戏");
                }
                source=copy(context,uri,ext,fd,progress);
            }
            try (RandomAccessFile check=new RandomAccessFile(source,"r")) {
                long size=check.length();
                if(size!=fd.getStatSize()) throw new IOException("游戏文件长度发生变化");
                check.seek(size-1);
                check.readByte();
                check.seek("XCI".equals(format) ? 256 : 0);
                if(check.readInt()!=("XCI".equals(format)?0x48454144:0x50465330))
                    throw new IOException("原游戏包已变化或损坏");
            }
            opened=true;
            return new RetailContent(fd,linked?link:null,source);
        } catch (ErrnoException | SecurityException e) {
            throw new IOException("系统未允许直接读取，请从本机存储选择文件",e);
        } finally {
            if (!opened) {
                try { if (linked) java.nio.file.Files.deleteIfExists(link.toPath()); }
                finally { fd.close(); }
            }
        }
    }

    @Override public void close() throws IOException {
        try { if(link!=null) java.nio.file.Files.deleteIfExists(link.toPath()); }
        finally { descriptor.close(); }
    }
}
