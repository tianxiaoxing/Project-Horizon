// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;

/** One stored NRO, with its backend fixed when its bytes are validated. */
final class CatalogProgram {
    final String id;
    private final RuntimeCore.Program fixture;
    private final byte[] nroImage;

    private CatalogProgram(String id, RuntimeCore.Program fixture, byte[] nroImage) {
        this.id = id;
        this.fixture = fixture;
        this.nroImage = nroImage;
    }

    static CatalogProgram load(InputStream source) throws IOException {
        byte[] bytes = RuntimeCore.readImage(source);
        if (bytes.length >= 0x80) {
            ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            if (header.getInt(0x10) == 0x304f524e && header.getInt(4) != 0) {
                NativeRuntime.validateImported(bytes);
                return new CatalogProgram(RuntimeCore.imageId(bytes), null, bytes);
            }
        }
        RuntimeCore.Program legacy = RuntimeCore.loadFixture(bytes);
        return new CatalogProgram(legacy.id, legacy, null);
    }

    android.graphics.Bitmap icon() {
        if (nroImage==null) return null;
        ByteBuffer b=ByteBuffer.wrap(nroImage).order(ByteOrder.LITTLE_ENDIAN);
        int base=b.getInt(0x18);
        if (base<0x80 || base>nroImage.length-56 || b.getInt(base)!=0x54455341) return null;
        long offset=b.getLong(base+8), size=b.getLong(base+16);
        if (size<=0 || size>1024*1024 || offset<56 || offset>nroImage.length-base-size) return null;
        android.graphics.BitmapFactory.Options options=new android.graphics.BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        int start=base+(int)offset;
        android.graphics.BitmapFactory.decodeByteArray(nroImage,start,(int)size,options);
        if (options.outWidth<=0 || options.outHeight<=0 || options.outWidth>8192 || options.outHeight>8192) return null;
        options.inJustDecodeBounds=false;
        options.inSampleSize=1;
        while (Math.max(options.outWidth,options.outHeight)/options.inSampleSize>512) options.inSampleSize*=2;
        return android.graphics.BitmapFactory.decodeByteArray(nroImage,start,(int)size,options);
    }

    int imageSize() { return nroImage == null ? fixture.imageSize() : nroImage.length; }
    boolean usesNroBackend() { return nroImage != null; }

    void writeImage(OutputStream output) throws IOException {
        if (nroImage == null) fixture.writeImage(output);
        else output.write(nroImage);
    }

    int runFixture(AtomicBoolean cancellation, RuntimeCore.SavePort saves, RuntimeCore.VideoPort video)
            throws RuntimeCore.Fault {
        return fixture.run(cancellation, 100000, saves, video);
    }

    NativeRuntime.Result runImported(AtomicBoolean cancellation) throws RuntimeCore.Fault {
        return runImported(cancellation, null);
    }

    NativeRuntime.Result runImported(AtomicBoolean cancellation, NativeRuntime.MediaSink media) throws RuntimeCore.Fault {
        return runImported(cancellation, media, null);
    }

    NativeRuntime.Result runImported(AtomicBoolean cancellation, NativeRuntime.MediaSink media, File volumes)
            throws RuntimeCore.Fault {
        return runImported(cancellation, media, volumes, false);
    }

    NativeRuntime.Result runImported(AtomicBoolean cancellation, NativeRuntime.MediaSink media, File volumes,
                                     boolean software) throws RuntimeCore.Fault {
        return NativeRuntime.runImported(nroImage, cancellation, media, volumes, software);
    }
}
