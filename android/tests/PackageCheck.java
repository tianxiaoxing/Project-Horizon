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
    public static void main(String[] argv) throws Exception {
        byte[] nsp=Files.readAllBytes(Path.of(argv[0]));
        byte[] code=HorizonPackage.load(new ByteArrayInputStream(nsp),nsp.length,false);
        if(code.length!=0x12000 || code[0x80]==0) throw new AssertionError("NSO image");
        System.out.println("PASS actual atmosphere/hbl.nsp main NSO0 decoded and hashed");
        reject(Files.readAllBytes(Path.of(argv[1])),false);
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
    }
}
