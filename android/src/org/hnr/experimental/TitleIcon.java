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

/** Read-only NCA access for control icons. Header and CTR primitives are shared with NvnProgram. */
final class TitleIcon {
    private final Map<String,byte[]> keys=new HashMap<>();
    private static final int SECTOR=512;
    private static final String[] AREA={"application","ocean","system"};

    TitleIcon(File config) throws IOException { this(config,false); }

    TitleIcon(File config,boolean program) throws IOException {
        if(!config.isFile()) return;
        try(BufferedReader in=new BufferedReader(new InputStreamReader(
                new FileInputStream(config),StandardCharsets.UTF_8))) {
            for(String line;(line=in.readLine())!=null;) {
                int sep=line.indexOf('=');
                if(sep<=0) continue;
                String name=line.substring(0,sep).trim().toLowerCase(Locale.ROOT);
                if(!name.equals("header_key") && !name.startsWith("key_area_key_") && !(program && name.startsWith("titlekek_"))) continue;
                String hex=line.substring(sep+1).split("#",2)[0].trim();
                if(hex.length()!=(name.equals("header_key")?64:32) || !hex.matches("[0-9a-fA-F]+")) continue;
                byte[] data=new byte[hex.length()/2];
                for(int i=0;i<data.length;i++) data[i]=(byte)Integer.parseInt(hex.substring(2*i,2*i+2),16);
                keys.put(name,data);
            }
        }
    }

    boolean available() { return keys.containsKey("header_key"); }

    static byte[] bytes(FileChannel ch,long pos,int size) throws IOException {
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

    byte[] headerSector(FileChannel channel,long start,int number) throws IOException,GeneralSecurityException {
        byte[] root=keys.get("header_key");
        if(root==null) throw new IOException("NCA 配置不可用");
        byte[] block=bytes(channel,start+SECTOR*(long)number,SECTOR);
        sector(block,number,aes(Arrays.copyOf(root,16),Cipher.DECRYPT_MODE),
                aes(Arrays.copyOfRange(root,16,32),Cipher.ENCRYPT_MODE));
        return block;
    }

    Cipher sectionCipher(byte[] h,byte[] fs,long offset,byte[] ticket) throws GeneralSecurityException,IOException {
        if(ticket!=null) {
            // Only a matching, common ticket supplied inside this package.
            if(ticket.length!=0x2c0 || little(ticket).getInt(0)!=0x10004 || ticket[0x281]!=0 ||
                    !MessageDigest.isEqual(Arrays.copyOfRange(h,48,64),Arrays.copyOfRange(ticket,0x2a0,0x2b0)))
                throw new IOException("程序和票据不匹配");
            int gen=Math.max(0,(ticket[0x285]&255)-1);
            byte[] local=keys.get(String.format(Locale.ROOT,"titlekek_%02x",gen));
            if(local==null) throw new IOException("本机配置与程序版本不匹配");
            return counterCipher(aes(local,Cipher.DECRYPT_MODE).doFinal(ticket,0x180,16),fs,offset);
        }
        int generation=Math.max(0,Math.max(h[6]&255,h[32]&255)-1);
        if((h[7]&255)>=AREA.length || (offset&15)!=0) throw new IOException("NCA 区域参数不支持");
        byte[] key=keys.get(String.format(Locale.ROOT,"key_area_key_%s_%02x",AREA[h[7]],generation));
        if(key==null) throw new IOException("本机配置与程序区域不匹配");
        return ctr(key,h,fs,offset);
    }

    private static Cipher ctr(byte[] key,byte[] h,byte[] fs,long offset) throws GeneralSecurityException {
        return counterCipher(aes(key,Cipher.DECRYPT_MODE).doFinal(h,288,16),fs,offset);
    }

    private static Cipher counterCipher(byte[] content,byte[] fs,long offset) throws GeneralSecurityException {
        byte[] counter=new byte[16];
        for(int i=0;i<8;i++) counter[i]=fs[327-i];
        ByteBuffer.wrap(counter).putLong(8,offset/16);
        Cipher ctr=Cipher.getInstance("AES/CTR/NoPadding");
        ctr.init(Cipher.DECRYPT_MODE,new SecretKeySpec(content,"AES"),new IvParameterSpec(counter));
        return ctr;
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
        displayTitle=null;
        if(offset<0 || length<16 || offset>channel.size()-length) return null;
        return read((pos,size)->bytes(channel,offset+pos,size),length,card);
    }

    // Reuse the exact same bounded parser for a local file and HTTP Range.
    byte[] read(Source source,long length,boolean card) throws IOException,GeneralSecurityException {
        displayTitle=null;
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
            Cipher ctr=ctr(key,h,fs,section+rom);
            byte[] data=ctr.doFinal(source.at(start+section+rom,(int)size));
            byte[] icon=icon(data);
            if(icon!=null) return icon;
        }
        return null;
    }

    private String displayTitle;
    String displayTitle() { return displayTitle; }

    // NACP begins with 16 fixed-size language records. Keep the source
    // filename for the library and use the embedded title on screen.
    static String title(byte[] rom,int offset) {
        if(offset<0 || offset>rom.length-16*0x300) return null;
        for(int language:new int[]{14,13,0,1,2,3,4,5,6,7,8,9,10,11,12,15}) {
            int at=offset+language*0x300,end=at;
            while(end<at+0x200 && rom[end]!=0) end++;
            if(end==at) continue;
            String text=new String(rom,at,end-at,StandardCharsets.UTF_8)
                    .replaceAll("[\\p{Cntrl}\\p{Cf}\\p{Z}]+"," ").trim();
            if(!text.isEmpty() && text.indexOf(0xfffd)<0) return text;
        }
        return null;
    }

    private byte[] icon(byte[] rom) {
        displayTitle=null;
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
            if(name.equals("control.nacp")) {
                long start=b.getLong(pos+8), bytes=b.getLong(pos+16);
                if(start>=0 && bytes>=16*0x300 && start<=rom.length-data-bytes)
                    displayTitle=title(rom,(int)(data+start));
            } else if(name.startsWith("icon_") && name.endsWith(".dat")) {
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
