// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.*;
import java.security.*;
import java.util.*;
import static org.hnr.experimental.HorizonPackage.Entry;

/** Read-only inputs. NCA content IDs bind each candidate to the original index. */
final class PackageCheck {
    interface Progress { void tick(String stage,long done,long total) throws IOException; }
    static final class Problem extends IOException { Problem(String s) { super(s); } }
    private static final int BLOCK=1<<20, SECTOR=4096;
    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    static String hex(byte[] b) {
        StringBuilder out=new StringBuilder();
        for(byte v:b) out.append(Integer.toHexString(256+(v&255)).substring(1));
        return out.toString();
    }
    static final class Part {
        final String name;
        final long start,size;
        final Entry entry;
        boolean bad;
        int choice;
        Part(String name,long base,Entry entry) {
            this.name=name;this.entry=entry;start=base+entry.offset;size=entry.length;
        }
        boolean matches(MessageDigest hash) { return hex(hash.digest()).startsWith(name.substring(0,32)); }
    }
    private final FileInputStream stream;
    private final DataInputStream in;
    final long length;
    final List<Part> parts=new ArrayList<>();
    final List<Part> bad=new ArrayList<>();
    final String identity;
    private boolean scanned;
    private void seek(long offset) throws IOException { stream.getChannel().position(offset); }

