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
final class NvnProgram extends InputStream {
    private static final long TITLE=0x0100f2c0115b6000L;
    private static final String V0="faf81f8a609ff61a6322d04948132b5929af9f6e2398e0e0ebbe819b8ba3eaab";
    private static final String UPDATE="1664b8cf664524d90ca64deb3ce41709266457df966dcb499485267554eb8cec";
    private static final int BLOCK=65536;
    static final String UNKNOWN="未适配此程序，目前支持《王国之泪》本体 v0 和 1.1.0 的已验证版本";
    private static ByteBuffer le(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }

    // Null means there is no matching program. A bad program stops this check only.
    static NvnProgram open(FileInputStream in,File config,boolean card) throws IOException,GeneralSecurityException {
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
            return new NvnProgram(ch,start+begin+pfs,(int)bytes,cipher,hashes);
        }
        return null;
    }

    private final FileChannel channel;
    private final long origin;
    private final int length,begin,end;
    final int imageSize;
    private final Cipher cipher;
    private final byte[] hashes;
    private final MessageDigest blockDigest,programDigest;
    private final byte[] encrypted=new byte[BLOCK],plain=new byte[BLOCK];
    private int next,at,stop;

    private NvnProgram(FileChannel channel,long origin,int length,Cipher cipher,byte[] hashes)
            throws IOException,GeneralSecurityException {
        this.channel=channel;
        this.origin=origin;
        this.length=length;
        this.cipher=cipher;
        this.hashes=hashes;
        blockDigest=MessageDigest.getInstance("SHA-256");
        programDigest=MessageDigest.getInstance("SHA-256");
        readBlock();
        ByteArrayInputStream names=new ByteArrayInputStream(plain);
        HorizonPackage.Entry main=HorizonPackage.index(new DataInputStream(names),length,false,false).get("main");
        if(main==null || (main.length!=36549681L && main.length!=36957366L)) throw new IOException(UNKNOWN);
        long offset=BLOCK-names.available()+main.offset;
        if(offset<0 || offset>length-main.length) throw new IOException("main 越界");
        begin=(int)offset;
        end=begin+(int)main.length;
        imageSize=main.length==36549681L?0x4597990:0x4672c50;
        exposeMain(0);
    }

    // One checked ExeFS block at a time. Hash the exact bytes delivered to
    // the decoder (including NSO padding), without retaining a second image.
    private void readBlock() throws IOException {
        int count=Math.min(BLOCK,length-next);
        ByteBuffer src=ByteBuffer.wrap(encrypted,0,count);
        while(src.hasRemaining()) if(channel.read(src,origin+next+src.position())<=0) throw new EOFException();
        try {
            int written=next+count==length?cipher.doFinal(encrypted,0,count,plain):cipher.update(encrypted,0,count,plain);
            if(written!=count) throw new IOException("本机 CTR 流未返回完整数据块");
        } catch(GeneralSecurityException failure) {
            throw new IOException("ExeFS 分块读取失败",failure);
        }
        blockDigest.update(plain,0,count);
        match(blockDigest.digest(),hashes,(next/BLOCK)*32);
        next+=count;
    }

    private void exposeMain(int start) {
        stop=Math.min(next,end)-start;
        at=Math.min(stop,Math.max(0,begin-start));
        programDigest.update(plain,at,stop-at);
    }

    private boolean availableBlock() throws IOException {
        while(at==stop && next<end) {
            int start=next;
            readBlock();
            exposeMain(start);
        }
        return at<stop;
    }

    @Override public int read() throws IOException {
        return availableBlock()?plain[at++]&255:-1;
    }

    @Override public int read(byte[] dst,int off,int len) throws IOException {
        if(off<0 || len<0 || off>dst.length-len) throw new IndexOutOfBoundsException();
        if(len==0) return 0;
        if(!availableBlock()) return -1;
        int count=Math.min(len,stop-at);
        System.arraycopy(plain,at,dst,off,count);
        at+=count;
        return count;
    }

    // JNI calls this synchronously on a zeroed anonymous mapping. Do not
    // retain its buffer. No guest instruction runs until all checks succeed.
    void decodeInto(ByteBuffer image) throws IOException {
        NsoImage.decodeMain(new DataInputStream(this),end-begin,image);
        if(availableBlock()) throw new IOException("NSO0 主程序读取不完整");
        while(next<length) readBlock();
        StringBuilder hex=new StringBuilder(64);
        for(byte value:programDigest.digest()) {
            hex.append(Character.forDigit((value>>>4)&15,16));
            hex.append(Character.forDigit(value&15,16));
        }
        if(!(imageSize==0x4597990?V0:UPDATE).contentEquals(hex)) throw new IOException(UNKNOWN);
    }

    private static void match(byte[] actual,byte[] expected,int offset) throws IOException {
        if(!MessageDigest.isEqual(actual,Arrays.copyOfRange(expected,offset,offset+32)))
            throw new IOException("ExeFS 数据块校验失败");
    }

    static String verify(FileInputStream source,File config,boolean card) throws IOException,GeneralSecurityException {
        NvnProgram main=open(source,config,card);
        if(main==null) return UNKNOWN;
        System.loadLibrary("hnr_runtime");
        String version=main.imageSize==0x4597990?"v0":"1.1.0";
        return "王国之泪 "+version+" · "+main.replay(main.imageSize);
    }

    private native String replay(int bytes) throws IOException;
}
