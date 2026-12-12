// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

/** Private, explicitly selected configuration for the Android libretro core. */
final class RetailKeys {
    static final String PROD="prod.keys", TITLE="title.keys";
    private static final Pattern HEX=Pattern.compile("[0-9a-f]+");
    private static final Pattern NAME=Pattern.compile("[a-z0-9_]+");
    static final class Invalid extends IOException {
        Invalid(String message) { super(message); }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        byte[] block=new byte[8192];
        for(int n;(n=in.read(block))!=-1;) {
            if(n==0) throw new IOException("读取运行资料无进展");
            if(bytes.size()+n>4*1024*1024) throw new Invalid("运行资料超过 4 MiB");
            for(int i=0;i<n;i++) if(block[i]==0) throw new Invalid("请选择 UTF-8 文本格式的运行资料");
            bytes.write(block,0,n);
        }
        return bytes.toByteArray();
    }

    // The core trims spaces, but a BOM, tabs and trailing CR can reach its
    // lookup and hex decoder. Normalize before opening any replacement file.
    private static byte[] normalize(byte[] raw, boolean titles) throws IOException {
        String text=new String(raw,StandardCharsets.UTF_8);
        if(text.startsWith("\ufeff")) text=text.substring(1);
        if(text.indexOf('\ufffd')>=0) throw new Invalid("运行资料编码错误，请使用 UTF-8");
        BufferedReader lines=new BufferedReader(new StringReader(text));
        StringBuilder output=new StringBuilder(text.length());
        String header=null;
        boolean entries=false;
        for(String line;(line=lines.readLine())!=null;) {
            String body=line.trim();
            if(body.isEmpty() || body.startsWith("#") || body.startsWith(";") || body.startsWith("//")) {
                output.append(line).append('\n');
                continue;
            }
            int comment=body.indexOf('#');
            if(comment>=0) body=body.substring(0,comment);
            int sep=body.indexOf('=');
            if(sep<=0) throw new Invalid("运行资料中有格式错误的条目");
            String name=body.substring(0,sep).trim().toLowerCase(Locale.ROOT);
            String value=body.substring(sep+1).replace(" ","").replace("\t","").toLowerCase(Locale.ROOT);
            if(titles) {
                if(name.length()!=32 || value.length()!=32 || !HEX.matcher(name).matches() || !HEX.matcher(value).matches())
                    throw new Invalid("title.keys 中的标题条目格式错误");
            } else {
                if(!NAME.matcher(name).matches() || (value.length()&1)!=0 || !HEX.matcher(value).matches())
                    throw new Invalid("prod.keys 中存在无效条目");
                if(name.equals("header_key")) {
                    if(value.length()!=64 || value.regionMatches(0,value,32,32))
                        throw new Invalid("NCA 头密钥长度错误或两半相同");
                    if(header!=null && !header.equals(value))
                        throw new Invalid("prod.keys 中存在冲突的 NCA 头密钥");
                    header=value;
                }
            }
            entries=true;
            output.append(name).append(" = ").append(value).append('\n');
        }
        if(!titles && header==null) throw new Invalid("prod.keys 缺少 NCA 头密钥");
        if(!entries) throw new Invalid("title.keys 没有标题条目");
        return output.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static File file(File system,String name) {
        if(!PROD.equals(name) && !TITLE.equals(name)) throw new IllegalArgumentException();
        return new File(new File(system,"suyu/keys"),name);
    }

    private static void replace(File dest,byte[] data) throws IOException {
        File dir=dest.getParentFile();
        if(!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建运行资料目录");
        File part=File.createTempFile("config-", ".tmp",dir);
        try {
            try(FileOutputStream out=new FileOutputStream(part)) {
                out.write(data);
                out.getFD().sync();
            }
            Files.move(part.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part.toPath());
        }
    }

    static void install(File system,String name,InputStream input) throws IOException {
        replace(file(system,name),normalize(read(input),TITLE.equals(name)));
    }

    // Upgrade private copies from 0.22 only after validation. Never write to
    // the selected document. The optional title file cannot replace prod.keys.
    static void prepare(File system) throws IOException {
        for(String name:new String[]{PROD,TITLE}) {
            File config=file(system,name);
            if(!config.isFile()) {
                if(name.equals(TITLE)) continue;
                throw new Invalid("请在桌面导入本机授权的 prod.keys");
            }
            byte[] old;
            try(InputStream in=new FileInputStream(config)) { old=read(in); }
            byte[] clean=normalize(old,name.equals(TITLE));
            if(!Arrays.equals(old,clean)) replace(config,clean);
        }
    }
}
