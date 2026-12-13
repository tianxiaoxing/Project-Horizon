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

/** The core reopens a normal file. Some Android providers grant only an
 * already-open descriptor. In that case retain one identical, private copy. */
final class RetailContent implements Closeable {
    private static native String driverBlocker();
    static native String driverSummary();
    static native String surfaceProbe();
    interface Progress { void update(int percent) throws IOException; }
    final String path;
    private final AssetFileDescriptor descriptor;
    private final File cleanup;

    private RetailContent(AssetFileDescriptor descriptor, File cleanup, File source) {
        this.descriptor=descriptor;
        this.cleanup=cleanup;
        path=source.getAbsolutePath();
    }

    private RetailContent(AssetFileDescriptor asset,boolean card) {
        descriptor=asset;
        cleanup=null;
        path=(card?"xci-fd:":"nsp-fd:")+asset.getParcelFileDescriptor().getFd();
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
    private static File copy(File dir,Uri uri,String ext,AssetFileDescriptor asset,InputStream stream,
                             HorizonPackage.Pfs index,Progress progress) throws IOException,ErrnoException {
        StructStat stat=Os.fstat(asset.getFileDescriptor());
        long size=asset.getLength();
        boolean regular=OsConstants.S_ISREG(stat.st_mode);
        boolean expand=index!=null && index.compressed!=0;
        String id=RuntimeCore.imageId(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        File cache=new File(dir,id+"-"+stat.st_ino+"-"+stat.st_mtime+"-"+asset.getStartOffset()+"-"+size+
                (expand?"-expanded":"")+ext);
        boolean reuse=regular && size>0 && stat.st_ino!=0 && stat.st_mtime>0;
        if(reuse && cache.isFile() && (expand?cache.length()>=index.header.length:cache.length()==size))
            return cache;
        File part=new File(dir,"import.part");
        File[] previous=dir.listFiles();
        try {
            if(expand) {
                progress.update(-3);
                reserve(part,previous,Math.max(16384,size));
                Nsz.expand(index,stream,size,part,progress);
            } else {
                stage(index==null?stream:index.replay(stream),part,size,ext,previous,progress);
            }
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

    private static void reserve(File part,File[] previous,long bytes) throws IOException {
        long available=part.getParentFile().getUsableSpace();
        if(previous!=null) for(File file:previous)
            if(cached(file,part)) available+=file.length();
        if(available-64L*1024*1024<bytes) throw new IOException("设备需要本机缓存，存储空间不足");
        if(previous!=null) for(File file:previous)
            if(cached(file,part)) java.nio.file.Files.deleteIfExists(file.toPath());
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
        reserve(part,previous,Math.max(size,prefix));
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
        boolean home="QLaunch".equals(format) && uri==null && !intent.hasExtra("update");
        if (!home && (uri==null || !"content".equals(uri.getScheme()) ||
            !("NSP".equals(format) || "NSZ".equals(format) || "XCI".equals(format))))
            throw new IOException("游戏来源无效，请重新导入");
        boolean phone=intent.getIntExtra("graphics",0)==PhoneRuntime.MODE;
        if(!phone && !java.util.Arrays.asList(android.os.Build.SUPPORTED_64_BIT_ABIS).contains("arm64-v8a"))
            throw new IOException("兼容模式需要 ARM64 安卓设备");
        String gpu=phone?null:driverBlocker();
        if(!phone) RunReport.local(context,driverSummary());
        try {
            RetailKeys.prepare(system(context));
            RetailFirmware.recover(system(context));
            RunReport.local(context,"启动复查通过 · "+RunReport.configuration(context));
        } catch(RetailKeys.Invalid e) {
            throw new IOException(gpu==null ? e.getMessage() : e.getMessage()+" · "+gpu,e);
        } catch(IOException | SecurityException e) {
            throw new IOException("无法读取或更新本机运行资料",e);
        }
        if(gpu!=null) throw new IOException(gpu);
        if(home) {
            File program=RetailFirmware.homeProgram(system(context));
            if(program==null) throw new IOException("未安装可识别的 qlaunch 23.5.0，请导入固件");
            RunReport.local(context,"qlaunch 23.5.0 · 系统程序 NCA · "+program.length()+" 字节");
            return new RetailContent(null,null,program);
        }
        return openDocument(context,uri,format,folder(context),false,phone,progress);
    }

    static String checkNvn(Context context,FileInputStream source,boolean card) {
        String result;
        Runtime vm=Runtime.getRuntime();
        long max=vm.maxMemory(), remaining=max-vm.totalMemory()+vm.freeMemory();
        try {
            result=NvnProgram.verify(source,new File(system(context),"suyu/keys/prod.keys"),card);
            if(result.equals(NvnProgram.UNKNOWN)) return result;
        } catch(OutOfMemoryError exhausted) {
            // This optional probe must release its mapping and let normal launch proceed.
            result="未执行 · 验证期间应用内存分配失败";
        } catch(IOException | java.security.GeneralSecurityException | RuntimeException | LinkageError failure) {
            // Never copy file names, key data or arbitrary exception text to the journal.
            String reason=failure.getMessage();
            if(failure instanceof IOException && reason!=null && (reason.startsWith("ExeFS ") ||
                    reason.startsWith("本机配置") || reason.startsWith("NSO0 ") ||
                    reason.equals(NvnProgram.UNKNOWN) || reason.startsWith("当前包无匹配")))
                result="未执行 · "+reason;
            else result="未执行 · 读取或验证失败 · "+failure.getClass().getSimpleName();
        }
        return result+" · 分块读取 · 开始时应用堆可用 "+(remaining>>20)+"/"+(max>>20)+" MiB";
    }

    // Run the isolated check once on a supported program. Never count it as a
    // launch, a guest frame, or the combined base and update running together.
    void probeBeforePlay(Context context,boolean card,boolean patch) {
        String key=patch?"update110":"base";
        android.content.SharedPreferences state=context.getSharedPreferences("nvn-0331",0);
        if(state.getBoolean(key,false)) return;
        try(FileInputStream in=new FileInputStream(path)) {
            String result=checkNvn(context,in,card);
            if(result.equals(NvnProgram.UNKNOWN)) return;
            RunReport.local(context,"HNR NVN → Vulkan · 独立验证，非游戏首帧 · "+result);
            if(result.contains(" · 通过 · ")) state.edit().putBoolean(key,true).apply();
        } catch(IOException | SecurityException error) {
            RunReport.local(context,"独立 NVN 验证未执行 · 无法重新打开程序源");
        }
    }

    static RetailContent openUpdate(Context context,Intent intent,Progress progress) throws IOException {
        String value=intent.getStringExtra("update");
        if(value==null) return null;
        Uri uri=Uri.parse(value);
        if(!"content".equals(uri.getScheme()) || uri.equals(intent.getData()))
            throw new IOException("请选择与游戏匹配的 NSP 更新包");
        // Opening an update must never evict or retarget the active base NSP.
        File dir=new File(context.getCacheDir(),"game-update");
        return openDocument(context,uri,"NSP",dir,true,intent.getIntExtra("graphics",0)==PhoneRuntime.MODE,progress);
    }

    private static RetailContent openDocument(Context context,Uri uri,String format,File folder,
                                              boolean temporary,boolean phone,Progress progress) throws IOException {
        AssetFileDescriptor asset;
        try {
            asset=context.getContentResolver().openAssetFileDescriptor(uri,"r");
        } catch (SecurityException | FileNotFoundException e) {
            throw new IOException("原文件已移动或读取权限失效，请重新导入",e);
        }
        if (asset==null) throw new IOException("无法打开游戏文件");
        ParcelFileDescriptor fd=asset.getParcelFileDescriptor();
        String ext="XCI".equals(format)?".xci":".nsp";
        File link=new File(folder,"current"+ext);
        boolean linked=false,opened=false;
        File cleanup=null;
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
                // Only complete, uncompressed documents can be borrowed. Keep
                // the FD alive until the engine has released its RomFS views.
                if(phone) {
                    boolean card=".xci".equals(ext);
                    boolean direct=card;
                    if(!card) {
                        // dup shares the file position. Rewind before the NSZ
                        // decoder or the mobile loader starts using the file.
                        Os.lseek(fd.getFileDescriptor(),0,OsConstants.SEEK_SET);
                        try(InputStream probe=new ParcelFileDescriptor.AutoCloseInputStream(
                                ParcelFileDescriptor.dup(fd.getFileDescriptor()))) {
                            HorizonPackage.Pfs index=new HorizonPackage.Pfs(probe,size);
                            if(!temporary && index.updateOnly) throw new IOException("仅发现更新票据，请长按本体封面选择游戏更新");
                            direct=index.compressed==0;
                            if(direct) RunReport.local(context,(temporary?"更新包":"本体")+" · "+index.summary());
                        }
                        Os.lseek(fd.getFileDescriptor(),0,OsConstants.SEEK_SET);
                    }
                    if(direct) {
                        byte[] prefix=new byte[card?260:16];
                        int pos=0;
                        while(pos<prefix.length) {
                            int count=Os.pread(fd.getFileDescriptor(),prefix,pos,prefix.length-pos,pos);
                            if(count<=0) throw new IOException("原游戏文件已截断");
                            pos+=count;
                        }
                        String container=card?"XCI":"NSP";
                        if(!validPrefix(prefix,ext) || Os.pread(fd.getFileDescriptor(),prefix,0,1,size-1)!=1)
                            throw new IOException("无法读取 "+container+" 文件头或末尾");
                        // Only retire a reproducible copy of this exact document.
                        String id=RuntimeCore.imageId(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        File old=new File(folder,id+"-"+stat.st_ino+"-"+stat.st_mtime+"-0-"+size+ext);
                        if(old.isFile() && old.length()==size)
                            RunReport.event(context,old.delete()?"已释放同一文件的旧版缓存副本":"旧版文件缓存仍占用空间");
                        RunReport.local(context,(temporary?"更新包":"本体")+" · "+container+" · "+size+" 字节 · 只读文件描述符直读");
                        opened=true;
                        return new RetailContent(asset,card);
                    }
                }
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
            File source=link;
            boolean expanded=false;
            if(!linked || ".nsp".equals(ext)) {
                // A linked file gets a separate read handle so the document
                // descriptor stays alive until the core has released it.
                try(InputStream in=linked?new FileInputStream(link):asset.createInputStream()) {
                    HorizonPackage.Pfs index=".nsp".equals(ext)?new HorizonPackage.Pfs(in,size):null;
                    if(index!=null) {
                        RunReport.local(context,(temporary?"更新包":"本体")+" · "+index.summary());
                        if(!temporary && index.updateOnly) throw new IOException("只检测到更新票据，请长按本体封面选择游戏更新");
                        expanded=index.compressed>0;
                    }
                    if(!linked || expanded) {
                        source=copy(folder,uri,ext,asset,in,index,progress);
                        if(linked) {
                            java.nio.file.Files.deleteIfExists(link.toPath());
                            linked=false;
                        }
                    }
                }
            }
            if(linked || temporary) cleanup=source;
            try (RandomAccessFile check=new RandomAccessFile(source,"r")) {
                if(!expanded && size>=0 && check.length()!=size) throw new IOException("游戏文件长度发生变化");
                check.seek(check.length()-1);
                check.readByte();
                check.seek(0);
                byte[] prefix=new byte["XCI".equals(format)?260:16];
                check.readFully(prefix);
                if(expanded) {
                    try(InputStream decoded=new FileInputStream(source)) {
                        HorizonPackage.Pfs ready=new HorizonPackage.Pfs(decoded,check.length());
                        if(ready.compressed!=0 || ready.archives==0) throw new IOException("NSZ 解压后目录校验未通过");
                    }
                }
                if(!validPrefix(prefix,ext))
                    throw new IOException(temporary ? "请选择 NSP 格式的更新包" : "原游戏包已变化或损坏");
            }
            RunReport.event(context,(temporary?"更新包":"本体")+" · "+format+" · "+source.length()+
                    " 字节 · "+(expanded?"NSZ 已还原并校验":linked?"只读原文件":"本机缓存"));
            opened=true;
            return new RetailContent(asset,cleanup,source);
        } catch (ErrnoException | SecurityException e) {
            throw new IOException("系统未允许直接读取，请从本机存储选择文件",e);
        } finally {
            if (!opened) {
                try {
                    if(cleanup!=null) java.nio.file.Files.deleteIfExists(cleanup.toPath());
                    else if(linked) java.nio.file.Files.deleteIfExists(link.toPath());
                }
                finally { asset.close(); }
            }
        }
    }

    @Override public void close() throws IOException {
        try { if(cleanup!=null) java.nio.file.Files.deleteIfExists(cleanup.toPath()); }
        finally { if(descriptor!=null) descriptor.close(); }
    }
}
