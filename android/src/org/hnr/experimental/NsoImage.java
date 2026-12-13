// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

// Single-module NSO0, with page boundaries for the native RX/R/RW mappings.
// Keep the initialized image separate from the zero-filled BSS allocation.
final class NsoImage {
    private static final int MAX=16*1024*1024;
    final byte[] image;
    final int roStart, dataStart, bssSize;

    private NsoImage(int length,int ro,int data,int bss) {
        image=new byte[length];
        roStart=ro;
        dataStart=data;
        bssSize=bss;
    }

    static NsoImage decode(byte[] nso) throws IOException {
        if(nso==null) throw new IOException("主程序为空");
        Layout layout=new Layout(nso,nso.length,MAX);
        NsoImage result=new NsoImage(layout.length,layout.dst[1],layout.dst[2],layout.bss);
        for(int i=0;i<3;i++) {
            DataInputStream in=new DataInputStream(new ByteArrayInputStream(nso,layout.src[i],layout.stored[i]));
            layout.segment(i,in,ByteBuffer.wrap(result.image));
        }
        return result;
    }

    // The main program is sequential on the two supported builds. Never keep
    // a packed copy on the heap. The native caller supplies zeroed image pages.
    static void decodeMain(DataInputStream in,int packed,ByteBuffer image) throws IOException {
        byte[] header=new byte[0x100];
        in.readFully(header);
        Layout layout=new Layout(header,packed,80*1024*1024);
        if(layout.length!=image.capacity() || (layout.flags&56)!=56)
            throw new IOException("NSO0 主程序布局或校验标志不匹配");
        int pos=header.length;
        for(int i=0;i<3;i++) {
            if(layout.src[i]<pos) throw new IOException("NSO0 数据段顺序不受支持");
            int gap=layout.src[i]-pos;
            if(in.skipBytes(gap)!=gap) throw new EOFException();
            layout.segment(i,in,image);
            pos=layout.src[i]+layout.stored[i];
        }
        if(in.skipBytes(packed-pos)!=packed-pos) throw new EOFException();
    }

    private static final class Layout {
        final byte[] nso;
        final int[] src=new int[3],stored=new int[3],dst=new int[3],size=new int[3];
        final int flags,bss,length;
        final MessageDigest sha;
        final byte[] buffer=new byte[65536];

        Layout(byte[] nso,int packed,int limit) throws IOException {
            this.nso=nso;
            if(nso.length<0x100 || packed>limit || packed<0x100)
                throw new IOException("主程序长度无效或超出内存上限");
            ByteBuffer header=ByteBuffer.wrap(nso).order(ByteOrder.LITTLE_ENDIAN);
            flags=header.getInt(12);
            if(header.getInt(0)!=0x304f534e || header.getInt(4)!=0 || (flags&~0x3f)!=0)
                throw new IOException("NSO0 版本或标志不受支持");
            int ro=header.getInt(0x24),data=header.getInt(0x34);
            bss=header.getInt(0x3c);
            if(header.getInt(0x14)!=0 || ro<=0 || data<=ro || ((ro|data)&4095)!=0 || bss<0 || data>=limit)
                throw new IOException("NSO0 内存布局无效");
            dst[1]=ro;
            dst[2]=data;
            for(int i=0;i<3;i++) {
                src[i]=header.getInt(0x10+i*16);
                size[i]=header.getInt(0x18+i*16);
                int end=i==2?limit-bss:dst[i+1];
                if(size[i]<=0 || dst[i]>=end || size[i]>end-dst[i])
                    throw new IOException("NSO0 段重叠或含 BSS 的总大小超过 "+(limit>>20)+" MiB");
                stored[i]=(flags&(1<<i))!=0?header.getInt(0x60+i*4):size[i];
                if(src[i]<0x100 || stored[i]<=0 || src[i]>packed-stored[i])
                    throw new IOException("NSO0 文件段超出范围");
                for(int j=0;j<i;j++)
                    if(src[i]<src[j]+stored[j] && src[j]<src[i]+stored[i])
                        throw new IOException("NSO0 文件段重叠");
            }
            length=data+size[2];
            try { sha=MessageDigest.getInstance("SHA-256"); }
            catch(NoSuchAlgorithmException unavailable) { throw new AssertionError(unavailable); }
        }

        void segment(int i,DataInputStream in,ByteBuffer image) throws IOException {
            ByteBuffer part=image.duplicate();
            part.position(dst[i]);
            part.limit(dst[i]+size[i]);
            if((flags&(1<<i))!=0) {
                HorizonPackage.inflate(in,stored[i],part);
            } else while(part.hasRemaining()) {
                int n=Math.min(buffer.length,part.remaining());
                in.readFully(buffer,0,n);
                part.put(buffer,0,n);
            }
            if((flags&(8<<i))!=0) {
                part.position(dst[i]);
                while(part.hasRemaining()) {
                    int n=Math.min(buffer.length,part.remaining());
                    part.get(buffer,0,n);
                    sha.update(buffer,0,n);
                }
                int p=0xa0+i*32;
                if(!MessageDigest.isEqual(sha.digest(),Arrays.copyOfRange(nso,p,p+32)))
                    throw new IOException("NSO0 程序段 SHA-256 校验失败");
            }
        }
    }
}
