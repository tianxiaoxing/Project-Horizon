// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.*;
import java.security.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Expand an indexed PFS0 package into one private, seekable NSP. Never use
 * an entry name as a filesystem path. Only publish after every NCZ verifies. */
final class Nsz {
    private static final int CHUNK=256*1024, HEAD=0x4000;
    private static final long RESERVE=64L<<20;
    private static native long openZstd();
    private static native void closeZstd(long handle);
    private static native long decode(long handle,ByteBuffer src,int offset,int count,ByteBuffer dst);

    private final DataInputStream in;
    private final RandomAccessFile out;
    private final File dir;
    private final RetailContent.Progress progress;
    private final long total;
    private final byte[] buf=new byte[CHUNK], encoded=new byte[CHUNK+16];
    private final ByteBuffer src=ByteBuffer.allocateDirect(CHUNK),dst=ByteBuffer.allocateDirect(CHUNK);
    private long position;
    private int last;

    private Nsz(InputStream input,RandomAccessFile file,File dir,long total,RetailContent.Progress progress) {
        in=new DataInputStream(input);
        out=file;
        this.dir=dir;
        this.total=total;
        this.progress=progress;
    }

    private static void check(boolean condition) throws IOException {
        if(!condition) throw new IOException("NSZ 目录或 NCZ 数据不完整，请检查文件");
    }
    private void space(long bytes) throws IOException {
        long free=dir.getUsableSpace();
        if(bytes>free-RESERVE) throw new IOException("NSZ 解压空间不足，还需约 "+
                (long)Math.ceil((bytes+RESERVE-(double)free)/(1L<<20))+" MiB");
    }
    private void read(byte[] data,int len) throws IOException {
        in.readFully(data,0,len);
        position+=len;
        int percent=total<=0?-2:(int)Math.min(99,position*100.0/total);
        progress.update(percent==last?-1:percent);
        last=percent;
    }
    private ByteBuffer bytes(int n) throws IOException {
        byte[] b=new byte[n];
        read(b,n);
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    static long expand(HorizonPackage.Pfs pfs,InputStream tail,long size,File part,
                       RetailContent.Progress progress) throws IOException {
        check(pfs.compressed>0);
        try(RandomAccessFile file=new RandomAccessFile(part,"rw")) {
            file.setLength(0);
            Nsz n=new Nsz(tail,file,part.getParentFile(),size,progress);
            n.write(pfs);
            file.getFD().sync();
            progress.update(100);
            return file.length();
        } catch(GeneralSecurityException e) {
            throw new IOException("NCZ 分区还原失败",e);
        } catch(EOFException e) {
            throw new IOException("NSZ 数据已截断",e);
        }
    }

    private void write(HorizonPackage.Pfs pfs) throws IOException,GeneralSecurityException {
        ByteBuffer table=ByteBuffer.wrap(pfs.header.clone()).order(ByteOrder.LITTLE_ENDIAN);
        String[] names=pfs.files.keySet().toArray(new String[0]);
        List<Integer> order=new ArrayList<>();
        for(int i=0;i<names.length;i++) order.add(i);
        order.sort(Comparator.comparingLong((Integer i)->pfs.files.get(names[i]).offset)
                .thenComparingLong(i->pfs.files.get(names[i]).length));
        out.write(table.array());
        position=table.capacity();
        for(int i:order) {
            String name=names[i].toLowerCase(Locale.ROOT);
            HorizonPackage.Entry e=pfs.files.get(names[i]);
            long gap=e.offset-(position-table.capacity());
            check(gap>=0);
            while(gap>0) {
                int n=(int)Math.min(gap,CHUNK);
                read(buf,n);
                gap-=n;
            }
            long begin=out.getFilePointer();
            int record=16+i*24;
            if(name.endsWith(".ncz")) {
                check(name.matches("[0-9a-f]{32}(?:\\.cnmt)?\\.ncz"));
                int start=16+24*names.length+table.getInt(record+16);
                table.put(start+name.length()-1,(byte)'a');
                check(e.length>=HEAD+16 && e.length<=Long.MAX_VALUE-position);
                unpack(name,position+e.length);
            } else {
                space(e.length);
                for(long left=e.length;left>0;) {
                    int n=(int)Math.min(left,CHUNK);
                    read(buf,n);
                    out.write(buf,0,n);
                    left-=n;
                }
            }
            table.putLong(record,begin-table.capacity());
            table.putLong(record+8,out.getFilePointer()-begin);
        }
        out.seek(0);
        out.write(table.array());
    }

    private final class Sections {
        final MessageDigest hash=MessageDigest.getInstance("SHA-256");
        final ByteBuffer records;
        final long end;
        long cursor=HEAD;
        long limit=HEAD;
        Cipher cipher;

        Sections(ByteBuffer records) throws IOException,GeneralSecurityException {
            this.records=records;
            long at=HEAD;
            for(int i=0;i<records.capacity();i+=64) {
                long offset=records.getLong(i),len=records.getLong(i+8),type=records.getLong(i+16);
                check(offset>=0 && len>0 && offset<=Long.MAX_VALUE-len && offset<=at);
                check((i==0 || offset==at) && offset+len>at && (type==0 || type==1 || type==3 || type==4));
                at=offset+len;
            }
            end=at;
            space(end);
        }
        private void next() throws IOException,GeneralSecurityException {
            check(records.remaining()>=64);
            limit=records.getLong()+records.getLong();
            long type=records.getLong();
            records.getLong();
            byte[] key=new byte[16],iv=new byte[16];
            records.get(key).get(iv);
            try {
                cipher=null;
                if(type==3 || type==4) {
                    ByteBuffer.wrap(iv).putLong(8,cursor>>>4);
                    cipher=Cipher.getInstance("AES/CTR/NoPadding");
                    cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new IvParameterSpec(iv));
                    if((cursor&15)!=0) cipher.update(new byte[(int)(cursor&15)]);
                }
            } finally {
                Arrays.fill(key,(byte)0);
                Arrays.fill(iv,(byte)0);
            }
        }
        void emit(int length) throws IOException,GeneralSecurityException {
            check(length<=end-cursor);
            for(int start=0;start<length;) {
                if(cursor==limit) next();
                int n=(int)Math.min(limit-cursor,length-start);
                if(cipher==null) {
                    out.write(buf,start,n);
                    hash.update(buf,start,n);
                } else {
                    int count=cipher.update(buf,start,n,encoded,0);
                    if(cursor+n==limit) count+=cipher.doFinal(encoded,count);
                    out.write(encoded,0,count);
                    hash.update(encoded,0,count);
                }
                start+=n;
                cursor+=n;
            }
        }
    }

