// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.*;
import android.os.Bundle;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Run with the ARM64 compatibility APK. Synthetic data, no user content. */
public final class NszCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    // A standard Zstandard frame expanding to 4096 repetitions of "hnr!".
    private static byte[] sample(boolean block,boolean corrupt) {
        byte[] frame=Base64.getDecoder().decode("KLUv/WAAP2UAACBobnIhAQD5f94RAQ==");
        int ncz=16384+80+(block?28:0)+frame.length;
        ByteBuffer b=ByteBuffer.allocate(80+ncz).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x30534650).putInt(1).putInt(40).putInt(0).putLong(0).putLong(ncz).putLong(0);
        b.put("0840e54463706c59816b5f3c75cac21d.ncz".getBytes(StandardCharsets.US_ASCII));
        if(corrupt) b.put(40,(byte)'a');
        b.position(80+16384);
        b.put("NCZSECTN".getBytes(StandardCharsets.US_ASCII)).putLong(1);
        b.putLong(16384).putLong(16384).putLong(1).put(new byte[40]);
        if(block) {
            b.put("NCZBLOCK".getBytes(StandardCharsets.US_ASCII)).put(new byte[]{2,1,0,14});
            b.putInt(1).putLong(16384).putInt(frame.length);
        }
        return b.put(frame).array();
    }

    private static void check(File part,boolean block,boolean corrupt) throws Exception {
        byte[] data=sample(block,corrupt);
        InputStream in=new ByteArrayInputStream(data);
        HorizonPackage.Pfs table=new HorizonPackage.Pfs(in,data.length);
        try {
            Nsz.expand(table,in,data.length,part,n->{});
            if(corrupt) throw new AssertionError("Accepted corrupt content ID");
        } catch(IOException e) {
            if(corrupt && e.getMessage().contains("校验不一致")) return;
            throw e;
        }
        byte[] expected=Arrays.copyOf(data,80+32768);
        expected[75]='a';
        ByteBuffer.wrap(expected).order(ByteOrder.LITTLE_ENDIAN).putLong(24,32768);
        byte[] text="hnr!".getBytes(StandardCharsets.US_ASCII);
        for(int i=80+16384;i<expected.length;i++) expected[i]=text[i%4];
        if(!Arrays.equals(expected,Files.readAllBytes(part.toPath()))) throw new AssertionError("NSP mismatch");
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            System.loadLibrary("hnr_runtime");
            File part=File.createTempFile("hnr-decoder-", ".part",getTargetContext().getCacheDir());
            try {
                check(part,false,false);
                check(part,true,false);
                check(part,true,true);
            } finally { Files.deleteIfExists(part.toPath()); }
            result.putString("stream","PASS NSZ solid/block, NSP byte equality, content ID rejection");
            finish(Activity.RESULT_OK,result);
        } catch(Throwable error) {
            result.putString("stream",android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
