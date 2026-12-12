// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.IOException;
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
        return decode(nso,MAX);
    }

    // Caller has verified the exact program digest before allowing this larger layout.
    static NsoImage decodeVerifiedMain(byte[] nso) throws IOException {
        return decode(nso,80*1024*1024);
    }

    private static NsoImage decode(byte[] nso,int limit) throws IOException {
        if(nso==null || nso.length<0x100 || nso.length>limit)
            throw new IOException("主程序长度无效或超出内存上限");
        ByteBuffer header=ByteBuffer.wrap(nso).order(ByteOrder.LITTLE_ENDIAN);
        int flags=header.getInt(12);
        if(header.getInt(0)!=0x304f534e || header.getInt(4)!=0 || (flags&~0x3f)!=0)
            throw new IOException("NSO0 版本或标志不受支持");
        int ro=header.getInt(0x24),data=header.getInt(0x34),bss=header.getInt(0x3c);
        if(header.getInt(0x14)!=0 || ro<=0 || data<=ro || ((ro|data)&4095)!=0 || bss<0 || data>=limit)
            throw new IOException("NSO0 内存布局无效");

        // Validate all file and guest ranges before allocating or expanding any segment.
        int[] src=new int[3],stored=new int[3],dst={0,ro,data},size=new int[3];
        for(int i=0;i<3;i++) {
            src[i]=header.getInt(0x10+i*16);
            size[i]=header.getInt(0x18+i*16);
            int end=i==2?limit-bss:dst[i+1];
            if(size[i]<=0 || dst[i]>=end || size[i]>end-dst[i])
                throw new IOException("NSO0 段重叠或含 BSS 的总大小超过 "+(limit>>20)+" MiB");
            stored[i]=(flags&(1<<i))!=0?header.getInt(0x60+i*4):size[i];
            if(src[i]<0x100 || stored[i]<=0 || src[i]>nso.length-stored[i])
                throw new IOException("NSO0 文件段超出范围");
            for(int j=0;j<i;j++)
                if(src[i]<src[j]+stored[j] && src[j]<src[i]+stored[i])
                    throw new IOException("NSO0 文件段重叠");
        }

        MessageDigest sha;
        try { sha=MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException unavailable) { throw new AssertionError(unavailable); }
        NsoImage result=new NsoImage(data+size[2],ro,data,bss);
        for(int i=0;i<3;i++) {
            if((flags&(1<<i))!=0)
                HorizonPackage.inflate(nso,src[i],stored[i],result.image,dst[i],size[i]);
            else
                System.arraycopy(nso,src[i],result.image,dst[i],size[i]);
            if((flags&(8<<i))!=0) {
                sha.update(result.image,dst[i],size[i]);
                int p=0xa0+i*32;
                if(!MessageDigest.isEqual(sha.digest(),Arrays.copyOfRange(nso,p,p+32)))
                    throw new IOException("NSO0 程序段 SHA-256 校验失败");
            }
        }
        return result;
    }
}
