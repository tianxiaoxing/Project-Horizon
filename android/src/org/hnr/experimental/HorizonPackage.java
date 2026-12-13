// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

// Sequential reads work with Android document providers. Never copy a whole game into RAM.
final class HorizonPackage {
    private static final String LOADER = "ce3aa25b3c4e4d96dd262a31cc7a126d7782d38038d95cdacd22d9c0aa3119a4";
    private static final int MAX_NSO=16*1024*1024;
    static final int MAX_EXEFS=34*1024*1024;
    // A complete title must reach the console core as the original document.
    // Never use this signal to recover from corruption in the legacy loader.
    static final class FullPackage extends IOException {
        FullPackage(String detail) { super(detail); }
    }
    static final class Entry {
        final long offset, length;
        final int hashed;
        final byte[] hash;
        Entry(long offset,long length,int hashed,byte[] hash) {
            this.offset=offset; this.length=length; this.hashed=hashed; this.hash=hash;
        }
    }
    private static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("文件结构不完整或格式不受支持");
    }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException unavailable) { throw new AssertionError(unavailable); }
    }
    private static void verify(MessageDigest sha,byte[] data,int off,int size,byte[] expected,int pos) throws IOException {
        sha.update(data,off,size);
        if(!MessageDigest.isEqual(sha.digest(),Arrays.copyOfRange(expected,pos,pos+32)))
            throw new IOException("游戏包 SHA-256 校验失败，文件可能已损坏");
    }
    private static ByteBuffer read(DataInputStream in,int size) throws IOException {
        byte[] bytes=new byte[size];
        in.readFully(bytes);
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }
    private static void skip(DataInputStream in,long bytes) throws IOException {
        require(bytes>=0);
        byte[] discard=null;
        while(bytes>0) {
            long count=in.skip(bytes);
            if(count<=0) {
                // Some document providers expose only sequential reads.
                if(discard==null) discard=new byte[32*1024];
                count=Math.min(bytes,discard.length);
                in.readFully(discard,0,(int)count);
            }
            bytes-=count;
        }
    }

    // Offsets in both PFS0 and HFS0 are relative to the end of their name table.
    private static Map<String,Entry> entries(DataInputStream in,boolean card,long length,Entry parent) throws IOException {
        require(length>=16);
        ByteBuffer header=read(in,16);
        require(header.getInt()==(card?0x30534648:0x30534650));
        int count=header.getInt(), names=header.getInt(), stride=card?64:24;
        require(count>0 && count<=4096 && names>0 && names<=1024*1024);
        int size=count*stride+names;
        require(length>=16+size);
        ByteBuffer table=read(in,size);
        if(parent!=null) {
            require(parent.hashed>=Math.min(512,16+size) && parent.hashed<=16+size);
            MessageDigest sha=sha256();
            sha.update(header.array());
            verify(sha,table.array(),0,parent.hashed-16,parent.hash,0);
        }
        Map<String,Entry> result=new LinkedHashMap<>();
        for (int i=0;i<count;i++) {
            int pos=i*stride;
            long start=table.getLong(pos), bytes=table.getLong(pos+8);
            int name=table.getInt(pos+16);
            require(start>=0 && start<=length-16-size && bytes>=0 && bytes<=length-16-size-start &&
                    name>=0 && name<names);
            int begin=count*stride+name,end=begin;
            while(end<size && table.get(end)!=0 && end-begin<256) end++;
            require(end<size && end>begin && table.get(end)==0);
            String item=new String(table.array(),begin,end-begin,StandardCharsets.UTF_8);
            int hashed=card?table.getInt(pos+20):0;
            if(card) require(hashed>=0 && hashed<=bytes && table.getLong(pos+24)==0);
            byte[] hash=card?Arrays.copyOfRange(table.array(),pos+32,pos+64):null;
            require(result.put(item,new Entry(start,bytes,hashed,hash))==null);
        }
        List<Entry> physical=new ArrayList<>(result.values());
        physical.sort(Comparator.comparingLong(e->e.offset));
        long end=0;
        for(Entry entry:physical) {
            if(entry.length==0) continue;
            require(entry.offset>=end);
            end=entry.offset+entry.length;
        }
        return result;
    }

    static Map<String,Entry> index(DataInputStream in,long length,boolean card,boolean verifyCard) throws IOException {
        if (length<0) length=Long.MAX_VALUE;
        if (!card) return entries(in,false,length,null);
        ByteBuffer head=read(in,0x200);
        require(head.getInt(0x100)==0x44414548);
        long root=head.getLong(0x130),size=head.getLong(0x138);
        require(root>=512 && root<=length && root<=32*1024*1024);
        require(size>=0 && size<=length-root && size<=Integer.MAX_VALUE);
        skip(in,root-512);
        Entry partition=new Entry(root,length-root,(int)size,Arrays.copyOfRange(head.array(),0x140,0x160));
        Entry secure=entries(in,true,length-root,verifyCard?partition:null).get("secure");
        if(secure==null) throw new IOException("XCI 缺少 secure 分区");
        skip(in,secure.offset);
        return entries(in,true,secure.length,verifyCard?secure:null);
    }

    // A document provider may replace the extension, return only an ID, or
    // deliver a forward-only pipe. Peek once and replay the bytes to the parser.
    static final int PREFIX=0x104;
    static String identify(PushbackInputStream source,String name) throws IOException {
        byte[] header=new byte[PREFIX];
        int got=0;
        while(got<header.length) {
            int n=source.read(header,got,header.length-got);
            if(n<0) break;
            if(n==0) throw new IOException("读取文件头无进展，请从本机存储选择文件");
            got+=n;
        }
        source.unread(header,0,got);
        if(got==0) throw new IOException("文件为空，请确认已完整下载到手机");
        if(name.matches(".*\\.(?:xc[0-9]|ns[0-9]|(?:xci|nsp)\\.\\d{1,3})$"))
            throw new IOException("检测到游戏分卷，请选择完整的 XCI 或 NSP 文件");
        ByteBuffer head=ByteBuffer.wrap(header);
        if(got>=4 && head.getInt(0)==0x50465330) {
            if(got<16) throw new IOException("NSP 文件头已截断");
            return "NSP";
        }
        if(got==PREFIX && head.getInt(0x100)==0x48454144) {
            if(name.endsWith(".xcz")) throw new IOException("检测到 XCZ 卡带文件，当前仅支持 XCI、NSP 和 NSZ");
            return "XCI";
        }
        if(got>=20 && head.getInt(0x10)==0x4e524f30) {
            if(got<128) throw new IOException("NRO 文件头已截断");
            return "NRO";
        }
        if(got>=4 && head.getInt(0)==0x504b0304) return "ZIP";
        if(name.equals("prod.keys") || name.equals("title.keys")) return "KEYS";
        if(name.endsWith(".rar") || name.endsWith(".7z") || name.endsWith(".zip"))
            throw new IOException("无法识别压缩包，游戏请先解压为 XCI 或 NSP，固件请选择原始 ZIP");
        if(name.endsWith(".xci") || name.endsWith(".nsp"))
            throw new IOException("游戏文件头不匹配，请检查是否已下载完整或仍为压缩包");
        throw new IOException("无法识别文件头，请选择完整的 XCI、NSP、NRO、本机密钥或固件 ZIP");
    }

    // NSP and NSZ both have PFS0 headers. The directory, not the provider's
    // extension, tells us whether any payload needs the NCZ decoder.
    static final class Pfs {
        final byte[] header;
        final Map<String,Entry> files;
        final int archives,compressed;
        final boolean updateOnly;
        Pfs(InputStream source,long length) throws IOException {
            DataInputStream in=new DataInputStream(source);
            ByteBuffer h=read(in,16);
            int count=h.getInt(4),names=h.getInt(8);
            if(h.getInt(0)!=0x30534650 || count<=0 || count>4096 || names<=0 || names>1024*1024)
                throw new IOException("NSP 文件头或目录大小无效，请确认文件完整");
            int size=16+count*24+names;
            if(length>=0 && length<size) throw new EOFException();
            header=Arrays.copyOf(h.array(),size);
            in.readFully(header,16,size-16);
            files=entries(new DataInputStream(new ByteArrayInputStream(header)),false,
                    length<0?Long.MAX_VALUE:length,null);
            int raw=0,packed=0,manifests=0;
            boolean update=false,other=false;
            Set<String> outputs=new HashSet<>();
            for(String item:files.keySet()) {
                String n=item.toLowerCase(Locale.ROOT);
                if(n.endsWith(".ncz")) {
                    packed++;
                    n=n.substring(0,n.length()-1)+"a";
                } else if(n.endsWith(".nca")) raw++;
                if(n.endsWith(".cnmt.nca")) manifests++;
                if(!outputs.add(n)) throw new IOException("NSP 中存在重复内容");
                if(n.matches("01[0-9a-f]{30}\\.tik")) {
                    if(n.regionMatches(13,"800",0,3)) update=true;
                    else other=true;
                }
            }
            archives=raw;
            compressed=packed;
            // A ticketless base can share a package with a ticketed
            // update. The loader matches the actual application metadata.
            updateOnly=update && !other && manifests<=1;
        }
        InputStream replay(InputStream tail) {
            return new SequenceInputStream(new ByteArrayInputStream(header),tail);
        }
        String format() { return compressed>0?"NSZ":"NSP"; }
        String summary() {
            return "PFS0 · NCA "+archives+" · NCZ "+compressed+" · "+format()+
                    (updateOnly?" · 仅发现更新票据":"");
        }
    }

    static String gameName(String name,String format) {
        int dot=name.lastIndexOf('.');
        String base=(dot>0 ? name.substring(0,dot) : name).trim();
        return (base.isEmpty()?"游戏":base)+"."+format.toLowerCase(Locale.ROOT);
    }

    // Never seek through an unknown-length XCI supplied by a pipe. The
    // complete original is opened again by the game process on selection.
    static byte[] document(InputStream source,long length,boolean card) throws IOException {
        if(card && length<0) {
            ByteBuffer header=read(new DataInputStream(source),0x104);
            require(header.getInt(0x100)==0x44414548);
            throw new FullPackage("完整卡带镜像");
        }
        return game(source,length,card);
    }

    // The launcher accepts a standalone ExeFS or an unencrypted Program NCA3.
    // Return the original NSO0 bytes. Only the caller decides how to execute them.
    static byte[] game(InputStream source,long length,boolean card) throws IOException {
        DataInputStream in=new DataInputStream(source);
        try {
            if(length>MAX_EXEFS) {
                // Do not stream past gigabytes of update data to find the secure partition.
                ByteBuffer prefix=read(in,card?0x104:4);
                require(prefix.getInt(card?0x100:0)==(card?0x44414548:0x30534650));
                throw new FullPackage("完整游戏镜像");
            }
            Map<String,Entry> files=index(in,length,card,true);
            List<Entry> archives=new ArrayList<>();
            for(Map.Entry<String,Entry> file:files.entrySet())
                if(file.getKey().endsWith(".nca")) archives.add(file.getValue());
            if(archives.isEmpty() && !card) return executable(in,files);
            if(files.containsKey("main")) throw new IOException("不支持混合 ExeFS 与 NCA 的游戏包");
            archives.sort(Comparator.comparingLong(e->e.offset));
            long cursor=0;
            for(Entry e:archives) {
                require(e.length>=0xc00);
                skip(in,e.offset-cursor);
                ByteBuffer header=read(in,0xc00);
                cursor=e.offset+0xc00;
                if(card) {
                    require(e.hashed>=512 && e.hashed<=header.capacity());
                    verify(sha256(),header.array(),0,e.hashed,e.hash,0);
                }
                if(header.getInt(0x200)!=0x3341434e)
                    throw new FullPackage("加密或其他版本的 NCA 头");
                require(header.getLong(0x208)==e.length);
                if(header.get(0x205)==0) return program(in,header,e.length);
            }
            throw new IOException("未找到 Program NCA，更新包和附加内容不能单独运行");
        } catch(EOFException truncated) {
            throw new IOException("游戏包已截断",truncated);
        }
    }

    // Section zero in a Program NCA is its code partition. Check the FS
    // header and hash table, then every PFS0 block (including the short tail).
    private static byte[] program(DataInputStream in,ByteBuffer header,long length) throws IOException {
        long start=Integer.toUnsignedLong(header.getInt(0x240))*512;
        long end=Integer.toUnsignedLong(header.getInt(0x244))*512;
        require(start>=0xc00 && end>start && end<=length);
        MessageDigest sha=sha256();
        verify(sha,header.array(),0x400,0x200,header.array(),0x280);
        if(header.get(0x404)!=1) throw new FullPackage("加密的 NCA 程序分区");
        for(int section=1;section<4;section++)
            if(header.getInt(0x240+16*section)!=0) throw new FullPackage("多分区游戏");
        if(header.getShort(0x400)!=2 || header.get(0x402)!=1 || header.get(0x403)!=2 ||
                header.get(0x405)!=0 || header.getInt(0x42c)!=2)
            throw new IOException("当前只支持两层 SHA-256 校验的 ExeFS 分区");
        int block=header.getInt(0x428);
        long hashOffset=header.getLong(0x430), hashLength=header.getLong(0x438);
        long dataOffset=header.getLong(0x440), dataLength=header.getLong(0x448);
        if(dataLength>MAX_EXEFS) throw new FullPackage("大型 ExeFS");
        require(dataLength>=16 && dataOffset>=0 && dataOffset<=end-start-dataLength);
        require(block>=512 && (block&(block-1))==0);
        require(hashLength==((dataLength+block-1)/block)*32 && hashOffset>=0 && hashOffset<=dataOffset-hashLength);
        skip(in,start-0xc00+hashOffset);
        byte[] hashes=read(in,(int)hashLength).array();
        verify(sha,hashes,0,hashes.length,header.array(),0x408);
        skip(in,dataOffset-hashOffset-hashLength);
        byte[] pfs=read(in,(int)dataLength).array();
        for(int off=0;off<pfs.length;off+=block)
            verify(sha,pfs,off,Math.min(block,pfs.length-off),hashes,(off/block)*32);
        DataInputStream exefs=new DataInputStream(new ByteArrayInputStream(pfs));
        return executable(exefs,entries(exefs,false,dataLength,null));
    }

    private static byte[] executable(DataInputStream in,Map<String,Entry> files) throws IOException {
        Entry main=files.get("main"),meta=files.get("main.npdm");
        if(main==null || meta==null) throw new IOException("未找到可执行的 ExeFS 主程序");
        for(String name:files.keySet())
            if(name.equals("rtld") || name.equals("sdk") || name.startsWith("subsdk"))
                throw new FullPackage("游戏依赖多个 NSO 模块");
        if(main.length>MAX_NSO) throw new FullPackage("大型主程序");
        require(main.length>=0x100 && meta.length>=0x80 && meta.length<=1024*1024);
        long cursor=0;
        if(meta.offset<main.offset) {
            skip(in,meta.offset);
            checkMeta(in,meta);
            cursor=meta.offset+meta.length;
        }
        skip(in,main.offset-cursor);
        ByteBuffer nso=read(in,(int)main.length);
        require(nso.getInt(0)==0x304f534e);
        if(meta.offset>=main.offset) {
            skip(in,meta.offset-main.offset-main.length);
            checkMeta(in,meta);
        }
        return nso.array();
    }
    private static void checkMeta(DataInputStream in,Entry meta) throws IOException {
        ByteBuffer npdm=read(in,(int)meta.length);
        require(npdm.getInt(0)==0x4154454d);
        if((npdm.get(12)&1)==0) throw new IOException("当前只支持 64 位 ARM 程序");
    }
    static byte[] load(InputStream source,long length,boolean card) throws IOException {
        DataInputStream in=new DataInputStream(source);
        Map<String,Entry> files=index(in,length,card,false);
        int content=0;
        for(String name:files.keySet()) if(name.endsWith(".nca")) content++;
        if(content!=0) throw new IOException((card?"XCI":"NSP")+" 内含 "+content+" 个 NCA，不能作为 hbmenu 引导器");
        return loader(executable(in,files));
    }
    static boolean isLoader(byte[] nso) {
        if(nso.length!=39834) return false;
        StringBuilder hex=new StringBuilder();
        for(byte b:sha256().digest(nso)) hex.append(String.format(Locale.ROOT,"%02x",b&255));
        return LOADER.contentEquals(hex);
    }
    static byte[] loader(byte[] image) throws IOException {
        if(!isLoader(image)) throw new IOException("当前只支持已验证的 nx-hbloader 2.4.5");
        ByteBuffer nso=ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN);
        require(nso.getInt(0)==0x304f534e && nso.getInt(12)==0x3f);
        byte[] ram=new byte[0x12000];
        MessageDigest sha=sha256();
        for(int i=0;i<3;i++) {
            int p=16+i*16, src=nso.getInt(p), dst=nso.getInt(p+4), size=nso.getInt(p+8);
            int packed=nso.getInt(0x60+i*4);
            inflate(image,src,packed,ram,dst,size);
            verify(sha,ram,dst,size,image,0xa0+32*i);
        }
        return ram;
    }

    // Raw LZ4 matches can reach back at most 65535 bytes. A circular history
    // lets the same decoder write to a small Java array or a native mapping.
    static void inflate(byte[] src,int i,int packed,byte[] dst,int o,int size) throws IOException {
        require(i>=0 && packed>0 && i<=src.length-packed && o>=0 && size>0 && o<=dst.length-size);
        inflate(new DataInputStream(new ByteArrayInputStream(src,i,packed)),packed,ByteBuffer.wrap(dst,o,size));
    }

    static void inflate(DataInputStream src,int packed,ByteBuffer dst) throws IOException {
        final int window=65536,mask=window-1;
        byte[] history=new byte[window];
        int size=dst.remaining(),o=0;
        while(packed>0) {
            int token=src.readUnsignedByte(), n=token>>>4;
            packed--;
            if(n==15) {
                int x;
                do {
                    require(packed>0);
                    packed--;
                    x=src.readUnsignedByte();
                    require(x<=size-o-n);
                    n+=x;
                } while(x==255);
            }
            require(n<=packed && n<=size-o);
            packed-=n;
            while(n>0) {
                int count=Math.min(n,window-(o&mask));
                src.readFully(history,o&mask,count);
                n-=count;
                o+=count;
                if((o&mask)==0) dst.put(history);
            }
            if(packed==0) break;
            require(packed>=2);
            int distance=src.readUnsignedByte()|(src.readUnsignedByte()<<8);
            packed-=2;
            require(distance>0 && distance<=o);
            n=(token&15)+4;
            if(n==19) {
                int x;
                do {
                    require(packed>0);
                    packed--;
                    x=src.readUnsignedByte();
                    require(x<=size-o-n);
                    n+=x;
                } while(x==255);
            }
            require(n<=size-o);
            while(n>0) {
                int count=Math.min(n,window-(o&mask));
                int start=o&mask;
                for(int at=start;at<start+count;at++) history[at]=history[(at-distance)&mask];
                n-=count;
                o+=count;
                if((o&mask)==0) dst.put(history);
            }
        }
        require(o==size);
        dst.put(history,0,o&mask);
    }
}
