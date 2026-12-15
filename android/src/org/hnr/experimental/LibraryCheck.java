// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.*;
import java.io.*;
import java.util.*;

final class LibraryCheck {
    static boolean supports(GameTitle g) {
        return g.source!=null && ("XCI".equals(g.format) || "NSP".equals(g.format));
    }
    static String file(GameTitle g) { return g.title+"."+g.format.toLowerCase(Locale.ROOT); }
    static List<GameTitle> matches(Context c,GameTitle game,List<GameTitle> library) throws IOException {
        List<GameTitle> found=new ArrayList<>();
        boolean card="XCI".equals(game.format);
        try(FileInputStream f=open(c,game.source)) {
            PackageCheck target=new PackageCheck(f,card);
            String item=stamp(f);
            int unreadable=0;
            for(GameTitle g:library) {
                if(g.source==null || !g.format.equals(game.format) || g.id.equals(game.id)) continue;
                try(FileInputStream candidate=open(c,g.source)) {
                    if(candidate.getChannel().size()!=target.length || item.equals(stamp(candidate))) continue;
                    target.compatible(new PackageCheck(candidate,card));
                    found.add(g);
                } catch(IOException | SecurityException e) { unreadable++; }
            }
            if(unreadable>0) RunReport.event(c,"副本筛选 · 无法读取或布局不同 "+unreadable);
        }
        return found;
    }
    private static FileInputStream open(Context c,Uri uri) throws IOException {
        ParcelFileDescriptor fd=c.getContentResolver().openFileDescriptor(uri,"r");
        if(fd==null) throw new IOException("No descriptor");
        return new ParcelFileDescriptor.AutoCloseInputStream(fd);
    }
    private static String stamp(FileInputStream f) throws IOException {
        try {
            StructStat st=Os.fstat(f.getFD());
            if(!OsConstants.S_ISREG(st.st_mode) || st.st_size<=0 || st.st_mtime<=0)
                throw new PackageCheck.Problem("校验需要本机完整文件");
            return st.st_ino+"/"+st.st_size+"/"+st.st_mtime;
        } catch(ErrnoException e) { throw new IOException(e); }
    }
    private static SharedPreferences history(Context c) {
        return c.getSharedPreferences("package-checks",0);
    }
    static boolean failed(Context c,GameTitle game) {
        return history(c).getString(game.id,"").startsWith("-");
    }
    static String status(Context c,GameTitle game) {
        String value=history(c).getString(game.id,"");
        if(value.isEmpty()) return "";
        try(FileInputStream f=open(c,game.source)) {
            String end="/"+stamp(f);
            if(value.endsWith(end)) return value.substring(0,value.length()-end.length());
            history(c).edit().remove(game.id).apply();
        } catch(IOException | SecurityException e) {
            RunReport.event(c,"校验记录暂不可用 · "+e.getClass().getSimpleName());
        }
        return "";
    }
    private static void record(Context c,GameTitle game,PackageCheck pkg,String stamp) {
        history(c).edit().putString(game.id,(pkg.bad.isEmpty()?"+":"-")+pkg.identity+"/"+stamp).apply();
    }
    final PackageCheck pkg;
    final String summary;
    GameTitle saved;
    LibraryCheck(Context c,GameTitle game,GameTitle donor,PackageCheck.Progress progress) throws IOException {
        boolean card="XCI".equals(game.format);
        try(FileInputStream f=open(c,game.source)) {
            String start=stamp(f);
            pkg=new PackageCheck(f,card);
            pkg.check(progress,"校验游戏内容");
            if(!stamp(f).equals(start)) throw new PackageCheck.Problem("文件已变化，请重新校验");
            record(c,game,pkg,start);
            int count=pkg.parts.size();
            summary=pkg.bad.isEmpty()?"全部 "+count+" 个 NCA 内容校验通过":
                count+" 个 NCA 中有 "+pkg.bad.size()+" 个校验失败";
            RunReport.event(c,"游戏校验 · "+game.format+" · "+summary);
            if(donor==null || pkg.bad.isEmpty()) return;
            try(FileInputStream second=open(c,donor.source)) {
                String secondStart=stamp(second);
                if(start.equals(secondStart)) throw new PackageCheck.Problem("两项指向同一文件，请换一个副本");
                PackageCheck other=new PackageCheck(second,card);
                pkg.plan(other,progress);
                if(!start.equals(stamp(f)) || !secondStart.equals(stamp(second)))
                    throw new PackageCheck.Problem("比对过程中文件已变化，请重试");
                // A hybrid result means the donor also failed at least one content ID.
                if(pkg.bad.stream().anyMatch(p->p.choice!=1))
                    history(c).edit().putString(donor.id,"-"+pkg.identity+"/"+secondStart).apply();
                saved=save(c,game,other,progress);
            }
        }
    }
    private GameTitle save(Context c,GameTitle game,PackageCheck other,PackageCheck.Progress progress) throws IOException {
        ContentResolver resolver=c.getContentResolver();
        Uri tree=GameFolder.current(c);
        if(tree!=null && !GameFolder.writable(c,tree)) tree=null;
        if(tree==null && android.os.Build.VERSION.SDK_INT<29)
            throw new PackageCheck.Problem("请先授权可写的本机游戏目录");
        if((tree==null || DocumentsContract.getTreeDocumentId(tree).startsWith("primary:")) &&
                android.os.Environment.getExternalStorageDirectory().getUsableSpace()<pkg.length+128L*1024*1024)
            throw new PackageCheck.Problem("可用空间不足，修复需要额外保留一份完整游戏");
        String name="HNR-修复-"+System.currentTimeMillis()+"."+game.format.toLowerCase(Locale.ROOT);
        Uri temp=tree==null?DriveDestination.pending(c,"Download/HNR/Games/",name):
                DocumentsContract.createDocument(resolver,DocumentsContract.buildDocumentUriUsingTree(tree,
                        DocumentsContract.getTreeDocumentId(tree)),"application/octet-stream",name+".part");
        if(temp==null) throw new PackageCheck.Problem("无法在游戏目录新建文件");
        try {
            String hash;
            try(OutputStream out=resolver.openOutputStream(temp,"w")) {
                if(out==null) throw new IOException("No output");
                hash=pkg.write(other,out,progress);
            }
            try(FileInputStream check=open(c,temp)) {
                PackageCheck output=new PackageCheck(check,"XCI".equals(game.format));
                pkg.compatible(output);
                output.check(progress,"复核新文件");
                if(!output.bad.isEmpty()) throw new PackageCheck.Problem("写入后复核未通过，已保留原件");
            }
            Uri result=temp;
            if(tree==null) DriveDestination.publish(c,temp,name);
            else {
                result=DocumentsContract.renameDocument(resolver,temp,name);
                if(result==null) throw new PackageCheck.Problem("游戏目录无法完成文件改名");
            }
            temp=null;
            RunReport.event(c,"修复副本已复核 · "+pkg.parts.size()+" 个 NCA · 写入 SHA-256 "+hash);
            if(tree==null) RetailLibrary.downloaded(c,result,name);
            GameTitle g=RetailLibrary.document(result,name);
            try(FileInputStream check=open(c,result)) {
                history(c).edit().putString(g.id,"+"+pkg.identity+"/"+stamp(check)).apply();
            }
            return g;
        } finally {
            if(temp!=null) {
                try {
                    boolean ok=tree==null?resolver.delete(temp,null,null)>0:DocumentsContract.deleteDocument(resolver,temp);
                    if(!ok) RunReport.event(c,"未能清理修复临时文件");
                } catch(IOException | RuntimeException e) {
                    RunReport.event(c,"清理修复临时文件失败 · "+e.getClass().getSimpleName());
                }
            }
        }
    }
}
