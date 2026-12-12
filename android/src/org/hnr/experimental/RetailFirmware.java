// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

/** Local system content only. Never unpack archive paths or touch user NAND. */
final class RetailFirmware {
    private static final Pattern NCA=Pattern.compile("[0-9a-f]{32}(?:\\.cnmt)?\\.nca");
    private static final long LIMIT=1024L*1024*1024;
    private static final String CURRENT="registered", STAGE=".hnr-incoming", PREVIOUS=".hnr-previous";

    static final class Invalid extends IOException {
        Invalid(String message) { super(message); }
    }
    interface Progress { void update(int percent); }

    private static File contents(File system) {
        return new File(system,"suyu/nand/system/Contents");
    }

    private static void move(File from,File to) throws IOException {
        Files.move(from.toPath(),to.toPath(),StandardCopyOption.ATOMIC_MOVE);
    }

    private static File[] files(File dir) throws IOException {
        File[] list=dir.listFiles();
        if(list==null) throw new Invalid("无法检查固件目录");
        for(File f:list) {
            if(!NCA.matcher(f.getName()).matches() || !Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS))
                throw new Invalid("系统内容目录包含其他文件，已保留原目录");
        }
        return list;
    }

    private static void clear(File dir) throws IOException {
        if(!dir.exists()) return;
        for(File file:files(dir)) Files.delete(file.toPath());
        Files.delete(dir.toPath());
    }

    // Recover a process interruption between the two directory renames.
    static void recover(File system) throws IOException {
        File root=contents(system),installed=new File(root,CURRENT),previous=new File(root,PREVIOUS);
        if(previous.isDirectory() && !installed.exists()) move(previous,installed);
        clear(previous);
        clear(new File(root,STAGE));
        Files.deleteIfExists(new File(root,".hnr-firmware.zip").toPath());
    }

    static int install(File system,InputStream in,Progress progress) throws IOException {
        File root=contents(system);
        if(!root.isDirectory() && !root.mkdirs()) throw new Invalid("无法创建固件目录");
        recover(system);
        File installed=new File(root,CURRENT),stage=new File(root,STAGE),previous=new File(root,PREVIOUS);
        File archive=new File(root,".hnr-firmware.zip");
        if(installed.exists()) files(installed);
        if(!stage.mkdir()) throw new Invalid("无法建立固件临时目录");
        try {
            byte[] buffer=new byte[256*1024];
            try(OutputStream out=new FileOutputStream(archive)) {
                long total=0;
                for(int n;(n=in.read(buffer))!=-1;) {
                    total+=n;
                    if(n==0 || total>LIMIT) throw new Invalid("固件压缩包读取失败或超过 1 GiB");
                    out.write(buffer,0,n);
                }
            }
            int count=unpack(archive,stage,buffer,progress);
            if(installed.exists()) move(installed,previous);
            try { move(stage,installed); }
            catch(IOException e) {
                if(previous.exists()) move(previous,installed);
                throw e;
            }
            clear(previous);
            return count;
        } finally {
            clear(stage);
            Files.deleteIfExists(archive.toPath());
        }
    }

    private static int unpack(File archive,File stage,byte[] buffer,Progress progress) throws IOException {
        MessageDigest digest;
        try { digest=MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException e) { throw new AssertionError(e); }
        try(ZipFile zip=new ZipFile(archive)) {
            if(zip.size()<2 || zip.size()>4096) throw new Invalid("固件条目数量无效");
            Set<String> ids=new HashSet<>();
            long total=0;
            int metadata=0,percent=0;
            Enumeration<? extends ZipEntry> entries=zip.entries();
            while(entries.hasMoreElements()) {
                ZipEntry entry=entries.nextElement();
                String name=entry.getName().toLowerCase(Locale.ROOT);
                if(!NCA.matcher(name).matches() || !ids.add(name.substring(0,32)))
                    throw new Invalid("请选择根目录中仅含独立 NCA 文件的固件 ZIP");
                if(name.endsWith(".cnmt.nca")) metadata++;
                long size=entry.getSize();
                if(size<0xc00 || size>LIMIT-total) throw new Invalid("固件内容大小无效");
                total+=size;
                if(size+64L*1024*1024>stage.getUsableSpace()) throw new Invalid("安装固件的存储空间不足");
                CRC32 crc=new CRC32();
                try(InputStream source=zip.getInputStream(entry);
                    FileOutputStream out=new FileOutputStream(new File(stage,name))) {
                    long written=0;
                    for(int n;(n=source.read(buffer))!=-1;) {
                        written+=n;
                        if(n==0 || written>size) throw new Invalid("固件条目长度错误");
                        digest.update(buffer,0,n);
                        crc.update(buffer,0,n);
                        out.write(buffer,0,n);
                    }
                    if(written!=size || crc.getValue()!=entry.getCrc()) throw new Invalid("固件条目校验失败");
                }
                byte[] hash=digest.digest();
                for(int i=0;i<16;i++)
                    if((hash[i]&255)!=Integer.parseInt(name.substring(2*i,2*i+2),16))
                        throw new Invalid("固件内容与文件标识不匹配");
                int next=100*ids.size()/zip.size();
                if(next!=percent) {
                    progress.update(next);
                    percent=next;
                }
            }
            if(metadata==0 || metadata==ids.size()) throw new Invalid("固件缺少元数据或主体内容");
            return ids.size();
        }
    }
}
