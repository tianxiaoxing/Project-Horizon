// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public class PackageCheckTest {
    static final PackageCheck.Progress silent=(s,n,total)->{};
    static byte[] image(long seed) throws Exception {
        byte[] body=new byte[(1<<20)+17023];
        new Random(seed).nextBytes(body);
        String id=PackageCheck.hex(MessageDigest.getInstance("SHA-256").digest(body)).substring(0,32);
        // The file's sector boundaries and the embedded NCA's start differ by 512.
        ByteBuffer f=ByteBuffer.allocate(512+body.length).order(ByteOrder.LITTLE_ENDIAN);
        f.putInt(0x30534650).putInt(1).putInt(472).putInt(0);
        f.putLong(0).putLong(body.length).putLong(0).put((id+".nca").getBytes("US-ASCII"));
        f.position(512).put(body);
        return f.array();
    }
    static void attempt(byte[] a,byte[] b,byte[] want) throws Exception {
        Path left=Files.createTempFile("hnr-a",".nsp"),right=Files.createTempFile("hnr-b",".nsp");
        try(FileInputStream x=new FileInputStream(Files.write(left,a).toFile());
            FileInputStream y=new FileInputStream(Files.write(right,b).toFile())) {
            PackageCheck source=new PackageCheck(x,false),other=new PackageCheck(y,false);
            source.check(silent,"scan");
            if(source.bad.size()!=1) throw new AssertionError("missed damaged content");
            try {
                source.plan(other,silent);
                if(want==null) throw new AssertionError("accepted incompatible or damaged copy");
            } catch(PackageCheck.Problem rejected) {
                if(want==null) return;
                throw rejected;
            }
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            source.write(other,out,silent);
            if(!Arrays.equals(out.toByteArray(),want)) throw new AssertionError("wrong reconstruction");
            try {
                source.check((s,n,t)->{throw new InterruptedIOException();},"cancel");
                throw new AssertionError("ignored cancellation");
            } catch(InterruptedIOException expected) { /* cancellation reached reader */ }
        } finally { Files.deleteIfExists(left); Files.deleteIfExists(right); }
    }
    public static void main(String[] args) throws Exception {
        byte[] good=image(1),a=good.clone(),b=good.clone();
        a[981]^=1;
        Arrays.fill(b,(1<<20)-4096,(1<<20)+4096,(byte)0);
        attempt(a,good,good);
        attempt(a,b,good);
        attempt(b,a,good);
        attempt(b,b,null);
        attempt(a,image(2),null);
        System.out.println("PASS package check: whole replacement, unaligned two-way merge, refusal and cancellation");
    }
}