    private void unpack(String name,long boundary) throws IOException,GeneralSecurityException {
        long start=out.getFilePointer();
        byte[] head=bytes(HEAD).array();
        ByteBuffer marker=bytes(16);
        check(marker.getLong()==0x4e544345535a434eL); // NCZSECTN
        long count=marker.getLong();
        check(count>=1 && count<=4096 && boundary-position>=count*64+8);
        ByteBuffer records=bytes((int)count*64);
        try {
            Sections s=new Sections(records);
            out.write(head);
            s.hash.update(head);
            ByteBuffer prefix=bytes(8);
            if(prefix.getLong()==0x4b434f4c425a434eL) { // NCZBLOCK
                check(boundary-position>=16);
                ByteBuffer spec=bytes(16);
                int exp=spec.get(3)&255,blocks=spec.getInt(4);
                long size=spec.getLong(8);
                check(exp>=14 && exp<=32 && blocks>0 && blocks<=4194304 && size==s.end-HEAD);
                long block=1L<<exp;
                check(blocks==(size-1)/block+1 && blocks*4L<=boundary-position);
                ByteBuffer lengths=bytes(blocks*4);
                for(int i=0;i<blocks;i++) {
                    long packed=Integer.toUnsignedLong(lengths.getInt());
                    long plain=Math.min(block,s.end-s.cursor);
                    check(packed>0 && packed<=plain && packed<=boundary-position);
                    long expected=s.cursor+plain;
                    if(plain==packed) {
                        while(packed>0) {
                            int n=(int)Math.min(CHUNK,packed);
                            read(buf,n);
                            s.emit(n);
                            packed-=n;
                        }
                    } else inflate(s,position+packed,0);
                    check(s.cursor==expected);
                }
            } else {
                src.clear();
                src.put(prefix.array());
                inflate(s,boundary,8);
            }
            check(position==boundary && s.cursor==s.end && out.getFilePointer()-start==s.end);
            byte[] digest=s.hash.digest();
            for(int i=0;i<16;i++) if((digest[i]&255)!=Integer.parseInt(name.substring(i*2,i*2+2),16))
                throw new IOException("NCZ 还原内容校验不一致，已停止加载");
        } finally {
            Arrays.fill(records.array(),(byte)0);
        }
    }

    private void inflate(Sections sections,long boundary,int count) throws IOException,GeneralSecurityException {
        long handle=openZstd();
        if(handle==0) throw new IOException("当前核心无法使用 NSZ 解码器");
        try {
            int offset=0;
            while(true) {
                if(count==0 && position<boundary) {
                    count=(int)Math.min(boundary-position,CHUNK);
                    read(buf,count);
                    src.clear();
                    src.put(buf,0,count);
                    offset=0;
                }
                long result=decode(handle,src,offset,count,dst);
                if(result<0) throw new IOException("NCZ 压缩数据损坏或窗口过大");
                int produced=(int)result,used=(int)((result>>>32)&0x3fffffff);
                check(used<=count && produced>=0 && produced<=CHUNK);
                offset+=used;
                count-=used;
                if(produced>0) {
                    dst.clear();
                    dst.get(buf,0,produced);
                    sections.emit(produced);
                    progress.update(-1);
                }
                if((result>>>62)==1 && count==0 && position==boundary) return;
                check(used!=0 || produced!=0);
            }
        } finally { closeZstd(handle); }
    }
}
