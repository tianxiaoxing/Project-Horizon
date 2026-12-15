// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.view.Surface;
import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

/** One title per private :retail process. All code comes from the signed APK. */
final class PhoneRuntime {
    static final int MODE=3;
    static volatile boolean defaultSmooth;

    static int mode(Context context) {
        int value=context.getSharedPreferences("desktop",0).getInt("graphics",MODE);
        return value>=0 && value<MODE ? value : MODE;
    }

    static boolean smooth(Context context) {
        return mode(context)==MODE &&
                context.getSharedPreferences("desktop",0).getBoolean("smoothFrames",defaultSmooth);
    }
    private static native int run(Surface view,String root,String game,String shared,
                                  String modules,String libraries,String timeZone);

    // Keep the contents out of logcat, diagnostics and crash reports.
    private static String prompt(String request) {
        return RetailActivity.prompt(request);
    }

    private static void event(int type,long value,String text) {
        if(type==8) { RetailActivity.gameMotor((int)value);return; }
        if(type==7) { RetailActivity.nextProgram(text);return; }
        if(type==6) { RetailActivity.cancelKeyboard((int)value);return; }
        if(type==5) { RetailActivity.shaderProgress(text,(int)value);return; }
        if(type==4) { RetailActivity.sampleFrame(false);return; }
        if(type==3) { RetailActivity.framePulse(value,0,0,0); return; }
        android.util.Log.i("HNR.Phone",text);
        RetailActivity.coreStep(text);
        if(type==1) RetailActivity.gameLoaded(0);
        if(type==2) RetailActivity.firstFrame();
    }

    private static File modules(Context context) throws IOException {
        String arch=System.getProperty("os.arch","");
        String abi=arch.equals("aarch64")?"arm64-v8a":arch.equals("x86_64")?"x86_64":null;
        if(abi==null) throw new IOException("本机运行需要 ARM64 或 x86_64");
        File dir=new File(context.getCodeCacheDir(),"hnr-"+abi);
        File ready=new File(dir,"installed-"+new File(context.getApplicationInfo().sourceDir).lastModified());
        if(ready.isFile() && new File(dir,"Phone.dll").isFile()) return dir;
        Files.createDirectories(dir.toPath());
        File[] previous=dir.listFiles();
        if(previous==null) throw new IOException("无法访问本地运行库目录");
        for(File f:previous) Files.delete(f.toPath());
        byte[] buffer=new byte[65536];
        try(ZipInputStream stream=new ZipInputStream(new BufferedInputStream(
                context.getAssets().open("phone-"+abi+".zip")))) {
            ZipEntry item;
            while((item=stream.getNextEntry())!=null) {
                String name=item.getName();
                if(!name.matches("[a-zA-Z0-9._-]+\\.dll")) throw new IOException("本地组件名称不正确");
                File module=new File(dir,name);
                if(!module.createNewFile()) throw new IOException("本地组件重名");
                try(OutputStream out=new BufferedOutputStream(new FileOutputStream(module))) {
                    if(!module.setReadOnly()) throw new IOException("无法设为只读");
                    int n;
                    while((n=stream.read(buffer))!=-1) out.write(buffer,0,n);
                }
                stream.closeEntry();
            }
        }
        Files.createFile(ready.toPath());
        return dir;
    }

    // The existing installation stores flat NCA files. Provide the directory
    // layout expected by the guest without duplicating the firmware or saves.
    private static void firmware(File root,File shared) throws IOException {
        File[] files=new File(shared,"nand/system/Contents/registered").listFiles();
        if(files==null || files.length==0) throw new IOException("请先在系统设置中安装固件");
        Path view=root.toPath().resolve("bis/system/Contents/registered");
        Files.createDirectories(view);
        java.util.Set<String> names=new java.util.HashSet<>();
        for(File f:files) {
            String name=f.getName();
            if(!name.matches("[0-9a-f]{32}(\\.cnmt)?\\.nca") || !f.isFile()) continue;
            name=name.substring(0,32)+".nca";
            names.add(name);
            Path dir=view.resolve(name), part=dir.resolve("00");
            Files.createDirectories(dir);
            if(!Files.isSymbolicLink(part)) Files.createSymbolicLink(part,f.toPath());
            if(!Files.isSameFile(part,f.toPath())) throw new IOException("本地固件关联异常");
        }
        if(names.isEmpty()) throw new IOException("没有可读取的系统固件");
        try(DirectoryStream<Path> list=Files.newDirectoryStream(view)) {
            for(Path path:list) {
                String name=path.getFileName().toString();
                if(name.matches("[0-9a-f]{32}\\.nca") && !names.contains(name) &&
                   !Files.isSymbolicLink(path) && Files.isSymbolicLink(path.resolve("00"))) {
                    Files.delete(path.resolve("00"));
                    Files.delete(path);
                }
            }
        }
    }

    static String play(Context context,Surface view,int player,String path) throws IOException {
        File shared=new File(RetailContent.system(context),"suyu");
        File root=new File(Players.home(context,player),"switch/hnr");
        firmware(root,shared);
        File code=modules(context);
        System.loadLibrary("System.Security.Cryptography.Native.Android");
        if(!view.isValid()) return "启动时游戏窗口已关闭";
        int rc=run(view,root.getAbsolutePath(),path,shared.getAbsolutePath(),
                   code.getAbsolutePath(),context.getApplicationInfo().nativeLibraryDir,
                   java.util.TimeZone.getDefault().getID());
        if (rc==6) return "更新包无法读取或不匹配，请长按游戏封面更换或取消关联";
        if (rc==7) return "游戏资源完整性校验失败（0x0023F802）。请核对游戏本体和已关联的更新包，或改用另一份已验证的副本。";
        return rc==0?null:"HNR 本机 Vulkan 启动或运行中断 · "+rc+" · 请复制本次报告";
    }
}
