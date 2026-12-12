// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONException;

/** One pending local file, committed offsets only. Never persist a download URL or login data. */
final class DriveJob {
    static final long CHECKPOINT=32L<<20;
    final NetDrive drive;
    final NetDrive.Item file;
    final DriveDestination target;
    private final SharedPreferences record;
    private Uri part;
    private String partName="",tag="",verifiedHash="";
    private long committed;
    volatile long position;
    volatile boolean pause;
    volatile String status="正在准备下载";
    volatile boolean done;
    volatile long rate;

    DriveJob(Context c,NetDrive drive,NetDrive.Item file,DriveDestination target) {
        this.drive=drive;
        this.file=file;
        this.target=target;
        record=c.getSharedPreferences("drive-download",0);
    }
    static DriveJob restore(Context c) {
        SharedPreferences p=c.getSharedPreferences("drive-download",0);
        if(!p.contains("drive")) return null;
        NetDrive drive=NetDrive.valueOf(p.getString("drive",""));
        NetDrive.Item file=new NetDrive.Item(p.getString("id",""),p.getString("name",""),false,p.getLong("size",0));
        file.hash=p.getString("hash","");
        String tree=p.getString("tree",null),uri=p.getString("part",null);
        DriveJob job=new DriveJob(c,drive,file,new DriveDestination(tree==null?null:Uri.parse(tree),p.getString("path","")));
        job.part=uri==null?null:Uri.parse(uri);
        job.partName=p.getString("partName","");
        job.tag=p.getString("tag","");
        job.verifiedHash=p.getString("verifiedHash","");
        job.committed=job.position=p.getLong("committed",0);
        job.status="上次下载中断，可继续下载";
        return job;
    }
    void remember() throws IOException {
        if(!record.edit().putString("drive",drive.name()).putString("id",file.id)
                .putString("name",file.name).putLong("size",file.size).putString("hash",file.hash)
                .putString("tree",target.tree==null?null:target.tree.toString()).putString("path",target.path)
                .putString("part",part==null?null:part.toString()).putString("partName",partName)
                .putString("tag",tag).putString("verifiedHash",verifiedHash)
                .putLong("committed",committed).commit()) throw new CloudLibrary.Problem("无法保存断点，检查手机空间");
    }
    private boolean pending(Context c) throws IOException {
        String[] fields=target.tree==null?new String[]{"_display_name","is_pending"}:new String[]{"_display_name"};
        try(Cursor row=c.getContentResolver().query(part,fields,null,null,null)) {
            if(row==null) throw new IOException("Cannot check temporary file");
            if(!row.moveToFirst()) return false;
            if(!partName.equals(row.getString(0)) || (target.tree==null && row.getInt(1)!=1))
                throw new CloudLibrary.Problem("临时文件已变化，已停止写入");
            return true;
        }
    }
    void discard(Context c) throws IOException {
        if(part!=null && pending(c)) {
            ContentResolver r=c.getContentResolver();
            boolean removed=target.tree==null?r.delete(part,null,null)>0:DocumentsContract.deleteDocument(r,part);
            if(!removed) throw new CloudLibrary.Problem("未能删除临时文件，请检查目录权限");
        }
        if(!record.edit().clear().commit()) throw new IOException("Could not clear job");
    }
    private void prepare(Context c) throws IOException {
        if(file.size<=0) throw new CloudLibrary.Problem("网盘未报告有效文件大小，请刷新目录");
        if(part!=null) {
            if(!pending(c)) throw new CloudLibrary.Problem("找不到上次的临时文件，请移除任务后重新下载");
            return;
        }
        CloudLibrary.validateTarget(c,target.tree,file.name);
        partName=target.tree==null?file.name:"HNR-"+UUID.randomUUID()+".part";
        part=target.tree==null?DriveDestination.pending(c,target.path,file.name):
                DocumentsContract.createDocument(c.getContentResolver(),CloudLibrary.folder(target.tree),
                        "application/octet-stream",partName);
        if(part==null) throw new CloudLibrary.Problem("无法在所选游戏目录创建文件");
        remember();
    }
    static void checkSpace(long free,long remaining) throws IOException {
        if(remaining<0 || free-(64L<<20)<remaining)
            throw new CloudLibrary.Problem("空间不足，还要下载 "+CloudLibrary.size(remaining)+"，可用 "+CloudLibrary.size(free)+"，请另留 64 MiB");
    }
    private void space(FileDescriptor fd) throws IOException {
        try {
            StructStatVfs stats=Os.fstatvfs(fd);
            if(stats.f_blocks>0 && stats.f_frsize>0) checkSpace(stats.f_bavail*stats.f_frsize,file.size-committed);
        } catch(ErrnoException unavailable) {
            throw new CloudLibrary.Problem("目录无法检查剩余空间，请使用手机 Download 下的游戏目录");
        }
    }
    private static String strong(String tag) {
        return tag!=null && tag.matches("\"[!#-~]{1,256}\"")?tag:"";
    }
    static void validateResponse(int code,long start,long total,long length,String range) throws IOException {
        if(start<0 || total<=start) throw new CloudLibrary.Problem("本机断点无效");
        if(code==206) {
            String expected="bytes "+start+"-"+(total-1)+"/"+total;
            if(!expected.equalsIgnoreCase(range)) throw new CloudLibrary.Problem("网盘返回的续传位置不匹配，未追加数据");
        } else if(code!=200 || start!=0 || range!=null) {
            throw new CloudLibrary.Problem("网盘未按断点返回文件，已保留原进度");
        }
        if(length>=0 && length!=total-start)
            throw new CloudLibrary.Problem("下载长度与网盘文件不符，请检查授权和文件大小");
    }
    private void checkpoint(FileChannel channel) throws IOException {
        channel.force(true);
        committed=position;
        remember();
    }
    private void receive(FileOutputStream out,String direct,CloudLibrary.Progress progress) throws IOException,JSONException {
        FileChannel channel=out.getChannel();
        status=committed==0?"正在获取下载地址":"正在重新获取地址并校验断点";
        HttpsURLConnection conn=drive.open(file,direct,committed,tag);
        try {
            validateResponse(conn.getResponseCode(),committed,file.size,conn.getContentLengthLong(),conn.getHeaderField("Content-Range"));
            String current=strong(conn.getHeaderField("ETag"));
            String identity=direct==null?file.hash:"";
            if(committed>0) {
                boolean sameHash=!verifiedHash.isEmpty() && verifiedHash.equals(identity);
                if(!tag.isEmpty()?!tag.equals(current):!sameHash)
                    throw new CloudLibrary.Problem("无法确认续传文件与上次相同，已保留进度。可移除任务后重新下载");
            }
            if(pause) return;
            try(InputStream raw=conn.getInputStream()) {
                InputStream stream=raw;
                if(committed==0) {
                    stream=new CloudLibrary.Header(raw,file.name,file.size).stream;
                    tag=current;
                    verifiedHash=identity;
                    remember();
                }
                channel.position(committed);
                position=committed;
                status="正在下载";
                long previous=android.os.SystemClock.elapsedRealtime(),at=committed;
                byte[] buffer=new byte[512*1024];
                while(position<file.size && !pause) {
                    int n=stream.read(buffer,0,(int)Math.min(file.size-position,buffer.length));
                    if(n<=0) throw new EOFException("Short response");
                    out.write(buffer,0,n);
                    position+=n;
                    if(position<file.size && position-committed>=CHECKPOINT) checkpoint(channel);
                    long now=android.os.SystemClock.elapsedRealtime();
                    if(now-previous>=800) {
                        rate=(position-at)*1000/(now-previous);
                        previous=now;at=position;
                        progress.show(position,file.size);
                    }
                }
                if(position==file.size && conn.getContentLengthLong()<0 && stream.read()!=-1)
                    throw new CloudLibrary.Problem("文件超出预期长度，未加入游戏库");
            }
        } finally {conn.disconnect();}
    }
    void transfer(Context c,String direct,CloudLibrary.Progress progress) throws IOException,JSONException {
        prepare(c);
        ContentResolver r=c.getContentResolver();
        ParcelFileDescriptor parcel=r.openFileDescriptor(part,"rw");
        if(parcel==null) throw new CloudLibrary.Problem("无法打开目标目录中的临时文件");
        try(FileOutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(parcel)) {
            FileChannel channel=out.getChannel();
            if(committed<0 || committed>file.size || channel.size()<committed)
                throw new CloudLibrary.Problem("本机文件与断点不一致，请移除任务后重新下载");
            if(channel.size()!=committed) channel.truncate(committed);
            position=committed;
            if(committed<file.size) {
                space(out.getFD());
                if(pause) return;
                try {
                    receive(out,direct,progress);
                } finally {
                    if(position>committed && position<file.size) checkpoint(channel);
                }
                if(pause && position<file.size) return;
                if(position!=file.size || channel.size()!=file.size)
                    throw new CloudLibrary.Problem("实际文件长度不符，已保留进度");
                checkpoint(channel);
            }
        }
        if(pause) return;
        status="正在核对本机文件";
        CloudLibrary.Header header;
        try(android.content.res.AssetFileDescriptor check=r.openAssetFileDescriptor(part,"r")) {
            if(check==null || check.getLength()!=file.size) throw new CloudLibrary.Problem("落盘长度不符，未加入桌面");
            try(InputStream in=check.createInputStream()) {header=new CloudLibrary.Header(in,file.name,file.size);}
        }
        if(pause) return;
        if(target.tree==null) {
            DriveDestination.publish(c,part,file.name);
        } else {
            CloudLibrary.validateTarget(c,target.tree,file.name);
            if(DocumentsContract.renameDocument(r,part,file.name)==null) throw new CloudLibrary.Problem("目录不支持完成改名");
        }
        Uri saved=part;
        part=null;
        if(!record.edit().clear().commit()) RunReport.event(c,"下载完成，断点记录清理失败");
        if(target.tree==null && !header.update)
            RetailLibrary.downloaded(c,saved,HorizonPackage.gameName(file.name,header.format));
        status="下载完成";
        done=true;
    }
}
