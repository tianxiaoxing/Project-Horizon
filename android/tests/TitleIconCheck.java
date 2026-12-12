// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

public final class TitleIconCheck {
    public static void main(String[] args) throws Exception {
        TitleIcon icons=new TitleIcon(new File(args[0]));
        for(int i=1;i<args.length;i++) try(FileInputStream stream=new FileInputStream(args[i])) {
            boolean card=args[i].endsWith(".xci");
            byte[] raw=icons.read(stream.getChannel(),0,stream.getChannel().size(),card);
            if(raw==null) throw new AssertionError("No icon");
            int[] counts={0,0};
            long length=stream.getChannel().size();
            TitleIcon.Source source=TitleIcon.segmented(length,(pos,size)->{
                counts[0]++;counts[1]+=size;
                stream.getChannel().position(pos);
                return stream.readNBytes(size);
            });
            if(!java.util.Arrays.equals(raw,icons.read(source,length,card))) throw new AssertionError("Range mismatch");
            System.out.println("PASS segmented reads "+counts[0]+" / "+counts[1]+" bytes");
            BufferedImage image=ImageIO.read(new ByteArrayInputStream(raw));
            if(image==null || image.getWidth()!=256 || image.getHeight()!=256) throw new AssertionError("Unexpected JPEG");
            System.out.println("PASS "+(card?"XCI":"NSP")+" Control icon 256x256 "+raw.length+" bytes");
        }
    }
}
