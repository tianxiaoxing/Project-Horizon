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

    // Content IDs of qlaunch (0100000000001000) verified in both supplied
    // 23.5.0 archives. Other versions remain installable but aren't guessed.
    private static final String HOME_PROGRAM="10807cc70767137a5e26e277e430e28d.nca";
    private static final String HOME_META="8f33bc0529a5c4184cc4c02c94469666.cnmt.nca";

    static File homeProgram(File system) {
        File dir=new File(contents(system),CURRENT);
        File app=new File(dir,HOME_PROGRAM);
        return app.length()==17372160L && new File(dir,HOME_META).length()==3584L ? app : null;
    }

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
        // The supplied archive mixes UTF-8 names with legacy unflagged
        // names. Only ASCII NCA basenames and the ASCII directory matter.
        try(ZipFile zip=new ZipFile(archive,java.nio.charset.StandardCharsets.ISO_8859_1)) {
            if(zip.size()<2 || zip.size()>8192) throw new Invalid("固件条目数量无效");
            // Also accept the Switch23.5.0 folder inside the integration ZIP.
            // Never extract unrelated files or use archive paths on disk.
            List<ZipEntry> selected=new ArrayList<>();
            String folder=null;
            Enumeration<? extends ZipEntry> entries=zip.entries();
            while(entries.hasMoreElements()) {
                ZipEntry entry=entries.nextElement();
                String path=entry.getName();
                if(entry.isDirectory() || !path.toLowerCase(Locale.ROOT).endsWith(".nca")) continue;
                String parent=path.substring(0,path.lastIndexOf('/')+1);
                if(!parent.isEmpty() && (!parent.matches("(?:[^/\\\\]+/)?Switch23\\.5\\.0/") ||
                        parent.startsWith("../") || parent.startsWith("./")))
                    throw new Invalid("请使用独立固件 ZIP 或含 Switch23.5.0 目录的整合包");
                if(folder!=null && !parent.equals(folder)) throw new Invalid("发现多套固件，请单独选择一套");
                folder=parent;
                selected.add(entry);
            }
            if(folder==null || selected.size()<2 || selected.size()>4096)
                throw new Invalid("未找到完整固件。游戏请先解压，再导入 XCI 或 NSP");
            if(folder.isEmpty() && selected.size()!=zip.size())
                throw new Invalid("独立固件 ZIP 应仅包含 NCA 文件");
            Set<String> ids=new HashSet<>();
            long total=0;
            int metadata=0,percent=0;
            for(ZipEntry entry:selected) {
                String name=entry.getName().substring(folder.length()).toLowerCase(Locale.ROOT);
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
                int next=100*ids.size()/selected.size();
                if(next!=percent) {
                    progress.update(next);
                    percent=next;
                }
            }
            if(metadata==0 || metadata==ids.size()) throw new Invalid("固件缺少元数据或主体内容");
            if(!folder.isEmpty() && (ids.size()!=238 || !new File(stage,HOME_PROGRAM).isFile() ||
                    !new File(stage,HOME_META).isFile())) throw new Invalid("整合包的 Switch23.5.0 固件不完整");
            return ids.size();
        }
    }
}
