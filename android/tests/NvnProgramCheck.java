// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.security.MessageDigest;

/** Host regression for the two locally supplied, read-only program revisions.
 * The game, local configuration and decoded code never go in the test APK. */
public final class NvnProgramCheck {
    private static void check(File source, File config, boolean card, String digest) throws Exception {
        try(FileInputStream in=new FileInputStream(source)) {
            NvnProgram program=NvnProgram.open(in,config,card);
            if(program==null) throw new AssertionError("Program not found");
            ByteBuffer image=ByteBuffer.allocateDirect(program.imageSize);
            program.decodeInto(image);
            MessageDigest sha=MessageDigest.getInstance("SHA-256");
            sha.update(image);
            StringBuilder hex=new StringBuilder();
            for(byte b:sha.digest()) hex.append(String.format("%02x",b&255));
            if(!digest.contentEquals(hex)) throw new AssertionError("Decoded title image mismatch");
            System.out.println("PASS "+(card?"v0":"1.1.0")+" ExeFS and decoded main ("+program.imageSize+" bytes)");
        }
    }

    public static void main(String[] args) throws Exception {
        if(args.length!=3) throw new IllegalArgumentException("Expected a local configuration, base XCI and update NSP");
        File config=new File(args[0]);
        check(new File(args[1]),config,true,"a095f9114edad2f9e77a6a217143eaccf7a4b25ab8273792d327774b4652d230");
        check(new File(args[2]),config,false,"36bce441e00c716444f80a11a9176fe343888bf09500e402f27b164867be483a");
    }
}
