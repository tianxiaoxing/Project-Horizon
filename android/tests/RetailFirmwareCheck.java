// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

public final class RetailFirmwareCheck {
    private static String id(byte[] data) throws Exception {
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder text=new StringBuilder();
        for(int i=0;i<16;i++) text.append(String.format("%02x",digest[i]));
        return text.toString();
    }
    private static byte[] zip(int version,String bad) throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(bytes)) {
            for(int i=0;i<2;i++) {
                byte[] data=new byte[4096];
                data[0]=(byte)version;
                data[1]=(byte)i;
                String name=id(data)+(i==0?".cnmt.nca":".nca");
                zip.putNextEntry(new ZipEntry(i==1 && bad!=null ? bad : name));
                zip.write(data);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
    private static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    private static void install(File root,byte[] bytes) throws Exception {
        int[] last={0};
        int count=RetailFirmware.install(root,new ByteArrayInputStream(bytes),n->{
            check(last[0]<n);
            last[0]=n;
        });
        check(count==2 && last[0]==100);
    }
    public static void main(String[] args) throws Exception {
        File root=Files.createTempDirectory("hnr-system").toFile();
        File contents=new File(root,"suyu/nand/system/Contents");
        File current=new File(contents,"registered");
        try {
            install(root,zip(1,null));
            Set<String> old=Set.of(current.list());
            check(old.size()==2);
            for(byte[] bad:new byte[][]{zip(2,"../escape.nca"),zip(2,"f".repeat(32)+".nca"),
                    Arrays.copyOf(zip(2,null),65)}) {
                try { install(root,bad); throw new AssertionError("bad ZIP accepted"); }
                catch(IOException invalid) { check(Set.of(current.list()).equals(old)); }
            }
            check(current.renameTo(new File(contents,".hnr-previous")));
            RetailFirmware.recover(root);
            check(Set.of(current.list()).equals(old));
            install(root,zip(2,null));
            check(!Set.of(current.list()).equals(old) && contents.list().length==1);
            System.out.println("PASS firmware install, update, path confinement, integrity and recovery");
        } finally {
            if(current.isDirectory()) for(File f:current.listFiles()) Files.delete(f.toPath());
            for(File f=current;f!=null;f=f.getParentFile()) {
                Files.deleteIfExists(f.toPath());
                if(f.equals(root)) break;
            }
        }
    }
}
