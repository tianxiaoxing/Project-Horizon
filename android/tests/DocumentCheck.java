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
        for(String name:new String[]{"","file.bin","123","copy.xci (1)","test.nsp","test.xci"}) {
            verify(xci,name,"XCI",17536620544L);
            verify(nsp,name,"NSP",332779456L);
            verify(nro,name,"NRO",-1);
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
                try {
                    HorizonPackage.document(source,size,type.equals("XCI"));
                    throw new AssertionError("full game in small image loader");
                } catch(HorizonPackage.FullPackage expected) {
                    if(stream.getChannel().position()!=260) throw new AssertionError("buffered too much");
                    System.out.println("PASS "+type+" "+size+" bytes -> full game");
                }
            }
        }
    }
}
