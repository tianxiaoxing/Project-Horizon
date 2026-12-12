// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

// Only deliberately artificial data is used. No encrypted game is opened.
public final class RetailKeysCheck {
    private static final String HALF="ab".repeat(16);
    private static final String OTHER="cd".repeat(16);
    private static final String VALID="header_key = "+HALF+OTHER+"\n";
    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static void install(File root,String name,String value) throws IOException {
        RetailKeys.install(root,name,new ByteArrayInputStream(bytes(value)));
    }
    private static void check(boolean ok) {
        if(!ok) throw new AssertionError();
    }
    private interface Task { void run() throws Exception; }
    private static void invalid(Task task) throws Exception {
        try { task.run(); throw new AssertionError("invalid input accepted"); }
        catch(RetailKeys.Invalid expected) {
            check(!expected.getMessage().contains(HALF));
        }
    }

    public static void main(String[] args) throws Exception {
        File root=Files.createTempDirectory("hnr-config").toFile();
        File dir=new File(root,"suyu/keys");
        File prod=new File(dir,RetailKeys.PROD),title=new File(dir,RetailKeys.TITLE);
        try {
            invalid(()->RetailKeys.prepare(root));
            install(root,RetailKeys.TITLE,HALF+" = "+OTHER);
            invalid(()->RetailKeys.prepare(root));
            invalid(()->install(root,RetailKeys.TITLE,VALID));
            String win="\ufeffHEADER_KEY\t= "+HALF.toUpperCase()+"\t"+OTHER+" # fixture\r\n";
            install(root,RetailKeys.PROD,win);
            check(Arrays.equals(Files.readAllBytes(prod.toPath()),bytes(VALID)));
            RetailKeys.prepare(root);
            for(String bad:new String[]{"# "+VALID, "unrelated = "+HALF, "header_key = "+HALF,
                    "header_key = "+HALF+HALF, "header_key = "+"0".repeat(64), VALID+"bad = zz\n",
                    VALID+"header_key = "+OTHER+HALF, VALID+"\0", VALID+"#".repeat(4*1024*1024)}) {
                invalid(()->install(root,RetailKeys.PROD,bad));
                check(Arrays.equals(Files.readAllBytes(prod.toPath()),bytes(VALID)));
            }
            Files.write(prod.toPath(),bytes(win));
            RetailKeys.prepare(root);
            check(Arrays.equals(Files.readAllBytes(prod.toPath()),bytes(VALID)));
            Files.write(prod.toPath(),bytes("# "+VALID));
            invalid(()->RetailKeys.prepare(root));
            check(Arrays.equals(Files.readAllBytes(prod.toPath()),bytes("# "+VALID)));
            System.out.println("PASS retail configuration path, migration, malformed data and atomic replacement");
        } finally {
            for(File file:new File[]{prod,title,dir,dir.getParentFile(),root})
                Files.deleteIfExists(file.toPath());
        }
    }
}
