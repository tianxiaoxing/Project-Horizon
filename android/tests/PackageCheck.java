// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

public final class PackageCheck {
    static byte[] fixture(String entry,byte[] contents) {
        byte[] name=(entry+"\0").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return ByteBuffer.allocate(0x50+name.length+contents.length).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x30534648).putInt(1).putInt(name.length).putInt(0)
            .putLong(0).putLong(contents.length).position(0x50).put(name).put(contents).array();
    }
    static void reject(byte[] data,boolean card) throws Exception {
        try { HorizonPackage.load(new ByteArrayInputStream(data),data.length,card); }
        catch(IOException expected) { System.out.println("PASS rejected "+expected.getMessage()); return; }
        throw new AssertionError("Unexpected package accepted");
    }
    static void fullPackage(byte[] prefix,long length,boolean card) throws Exception {
        try { HorizonPackage.game(new ByteArrayInputStream(prefix),length,card); }
        catch(HorizonPackage.FullPackage expected) {
            System.out.println("PASS routed to complete-file loader: "+expected.getMessage());
            return;
        }
        throw new AssertionError("Complete image reached the single-module loader");
    }
    static void badGame(byte[] data,boolean card,String reason) throws Exception {
        try { HorizonPackage.game(new ByteArrayInputStream(data),data.length,card); }
        catch(IOException expected) {
            if(!expected.getMessage().contains(reason)) throw expected;
            if(expected instanceof HorizonPackage.FullPackage) throw new AssertionError("Bad image forwarded");
            System.out.println("PASS game rejected "+expected.getMessage());
            return;
        }
        throw new AssertionError("Accepted damaged or unsupported game");
    }

    static void badNso(byte[] nso,String reason) throws Exception {
        try { NsoImage.decode(nso); }
        catch(IOException expected) {
            if(!expected.getMessage().contains(reason)) throw expected;
            return;
        }
        throw new AssertionError("Expected NSO rejection: "+reason);
    }

    static void compressedNso(byte[] nso,byte[] loader) throws Exception {
        NsoImage decoded=NsoImage.decode(nso);
        if(decoded.roStart!=0xb000 || decoded.dataStart!=0xe000 || decoded.bssSize!=0x8788 ||
                decoded.image.length!=0x11c50 || !Arrays.equals(Arrays.copyOf(decoded.image,loader.length),loader))
            throw new AssertionError("Decompressed image or BSS mismatch");
        System.out.println("PASS compressed NSO0 guest layout, LZ4 and SHA-256 match original hbl");
        // Keep two LZ4 segments, use an uncompressed third and disable its hash.
        ByteBuffer header=ByteBuffer.wrap(nso).order(ByteOrder.LITTLE_ENDIAN);
        int pos=header.getInt(0x30),len=header.getInt(0x38);
        byte[] mixed=Arrays.copyOf(nso,pos+len);
        System.arraycopy(decoded.image,decoded.dataStart,mixed,pos,len);
        mixed[12]=0x1b;
        mixed[0xe0]^=1;
        if(!Arrays.equals(decoded.image,NsoImage.decode(mixed).image))
            throw new AssertionError("Per-segment flags ignored");
        mixed[12]|=0x20;
        badNso(mixed,"SHA-256");
        mixed[12]=3;
        if(!Arrays.equals(decoded.image,NsoImage.decode(mixed).image))
            throw new AssertionError("Unchecked image mismatch");
        System.out.println("PASS mixed packed/plain NSO0 and optional per-segment hashes");

        for(int[] item:new int[][]{
                {0x10,0xfc},{0x14,1},{0x18,0xb001},{0x20,0x100},{0x24,1234},{0x34,0xb000},
                {0x38,-1},{0x3c,0x1000000},{0x3c,Integer.MAX_VALUE},{0x60,Integer.MAX_VALUE},
                {0x68,0},{0xa0,0},{0xc0,0},{0xe0,0}}) {
            byte[] broken=nso.clone();
            ByteBuffer.wrap(broken).order(ByteOrder.LITTLE_ENDIAN).putInt(item[0],item[1]);
            badNso(broken,"NSO0");
        }
        badNso(Arrays.copyOf(nso,nso.length-1),"文件段");
        badNso(Arrays.copyOf(nso,255),"长度");
        System.out.println("PASS rejected NSO0 overlaps, alignment errors, oversized BSS, bad lengths and hashes");
    }

    // Extra arguments: main.nso, example.nsp, example.xci and optionally the upstream NRO.
    static void gameRoundTrip(String[] argv) throws Exception {
        byte[] original=Files.readAllBytes(Path.of(argv[2]));
        NsoImage expected=NsoImage.decode(original);
        if(argv.length>5) {
            byte[] source=Files.readAllBytes(Path.of(argv[5]));
            if(source.length<expected.image.length ||
                    !Arrays.equals(expected.image,Arrays.copyOf(source,expected.image.length)))
                throw new AssertionError("NSO guest code differs from upstream NRO");
            byte[] damaged=original.clone();
            damaged[damaged.length-1]^=1;
            badNso(damaged,"SHA-256");
            System.out.println("PASS initialized guest bytes match upstream NRO, damaged raw segment rejected");
        }
        for(boolean card:new boolean[]{false,true}) {
            byte[] data=Files.readAllBytes(Path.of(argv[card?4:3]));
            // Exercise providers without a declared size or a working skip().
            InputStream stream=new ByteArrayInputStream(data) {
                @Override public long skip(long bytes) { return 0; }
            };
            byte[] actual=HorizonPackage.game(stream,-1,card);
            if(!Arrays.equals(actual,original)) throw new AssertionError("NSO mismatch");
            NsoImage decoded=NsoImage.decode(actual);
            if(!Arrays.equals(decoded.image,expected.image)) throw new AssertionError("NSO memory mismatch");
            System.out.println("PASS "+(card?"XCI":"NSP")+" -> Program NCA3 -> ExeFS -> NSO0 "+
                    actual.length+" bytes, guest image "+decoded.image.length+" BSS "+decoded.bssSize);
            badGame(Arrays.copyOf(data,data.length-1),card,"文件结构");
            if(card) {
                data[0x140]^=1;
                badGame(data,true,"SHA-256");
            } else {
                ByteBuffer bytes=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                int archive=16+24*bytes.getInt(4)+bytes.getInt(8);
                int section=archive+512*bytes.getInt(archive+0x240);
                int last=section+(int)(bytes.getLong(archive+0x440)+bytes.getLong(archive+0x448))-1;
                for(int pos:new int[]{archive+0x400,section,last}) {
                    data[pos]^=1;
                    badGame(data,false,"SHA-256");
                    data[pos]^=1;
                }
                data[archive+0x404]=3;
                java.security.MessageDigest sha=java.security.MessageDigest.getInstance("SHA-256");
                sha.update(data,archive+0x400,0x200);
                System.arraycopy(sha.digest(),0,data,archive+0x280,32);
                fullPackage(data,data.length,false);
                bytes.putInt(archive+0x244,-1);
                badGame(data,false,"文件结构");
            }
        }
    }

    // Exercise wraparound of the 64 KiB history with the longest possible
    // distance, overlapping matches and a nonzero offset in the destination.
    static void streamingLz4() throws Exception {
        ByteArrayOutputStream packed=new ByteArrayOutputStream();
        int literals=65537, distance=65535, match=2*65536+7;
        packed.write(0xff);
        int n=literals-15;
        while(n>=255) { packed.write(255); n-=255; }
        packed.write(n);
        byte[] reference=new byte[literals+match+5];
        new Random(1).nextBytes(reference);
        packed.write(reference,0,literals);
        packed.write(distance&255);
        packed.write(distance>>>8);
        n=match-19;
        while(n>=255) { packed.write(255); n-=255; }
        packed.write(n);
        for(int i=literals;i<literals+match;i++) reference[i]=reference[i-distance];
        packed.write(0x50);
        packed.write(reference,literals+match,5);
        byte[] actual=new byte[reference.length+2];
        HorizonPackage.inflate(packed.toByteArray(),0,packed.size(),actual,1,reference.length);
        if(actual[0]!=0 || actual[actual.length-1]!=0 ||
                !Arrays.equals(reference,Arrays.copyOfRange(actual,1,actual.length-1)))
            throw new AssertionError("Sliding LZ4 history mismatch");
        System.out.println("PASS LZ4 literal and overlapping match across multiple 64 KiB windows");
    }

    public static void main(String[] argv) throws Exception {
        streamingLz4();
        byte[] nsp=Files.readAllBytes(Path.of(argv[0]));
        byte[] code=HorizonPackage.load(new ByteArrayInputStream(nsp),nsp.length,false);
        if(code.length!=0x12000 || code[0x80]==0) throw new AssertionError("NSO image");
        System.out.println("PASS actual atmosphere/hbl.nsp main NSO0 decoded and hashed");
        byte[] extracted=HorizonPackage.game(new ByteArrayInputStream(nsp),nsp.length,false);
        if(!HorizonPackage.isLoader(extracted) || !Arrays.equals(code,HorizonPackage.loader(extracted)))
            throw new AssertionError("Standalone ExeFS regression");
        System.out.println("PASS standalone PFS0 original loader dispatch");
        compressedNso(extracted,code);
        // Add a third entry in the existing PFS0 name table padding.
        byte[] multi=new byte[nsp.length+24];
        System.arraycopy(nsp,0,multi,0,64);
        System.arraycopy(nsp,64,multi,88,nsp.length-64);
        ByteBuffer.wrap(multi).order(ByteOrder.LITTLE_ENDIAN).putInt(4,3).putInt(80,16)
            .position(104).put(new byte[]{'r','t','l','d',0});
        fullPackage(multi,multi.length,false);
        byte[] packed=Files.readAllBytes(Path.of(argv[1]));
        reject(packed,false);
        fullPackage(packed,packed.length,false);
        // An 8 GiB declared size with only the prefix readable verifies bounded routing.
        fullPackage(Arrays.copyOf(packed,4),8L<<30,false);
        byte[] head=new byte[0x104];
        System.arraycopy(new byte[]{'H','E','A','D'},0,head,0x100,4);
        fullPackage(head,8L<<30,true);
        try {
            HorizonPackage.inflate(new byte[]{(byte)0xf0,(byte)0xff,0},0,3,new byte[16],0,16);
            throw new AssertionError("LZ4 overflow accepted");
        } catch(IOException expected) { System.out.println("PASS LZ4 oversized literal rejected"); }
        reject(Arrays.copyOf(nsp,72),false);
        nsp[350]^=1;
        reject(nsp,false);
        byte[] inner=fixture("test.nca",new byte[32]);
        byte[] root=fixture("secure",inner);
        byte[] card=ByteBuffer.allocate(0x10000+root.length).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x100,0x44414548).putLong(0x130,0x10000).position(0x10000).put(root).array();
        try { HorizonPackage.load(new ByteArrayInputStream(card),card.length,true); throw new AssertionError("NCA launch accepted"); }
        catch(IOException expected) {
            if(!expected.getMessage().contains("1 个 NCA")) throw expected;
            System.out.println("PASS synthetic XCI index only, recognized unsupported NCA");
        }
        card[0x137]=127;
        reject(card,true);
        if(argv.length>2) gameRoundTrip(argv);
    }
}
