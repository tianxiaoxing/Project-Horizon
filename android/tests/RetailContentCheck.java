// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;

// Desktop test of the Android staging loop, compiled against android.jar.
// argv[0] is the original non-commercial hbmenu.nsp. No guest is executed.
public final class RetailContentCheck {
    static void check(boolean ok) {
        if(!ok) throw new AssertionError();
    }

    public static void main(String[] argv) throws Exception {
        byte[] data=Files.readAllBytes(new File(argv[0]).toPath());
        File temp=Files.createTempDirectory("hnr-stream").toFile();
        File part=new File(temp,"import.part");
        try {
            // Declared range excludes the trailing bytes of a provider asset.
            ByteArrayInputStream input=new ByteArrayInputStream(Arrays.copyOf(data,data.length+31));
            RetailContent.stage(input,part,data.length,".nsp",null,n->{});
            check(input.available()==31 && Arrays.equals(data,Files.readAllBytes(part.toPath())));
            System.out.println("PASS exact document range and original NSP bytes");

            int[] updates={0};
            InputStream pipe=new ByteArrayInputStream(data) {
                @Override public synchronized int read(byte[] b,int off,int len) {
                    return super.read(b,off,Math.min(len,1531));
                }
            };
            RetailContent.stage(pipe,part,-1,".nsp",temp.listFiles(),percent->updates[0]++);
            check(updates[0]>100 && Arrays.equals(data,Files.readAllBytes(part.toPath())));
            System.out.println("PASS non-seekable length and short reads");

            try {
                RetailContent.stage(new ByteArrayInputStream(new byte[65536]),part,65536,".nsp",
                                    temp.listFiles(),n->{});
                throw new AssertionError("bad prefix accepted");
            } catch(IOException invalid) {
                check(Arrays.equals(data,Files.readAllBytes(part.toPath())));
            }
            try {
                RetailContent.stage(new ByteArrayInputStream(data),part,8L<<30,".nsp",temp.listFiles(),n->{
                    throw new InterruptedIOException("cancelled before eviction");
                });
                throw new AssertionError("cancel ignored");
            } catch(InterruptedIOException cancelled) {
                check(Arrays.equals(data,Files.readAllBytes(part.toPath())));
            }
            try {
                RetailContent.stage(new ByteArrayInputStream(data),part,data.length+1,".nsp",temp.listFiles(),n->{});
                throw new AssertionError("truncated input accepted");
            } catch(IOException truncated) {
                check(truncated.getMessage().contains("截断"));
            }
            System.out.println("PASS invalid prefix, early cancellation and short document");

            byte[] xciPrefix=new byte[260];
            System.arraycopy(new byte[]{'H','E','A','D'},0,xciPrefix,256,4);
            try {
                HorizonPackage.document(new ByteArrayInputStream(xciPrefix),-1,true);
                throw new AssertionError("unknown-size XCI went to legacy NSO path");
            } catch(HorizonPackage.FullPackage full) {
                System.out.println("PASS unknown-size XCI dispatch consumes only 260 bytes");
            }
        } finally {
            Files.deleteIfExists(part.toPath());
            Files.deleteIfExists(temp.toPath());
        }
    }
}
