// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;

/** Random-access Control NCA metadata only. No executable or game data is extracted. */
final class TitleIcon {
    private final Map<String,byte[]> keys=new HashMap<>();
    private static final int SECTOR=512;
    private static final String[] AREA={"application","ocean","system"};

    TitleIcon(File config) throws IOException {
        if(!config.isFile()) return;
        try(BufferedReader in=new BufferedReader(new InputStreamReader(
                new FileInputStream(config),StandardCharsets.UTF_8))) {
            for(String line;(line=in.readLine())!=null;) {
                int sep=line.indexOf('=');
                if(sep<=0) continue;
                String name=line.substring(0,sep).trim().toLowerCase(Locale.ROOT);
                if(!name.equals("header_key") && !name.startsWith("key_area_key_")) continue;
                String hex=line.substring(sep+1).split("#",2)[0].trim();
                if(hex.length()!=(name.equals("header_key")?64:32) || !hex.matches("[0-9a-fA-F]+")) continue;
                byte[] data=new byte[hex.length()/2];
                for(int i=0;i<data.length;i++) data[i]=(byte)Integer.parseInt(hex.substring(2*i,2*i+2),16);
                keys.put(name,data);
            }
        }
    }

    boolean available() { return keys.containsKey("header_key"); }

    private static byte[] bytes(FileChannel ch,long pos,int size) throws IOException {
        ByteBuffer block=ByteBuffer.allocate(size);
        while(block.hasRemaining()) if(ch.read(block,pos+block.position())<=0) throw new EOFException();
        return block.array();
    }
    private static ByteBuffer little(byte[] data) { return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN); }
    private static Cipher aes(byte[] key,int mode) throws GeneralSecurityException {
        Cipher result=Cipher.getInstance("AES/ECB/NoPadding");
        result.init(mode,new SecretKeySpec(key,"AES"));
        return result;
    }

    // NCA headers use sector tweaks. Android's default provider has no portable XTS name.
    private static void sector(byte[] data,int number,Cipher block,Cipher tweak) throws GeneralSecurityException {
        byte[] mask=tweak.doFinal(ByteBuffer.allocate(16).putLong(8,number).array());
        byte[] masks=new byte[SECTOR];
        for(int pos=0;pos<SECTOR;pos+=16) {
            int carry=0;
            for(int j=0;j<16;j++) {
                masks[pos+j]=mask[j];
                int b=mask[j]&255;
                mask[j]=(byte)((b<<1)|carry);
                carry=b>>>7;
            }
            if(carry!=0) mask[0]^=(byte)0x87;
        }
        for(int i=0;i<SECTOR;i++) data[i]^=masks[i];
        byte[] decoded=block.doFinal(data);
        for(int i=0;i<SECTOR;i++) data[i]=(byte)(decoded[i]^masks[i]);
    }

    interface Source { byte[] at(long position,int length) throws IOException; }

    static Source segmented(long size,Source fetch) {
        return new Source() {
            int remaining=8*1024*1024, requests;
            byte[] cached;
            long base;
            @Override public byte[] at(long position,int length) throws IOException {
                if(length<=0 || position<0 || position>size-length) throw new EOFException();
                if(cached==null || position<base || position-base>cached.length-length) {
                    int read=(int)Math.min(size-position,Math.max(8192,length));
                    if(++requests>20 || read>remaining) throw new IOException("Thumbnail read limit");
                    remaining-=read;
                    cached=fetch.at(position,read);
                    if(cached.length!=read) throw new EOFException();
                    base=position;
                }
                int off=(int)(position-base);
                return Arrays.copyOfRange(cached,off,off+length);
            }
        };
    }

    byte[] read(FileChannel channel,long offset,long length,boolean card) throws IOException,GeneralSecurityException {
        if(offset<0 || length<16 || offset>channel.size()-length) return null;
        return read((pos,size)->bytes(channel,offset+pos,size),length,card);
    }

    // Reuse the exact same bounded parser for a local file and HTTP Range.
    byte[] read(Source source,long length,boolean card) throws IOException,GeneralSecurityException {
        if(!available() || length<16) return null;
        class Cursor extends InputStream {
            long pos;
            @Override public int read() throws IOException {
                if(pos>=length) return -1;
                return source.at(pos++,1)[0]&255;
            }
            @Override public int read(byte[] dst,int off,int len) throws IOException {
                if(len==0) return 0;
                if(pos>=length) return -1;
                int count=(int)Math.min(length-pos,len);
                System.arraycopy(source.at(pos,count),0,dst,off,count);
                pos+=count;
                return count;
            }
            @Override public long skip(long n) throws IOException {
                if(n<0 || pos>length-n) throw new EOFException();
                pos+=n;
                return n;
            }
        }
        Cursor stream=new Cursor();
        Map<String,HorizonPackage.Entry> items=HorizonPackage.index(new DataInputStream(stream),length,card,false);
        long base=stream.pos;
        byte[] header=keys.get("header_key");
        Cipher decrypt=aes(Arrays.copyOf(header,16),Cipher.DECRYPT_MODE);
        Cipher tweak=aes(Arrays.copyOfRange(header,16,32),Cipher.ENCRYPT_MODE);
        int examined=0;
        for(Map.Entry<String,HorizonPackage.Entry> item:items.entrySet()) {
            String name=item.getKey().toLowerCase(Locale.ROOT);
            HorizonPackage.Entry entry=item.getValue();
            if(!name.endsWith(".nca") || name.endsWith(".cnmt.nca") || entry.length<3072 ||
                    entry.length>64L*1024*1024 || entry.offset>length-base-entry.length) continue;
            if(++examined>128) break;
            long start=base+entry.offset;
            byte[] h=source.at(start+512,512);
            sector(h,1,decrypt,tweak);
            ByteBuffer nca=little(h);
            if(nca.getInt(0)!=0x3341434e || h[5]!=2 || nca.getLong(8)!=entry.length ||
                    nca.getLong(48)!=0 || nca.getLong(56)!=0 || (h[7]&255)>=AREA.length) continue;
            int generation=Math.max(0,Math.max(h[6]&255,h[32]&255)-1);
            byte[] key=keys.get(String.format(Locale.ROOT,"key_area_key_%s_%02x",AREA[h[7]],generation));
            if(key==null) continue;
            byte[] fs=source.at(start+1024,512);
            sector(fs,2,decrypt,tweak);
            long section=Integer.toUnsignedLong(nca.getInt(64))*512;
            long end=Integer.toUnsignedLong(nca.getInt(68))*512;
            if(fs[2]!=0 || fs[3]!=3 || fs[4]!=3 || little(fs).getInt(20)!=7 ||
                    section<3072 || end>entry.length || end-section<80) continue;
            long rom=little(fs).getLong(144), size=little(fs).getLong(152);
            if(rom<0 || size<80 || size>end-section || rom>end-section-size || size>16*1024*1024) continue;
            byte[] content=aes(key,Cipher.DECRYPT_MODE).doFinal(h,288,16);
            byte[] counter=new byte[16];
            for(int i=0;i<8;i++) counter[i]=fs[327-i];
            ByteBuffer.wrap(counter).putLong(8,(section+rom)/16);
            Cipher ctr=Cipher.getInstance("AES/CTR/NoPadding");
            ctr.init(Cipher.DECRYPT_MODE,new SecretKeySpec(content,"AES"),new IvParameterSpec(counter));
            byte[] data=ctr.doFinal(source.at(start+section+rom,(int)size));
            byte[] icon=icon(data);
            if(icon!=null) return icon;
        }
        return null;
    }

    private static byte[] icon(byte[] rom) {
        ByteBuffer b=little(rom);
        if(b.getLong(0)!=80) return null;
        long table=b.getLong(56), size=b.getLong(64), data=b.getLong(72);
        if(table<80 || size<32 || table>rom.length || size>rom.length-table || data<80 || data>=rom.length)
            return null;
        int best=3,from=0,count=0;
        for(int pos=(int)table;pos<=table+size-32;) {
            int len=b.getInt(pos+28);
            if(len<0 || len>255 || len>table+size-pos-32) break;
            String name=new String(rom,pos+32,len,StandardCharsets.UTF_8);
            if(name.startsWith("icon_") && name.endsWith(".dat")) {
                int score=name.contains("SimplifiedChinese")?0:name.contains("AmericanEnglish")?1:2;
                long start=b.getLong(pos+8), bytes=b.getLong(pos+16);
                if(score<best && start>=0 && bytes>=4 && bytes<=1024*1024 && start<=rom.length-data-bytes) {
                    int at=(int)(data+start);
                    if((rom[at]&255)==255 && (rom[at+1]&255)==216) {
                        best=score;from=at;count=(int)bytes;
                    }
                }
            }
            pos+=32+((len+3)&~3);
        }
        return best==3?null:Arrays.copyOfRange(rom,from,from+count);
    }
}
