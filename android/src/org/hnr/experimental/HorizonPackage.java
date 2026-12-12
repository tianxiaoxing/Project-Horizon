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
    private static final class Entry {
        final long offset, length;
        Entry(long offset,long length) { this.offset=offset; this.length=length; }
    }
    private static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("文件结构不完整或格式不受支持");
    }
    private static ByteBuffer read(DataInputStream in,int size) throws IOException {
        byte[] bytes=new byte[size];
        in.readFully(bytes);
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }
    private static void skip(DataInputStream in,long bytes) throws IOException {
        require(bytes>=0);
        while(bytes>0) {
            long count=in.skip(bytes);
            if (count<=0) { in.readByte(); count=1; }
            bytes-=count;
        }
    }
    private static Map<String,Entry> entries(DataInputStream in,boolean card,long length) throws IOException {
        ByteBuffer header=read(in,16);
        require(header.getInt()==(card?0x30534648:0x30534650));
        int count=header.getInt(), names=header.getInt(), stride=card?64:24;
        require(count>0 && count<=4096 && names>0 && names<=1024*1024);
        int size=count*stride+names;
        require(length>=16+size);
        ByteBuffer table=read(in,size);
        Map<String,Entry> result=new HashMap<>();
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
            require(result.put(item,new Entry(start,bytes))==null);
        }
        return result;
    }
    static byte[] load(InputStream source,long length,boolean card) throws IOException {
        DataInputStream in=new DataInputStream(source);
        if (length<0) length=Long.MAX_VALUE;
        if (card) {
            ByteBuffer head=read(in,0x200);
            require(head.getInt(0x100)==0x44414548);
            long root=head.getLong(0x130);
            require(root>=512 && root<=length && root<=32*1024*1024);
            skip(in,root-512);
            Entry secure=entries(in,true,length-root).get("secure");
            require(secure!=null);
            skip(in,secure.offset);
            length=secure.length;
        }
        Map<String,Entry> files=entries(in,card,length);
        int content=0;
        for(String name:files.keySet()) if(name.endsWith(".nca")) content++;
        if(content!=0) throw new IOException((card?"XCI":"NSP")+" 内含 "+content+" 个 NCA，当前版本没有对应的游戏执行支持");
        Entry main=files.get("main");
        if (main==null || !files.containsKey("main.npdm")) throw new IOException("未找到可执行的 ExeFS 主程序");
        if (main.length!=39834) throw new IOException("此 ExeFS 程序尚未适配");
        skip(in,main.offset);
        ByteBuffer nso=read(in,(int)main.length);
        try {
            MessageDigest sha=MessageDigest.getInstance("SHA-256");
            StringBuilder hex=new StringBuilder();
            for(byte b:sha.digest(nso.array())) hex.append(String.format(Locale.ROOT,"%02x",b&255));
            if(!LOADER.contentEquals(hex)) throw new IOException("当前只支持已验证的 nx-hbloader 2.4.5");
            require(nso.getInt(0)==0x304f534e && nso.getInt(12)==0x3f);
            byte[] ram=new byte[0x12000];
            for(int i=0;i<3;i++) {
                int p=16+i*16, src=nso.getInt(p), dst=nso.getInt(p+4), size=nso.getInt(p+8);
                int packed=nso.getInt(0x60+i*4);
                inflate(nso.array(),src,packed,ram,dst,size);
                sha.update(ram,dst,size);
                require(Arrays.equals(sha.digest(),Arrays.copyOfRange(nso.array(),0xa0+32*i,0xc0+32*i)));
            }
            return ram;
        } catch(NoSuchAlgorithmException unavailable) { throw new AssertionError(unavailable); }
    }

    // LZ4 raw block, including overlapping matches.
    private static void inflate(byte[] src,int i,int packed,byte[] dst,int o,int size) throws IOException {
        require(i>=0 && packed>0 && i<=src.length-packed && o>=0 && size>0 && o<=dst.length-size);
        int end=i+packed, base=o, limit=o+size;
        while(i<end) {
            int token=src[i++]&255, n=token>>>4;
            if(n==15) { int x; do { require(i<end); x=src[i++]&255; n+=x; } while(x==255); }
            require(n<=end-i && n<=limit-o);
            System.arraycopy(src,i,dst,o,n);
            i+=n; o+=n;
            if(i==end) break;
            require(i+2<=end);
            int distance=(src[i]&255)|((src[i+1]&255)<<8);
            i+=2;
            require(distance>0 && distance<=o-base);
            n=token&15;
            if(n==15) { int x; do { require(i<end); x=src[i++]&255; n+=x; } while(x==255); }
            require(n+4<=limit-o);
            for(int j=0;j<n+4;j++,o++) dst[o]=dst[o-distance];
        }
        require(o==limit);
    }
}
