// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Map;
import javax.crypto.Cipher;

/** Loads only the tested executable from the user's local, read-only package.
 * No decrypted program, file name or key material goes to disk or to the report. */
final class NvnProgram {
    private static final long TITLE=0x0100f2c0115b6000L;
    private static final String V0="faf81f8a609ff61a6322d04948132b5929af9f6e2398e0e0ebbe819b8ba3eaab";
    private static final String UPDATE="1664b8cf664524d90ca64deb3ce41709266457df966dcb499485267554eb8cec";
    private static final int BLOCK=65536;
    static final String UNKNOWN="未适配此程序，目前支持《王国之泪》本体 v0 和 1.1.0 的已验证版本";
    private static ByteBuffer le(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }

    // Null means there is no matching program. A bad program stops this check only.
    static NsoImage load(File file,File config,boolean card) throws IOException,GeneralSecurityException {
        try(FileInputStream in=new FileInputStream(file)) {
            return load(in,config,card);
        }
    }

    private static NsoImage load(FileInputStream in,File config,boolean card) throws IOException,GeneralSecurityException {
        TitleIcon reader=new TitleIcon(config,true);
        if(!reader.available()) throw new IOException("本机配置不可用");
        FileChannel ch=in.getChannel();
        long length=ch.size();
        Map<String,HorizonPackage.Entry> index=HorizonPackage.index(new DataInputStream(in),length,card,true);
        long base=ch.position();
        int examined=0;
        for(Map.Entry<String,HorizonPackage.Entry> item:index.entrySet()) {
            HorizonPackage.Entry entry=item.getValue();
            if(!item.getKey().endsWith(".nca") || entry.length<36549681L || entry.offset>length-base-entry.length) continue;
            if(++examined>32) break;
            long start=base+entry.offset;
            byte[] h=reader.headerSector(ch,start,1);
            ByteBuffer nca=le(h);
            if(nca.getInt(0)!=0x3341434e || h[5]!=0 || nca.getLong(16)!=TITLE) continue;
            byte[] ticket=null;
            if(nca.getLong(48)!=0 || nca.getLong(56)!=0) {
                StringBuilder name=new StringBuilder();
                for(int i=48;i<64;i++) name.append(String.format(java.util.Locale.ROOT,"%02x",h[i]&255));
                HorizonPackage.Entry signed=index.get(name+".tik");
                if(signed==null || signed.length!=0x2c0 || signed.offset>length-base-signed.length)
                    throw new IOException("当前包无匹配的通用票据");
                ticket=TitleIcon.bytes(ch,base+signed.offset,0x2c0);
            }
            long begin=Integer.toUnsignedLong(nca.getInt(64))*512, end=Integer.toUnsignedLong(nca.getInt(68))*512;
            if(nca.getLong(8)!=entry.length || begin<3072 || end<=begin || end>entry.length)
                throw new IOException("程序分区越界");
            byte[] fs=reader.headerSector(ch,start,2);
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            match(digest.digest(fs),h,128);
            ByteBuffer header=le(fs);
            long table=header.getLong(48), tableSize=header.getLong(56), pfs=header.getLong(64), bytes=header.getLong(72);
            if(fs[2]!=1 || fs[3]!=2 || fs[4]!=3 || header.getInt(40)!=BLOCK || header.getInt(44)!=2 ||
                bytes<BLOCK || bytes>64L*1024*1024 || tableSize!=((bytes+BLOCK-1)/BLOCK)*32 ||
                table<0 || pfs<0 || pfs>end-begin-bytes || table>pfs-tableSize)
                throw new IOException("ExeFS 布局不支持");
            Cipher meta=reader.sectionCipher(h,fs,begin+table,ticket);
            byte[] hashes=meta.doFinal(TitleIcon.bytes(ch,start+begin+table,(int)tableSize));
            match(digest.digest(hashes),fs,8);
            Cipher cipher=reader.sectionCipher(h,fs,begin+pfs,ticket);
            long pos=start+begin+pfs;
            byte[] first=block(ch,pos,BLOCK,cipher,hashes,0,digest);
            ByteArrayInputStream names=new ByteArrayInputStream(first);
            HorizonPackage.Entry main=HorizonPackage.index(new DataInputStream(names),bytes,false,false).get("main");
            if(main==null || (main.length!=36549681L && main.length!=36957366L)) throw new IOException(UNKNOWN);
            long offset=first.length-names.available()+main.offset;
            if(offset<0 || offset>bytes-main.length) throw new IOException("main 越界");
            // Bound the peak heap before reading a large image in the game process.
            Runtime vm=Runtime.getRuntime();
            if(vm.maxMemory()-vm.totalMemory()+vm.freeMemory()<150L*1024*1024)
                throw new IOException("可用应用堆不足，跳过独立验证");
            byte[] executable=new byte[(int)main.length];
            for(int at=0;at<bytes;at+=BLOCK) {
                byte[] chunk=at==0 ? first : block(ch,pos+at,(int)Math.min(BLOCK,bytes-at),cipher,hashes,at/BLOCK,digest);
                long from=Math.max(at,offset),to=Math.min(at+chunk.length,offset+main.length);
                if(to>from) System.arraycopy(chunk,(int)(from-at),executable,(int)(from-offset),(int)(to-from));
            }
            String identity=RuntimeCore.imageId(executable);
            if(!V0.equals(identity) && !UPDATE.equals(identity)) throw new IOException(UNKNOWN);
            return NsoImage.decodeVerifiedMain(executable);
        }
        return null;
    }

    private static byte[] block(FileChannel ch,long pos,int size,Cipher cipher,byte[] hashes,int number,MessageDigest sha)
            throws IOException,GeneralSecurityException {
        byte[] src=TitleIcon.bytes(ch,pos,size);
        byte[] data=hashes.length==(number+1)*32 ? cipher.doFinal(src) : cipher.update(src);
        if(data==null || data.length!=size) throw new IOException("本机 CTR 流未返回完整数据块");
        match(sha.digest(data),hashes,number*32);
        return data;
    }

    private static void match(byte[] actual,byte[] expected,int offset) throws IOException {
        if(!MessageDigest.isEqual(actual,Arrays.copyOfRange(expected,offset,offset+32)))
            throw new IOException("ExeFS 数据块校验失败");
    }

    static String verify(FileInputStream source,File config,boolean card) throws IOException,GeneralSecurityException {
        NsoImage main=load(source,config,card);
        if(main==null) return UNKNOWN;
        System.loadLibrary("hnr_runtime");
        String version=main.image.length==0x4597990?"v0":"1.1.0";
        return "王国之泪 "+version+" · "+replay(main.image);
    }

    private static native String replay(byte[] image);
}