    PackageCheck(FileInputStream file,boolean card) throws IOException {
        stream=file;
        in=new DataInputStream(file);
        length=file.getChannel().size();
        if(length<=0) throw new Problem("请选择可随机读取的本机文件");
        seek(0);
        if(card) {
            byte[] h=new byte[512];
            in.readFully(h);
            ByteBuffer head=ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
            long root=head.getLong(0x130),n=head.getLong(0x138);
            if(head.getInt(0x100)!=0x44414548 || root<512 || root>length || root>32L<<20 ||
                    n<16 || n>length-root || n>Integer.MAX_VALUE) throw new Problem("XCI 文件头无效");
            seek(root);
            Map<String,Entry> dirs=HorizonPackage.entries(in,true,length-root,
                new Entry(root,length-root,(int)n,Arrays.copyOfRange(h,0x140,0x160)));
            long base=file.getChannel().position();
            if(!dirs.containsKey("secure")) throw new Problem("找不到游戏分区");
            for(String dir:new String[]{"secure","update","normal","logo"}) {
                Entry d=dirs.get(dir);
                if(d==null || d.length==0) continue;
                seek(base+d.offset);
                if(dir.equals("logo") || !dir.equals("secure") && in.readLong()==0x4846533000000000L) {
                    if(d.hashed<=0 || d.hashed>(4<<20)) throw new Problem("分区校验范围无效");
                    seek(base+d.offset);
                    byte[] prefix=new byte[d.hashed];
                    in.readFully(prefix);
                    if(!MessageDigest.isEqual(sha().digest(prefix),d.hash)) throw new Problem("分区校验失败");
                    continue;
                }
                seek(base+d.offset);
                add(HorizonPackage.entries(in,true,d.length,d),dir.equals("secure"));
            }
        } else add(HorizonPackage.entries(in,false,length,null),true);
        parts.sort(Comparator.comparingLong(p->p.start));
        MessageDigest id=sha();
        for(Part p:parts) id.update(p.name.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        identity=hex(id.digest());
    }
    private void add(Map<String,Entry> entries,boolean required) throws IOException {
        long base=stream.getChannel().position();
        int before=parts.size();
        for(Map.Entry<String,Entry> e:entries.entrySet()) {
            String name=e.getKey().toLowerCase(Locale.ROOT);
            if(name.endsWith(".ncz")) throw new Problem("请先解压 NSZ");
            if(!name.endsWith(".nca")) continue;
            if(!name.matches("[0-9a-f]{32}(\\.cnmt)?\\.nca") || e.getValue().length<=0)
                throw new Problem("内容编号或长度不完整，无法核对");
            parts.add(new Part(name,base,e.getValue()));
        }
        if(required && before==parts.size()) throw new Problem("未找到可校验的游戏内容");
    }
    void check(Progress progress,String stage) throws IOException {
        scanned=false;bad.clear();
        long total=0,done=0;
        for(Part p:parts) total+=p.size;
        byte[] buf=new byte[BLOCK];
        for(Part p:parts) {
            p.choice=0;
            seek(p.start);
            MessageDigest full=sha(),prefix=sha();
            for(long pos=0;pos<p.size;) {
                progress.tick(stage,done,total);
                int n=(int)Math.min(BLOCK,p.size-pos);
                in.readFully(buf,0,n);
                full.update(buf,0,n);
                if(pos<p.entry.hashed) prefix.update(buf,0,(int)Math.min(n,p.entry.hashed-pos));
                pos+=n;done+=n;
            }
            p.bad=!p.matches(full) || p.entry.hashed>0 && !MessageDigest.isEqual(prefix.digest(),p.entry.hash);
            if(p.bad) bad.add(p);
        }
        progress.tick(stage,total,total);
        scanned=true;
    }
    void compatible(PackageCheck other) throws Problem {
        if(length!=other.length || !identity.equals(other.identity) || parts.size()!=other.parts.size())
            throw new Problem("两个文件的内容编号或大小不同，请选择同版本副本");
        for(int i=0;i<parts.size();i++) {
            Part p=parts.get(i),q=other.parts.get(i);
            if(p.start!=q.start || p.size!=q.size || !p.name.equals(q.name))
                throw new Problem("两个文件的内容布局不同，已保留原件");
        }
    }
    // A run of zeros is only a candidate. No repair can pass without the expected digest.
    private static boolean zero(byte[] a,int off,int n) {
        for(int i=off;i<off+n;i++) if(a[i]!=0) return false;
        return true;
    }
    // Storage holes align to the file, not to an embedded NCA's start.
    private static int chunk(long pos,long remaining) {
        return (int)Math.min(BLOCK-pos%SECTOR,remaining);
    }
    private static void fill(byte[] a,byte[] b,int n,long pos) {
        for(int off=(int)(-pos & (SECTOR-1));off+SECTOR<=n;off+=SECTOR)
            if(zero(a,off,SECTOR)) System.arraycopy(b,off,a,off,SECTOR);
    }
    void plan(PackageCheck other,Progress progress) throws IOException {
        if(!scanned || bad.isEmpty()) throw new Problem("请先完成校验，正常文件无需修复");
        compatible(other);
        long total=0,done=0;
        for(Part p:bad) total+=p.size;
        byte[] a=new byte[BLOCK],b=new byte[BLOCK];
        for(Part p:bad) {
            p.choice=0;
            seek(p.start);other.seek(p.start);
            MessageDigest donor=sha(),first=sha(),second=sha();
            for(long pos=0;pos<p.size;) {
                progress.tick("比对副本",done,total);
                int n=chunk(p.start+pos,p.size-pos);
                in.readFully(a,0,n);other.in.readFully(b,0,n);
                donor.update(b,0,n);
                fill(a,b,n,p.start+pos);
                fill(b,a,n,p.start+pos);
                first.update(a,0,n);second.update(b,0,n);
                pos+=n;done+=n;
            }
            p.choice=p.matches(donor)?1:p.matches(first)?2:p.matches(second)?3:0;
            if(p.choice==0) throw new Problem("副本无法补齐全部损坏内容，请换一份同版本文件。原件已保留。");
        }
    }
    String write(PackageCheck other,OutputStream out,Progress progress) throws IOException {
        compatible(other);
        if(!scanned || bad.isEmpty()) throw new Problem("没有可修复的内容");
        for(Part p:bad) if(p.choice==0) throw new Problem("副本未通过比对");
        MessageDigest digest=sha();
        byte[] a=new byte[BLOCK],b=new byte[BLOCK];
        long pos=0;
        seek(0);
        for(int i=0;i<=bad.size();i++) {
            Part p=i<bad.size()?bad.get(i):null;
            long end=p==null?length:p.start;
            while(pos<end) {
                progress.tick("生成新文件",pos,length);
                int n=(int)Math.min(BLOCK,end-pos);
                in.readFully(a,0,n);
                out.write(a,0,n);digest.update(a,0,n);pos+=n;
            }
            if(p==null) break;
            other.seek(pos);
            end+=p.size;
            while(pos<end) {
                progress.tick("生成新文件",pos,length);
                int n=chunk(pos,end-pos);
                other.in.readFully(b,0,n);
                if(p.choice!=1) {
                    in.readFully(a,0,n);
                    if(p.choice==2) fill(a,b,n,pos); else fill(b,a,n,pos);
                }
                byte[] chosen=p.choice==2?a:b;
                out.write(chosen,0,n);digest.update(chosen,0,n);pos+=n;
            }
            seek(pos);
        }
        return hex(digest.digest());
    }
}
