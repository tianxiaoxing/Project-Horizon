// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class DocumentCheck {
    private static void verify(byte[] head,String display,String expected,long size) throws IOException {
        InputStream shortReads=new ByteArrayInputStream(head) {
            @Override public synchronized int read(byte[] b,int off,int len) {
                return super.read(b,off,Math.min(7,len));
            }
        };
        PushbackInputStream in=new PushbackInputStream(shortReads,HorizonPackage.PREFIX);
        String kind=HorizonPackage.identify(in,display);
        if(!expected.equals(kind)) throw new AssertionError(kind);
        if(size>0 && (kind.equals("XCI") || kind.equals("NSP"))) {
            if(!HorizonPackage.gameName(display,kind).endsWith("."+kind.toLowerCase(Locale.ROOT)))
                throw new AssertionError("wrong persisted type");
            try {
                HorizonPackage.document(in,size,kind.equals("XCI"));
                throw new AssertionError("full game went to homebrew");
            } catch(HorizonPackage.FullPackage expectedRoute) { }
        } else if(!Arrays.equals(head,in.readAllBytes())) throw new AssertionError("lost bytes");
    }

    public static void main(String[] args) throws Exception {
        byte[] xci=new byte[260],nsp=new byte[260],nro=new byte[512];
        System.arraycopy(new byte[]{'H','E','A','D'},0,xci,256,4);
        System.arraycopy(new byte[]{'P','F','S','0'},0,nsp,0,4);
        System.arraycopy(new byte[]{'N','R','O','0'},0,nro,16,4);
        for(String name:new String[]{"","file.bin","123","copy.xci (1)","test.nsp","test.xci","test.nsz"}) {
            verify(xci,name,"XCI",17536620544L);
            verify(nsp,name,"NSP",332779456L);
            verify(nro,name,"NRO",-1);
        }
        byte[] table=java.nio.ByteBuffer.allocate(79).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(0x30534650).putInt(1).putInt(39).putInt(0).putLong(0).putLong(17536620544L)
                .putLong(0).put("0123456789abcdef0123456789abcdef.nca".getBytes()).array();
        for(String ext:new String[]{".nca",".ncz",".tik"}) {
            byte[] entry=table.clone();
            byte[] name=("0100f2c0115b6800"+"0".repeat(16)+ext).getBytes();
            System.arraycopy(name,0,entry,40,name.length);
            HorizonPackage.Pfs index=new HorizonPackage.Pfs(new ByteArrayInputStream(entry),-1);
            if((index.compressed==1)!=ext.equals(".ncz") || index.updateOnly!=ext.equals(".tik"))
                throw new AssertionError("misclassified package");
            try {
                new HorizonPackage.Pfs(new ByteArrayInputStream(entry),entry.length);
                throw new AssertionError("truncated file accepted");
            } catch(IOException truncated) { }
        }
        verify(new byte[]{'P','K',3,4},"firmware.zip","ZIP",-1);
        verify(new byte[]{1,2},"prod.keys","KEYS",-1);
        for(String name:new String[]{"bad.xci","bad.nsp","bad.ns0","bad.nsz","bad.xci.00","bad.bin"}) {
            try {
                verify(name.endsWith("00")?xci:new byte[32],name,"XCI",17536620544L);
                throw new AssertionError("invalid file accepted");
            } catch(IOException expected) { }
        }
        System.out.println("PASS short reads, name variants, replay, unsupported and truncated input");
        for(String path:args) {
            Path file=Path.of(path);
            try(FileInputStream stream=new FileInputStream(file.toFile());
                PushbackInputStream source=new PushbackInputStream(stream,HorizonPackage.PREFIX)) {
                String type=HorizonPackage.identify(source,"opaque.bin");
                long size=Files.size(file);
                if(!path.toLowerCase(Locale.ROOT).endsWith("."+type.toLowerCase(Locale.ROOT))) throw new AssertionError(type);
                InputStream replay=source;
                if(type.equals("NSP")) {
                    HorizonPackage.Pfs index=new HorizonPackage.Pfs(source,size);
                    System.out.println("PASS archive directory NCAs="+index.archives+" NCZs="+index.compressed+" updateOnly="+index.updateOnly);
                    if(index.updateOnly) continue;
                    replay=index.replay(source);
                }
                try {
                    HorizonPackage.document(replay,size,type.equals("XCI"));
                    throw new AssertionError("full game in small image loader");
                } catch(HorizonPackage.FullPackage expected) {
                    if(stream.getChannel().position()>1200000) throw new AssertionError("buffered too much");
                    System.out.println("PASS "+type+" "+size+" bytes -> full game");
                }
            }
        }
    }
}
