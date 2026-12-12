// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/** Uses only synthetic listings and the bundled NSP. Never signs into a provider. */
public final class NetDriveCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args);start(); }
    private static void require(boolean condition,String what) {
        if(!condition) throw new AssertionError(what);
    }
    private void lists() throws Exception {
        NetDrive b=NetDrive.BAIDU,q=NetDrive.QUARK;
        require(b.allows("https://passport.baidu.com/login",true) && q.allows(q.home,true),"login");
        require(b.allows("https://d.pcs.baidu.com/content",false) && q.allows("https://drive-pc.quark.cn/1",false),"files");
        for(String invalid:new String[]{"https://quark.cn.example.org", "https://pan.baidu.com@pan.quark.cn/",
                "http://pan.baidu.com/a","https://example.org/quark.cn/","file:///sdcard","https://pan.baidu.com:8080/"})
            require(!b.allows(invalid,true) && !q.allows(invalid,true),"unsafe URL");
        require(b.directAllowed("https://d.pcs.baidu.com/download") && q.directAllowed("https://dl-zb.pds.quark.cn/f")
                && !b.directAllowed(b.home) && !q.directAllowed(q.home) && !q.directAllowed("http://dl.pds.quark.cn/f")
                && !b.directAllowed("https://d.pcs.baidu.com.example.com/") && !q.directAllowed("https://dl.pds.quark.cn@host.tld"),
                "approved download addresses only");
        require(!q.allows(b.home,false) && !b.allows(q.home,false),"cross provider");
        NetDrive.Page bp=b.parseList(new JSONObject("{errno:0,list:["+
                "{server_filename:'游戏',isdir:1,path:'/游戏'},"+
                "{server_filename:'large.XCI',isdir:0,path:'/large.XCI',size:17800000000},"+
                "{server_filename:'LARGE.jpg',isdir:0,path:'/LARGE.jpg',size:152322},"+
                "{server_filename:'notes.txt',isdir:0,path:'/notes.txt'}]}"),1);
        require(bp.items.size()==2 && bp.items.get(0).folder && bp.items.get(1).size==17800000000L && !bp.more,"baidu");
        require(bp.items.get(1).picture.id.equals("/LARGE.jpg"),"paired artwork");
        require(b.parseLink(bp.items.get(1),new JSONObject("{errno:0,info:[{dlink:'https://d.pcs.baidu.com/file'}]}"))
                .equals("https://d.pcs.baidu.com/file"),"baidu link");
        NetDrive.Page qp=q.parseList(new JSONObject("{code:0,status:200,metadata:{_total:140},data:{list:["+
                "{file_name:'games',dir:true,fid:'xyz'},"+
                "{file_name:'one.nsz',dir:false,file_type:0,fid:'a',size:42},"+
                "{file_name:'two.nsp',file_type:1,fid:'b',size:17}]}}"),1);
        require(qp.more && qp.items.size()==3 && qp.items.get(0).folder && !qp.items.get(1).folder,"quark");
        require(q.parseLink(qp.items.get(1),new JSONObject("{code:0,data:[{fid:'a',download_url:'https://dl.pds.quark.cn/f'}]}"))
                .equals("https://dl.pds.quark.cn/f"),"quark link");
        for(String response:new String[]{"{code:0,data:[{fid:'b',download_url:'https://dl.pds.quark.cn/f'}]}",
                "{code:0,data:[{fid:'a',download_url:'https://example.org/f'}]}","{code:23018}"}) {
            try {q.parseLink(qp.items.get(1),new JSONObject(response));throw new AssertionError("bad transfer");}
            catch(NetDrive.Error denied) {require(!denied.login,"unexpected auth error");}
        }
        for(NetDrive d:NetDrive.values()) {
            try {
                d.parseList(new JSONObject("{errno:-6,status:401,code:401}"),1);
                throw new AssertionError("signed out");
            } catch(NetDrive.Error denied) {require(denied.login,"login state");}
        }
        require(DriveDestination.valid("HNR/游戏") && !DriveDestination.valid("../escape") &&
                !DriveDestination.valid("/outside") && !DriveDestination.valid("games//a"),"path");
    }
    private static byte[] read(InputStream stream) throws IOException {
        try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] b=new byte[32768];int n;
            while((n=in.read(b))!=-1) out.write(b,0,n);
            return out.toByteArray();
        }
    }
    private void transfer() throws Exception {
        Context c=getTargetContext();
        ContentResolver resolver=c.getContentResolver();
        String tag="hnr-"+UUID.randomUUID().toString();
        String folder="Download/HNR/Test/"+tag+"/";
        String name=tag+".nsp";
        byte[] data=read(getContext().getAssets().open("2048.nsp"));
        Uri downloads=MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        try {
            long count=CloudLibrary.transfer(c,name,data.length,null,folder,new ByteArrayInputStream(data),
                    new AtomicBoolean(),(n,total)->{});
            require(count==data.length,"saved size");
            List<GameTitle> games=new ArrayList<>();
            RetailLibrary.restore(c,games);
            GameTitle entry=games.stream().filter(g->g.title.equals(tag)).findFirst().orElseThrow(AssertionError::new);
            require(RetailLibrary.media(entry) && Arrays.equals(data,read(resolver.openInputStream(entry.source))),"restored bytes");
            for(int mode=0;mode<4;mode++) {
                String temp=mode==0?name:"tmp"+mode+".nsp";
                AtomicBoolean cancel=new AtomicBoolean();
                boolean stop=mode==2;
                try {
                    CloudLibrary.transfer(c,temp,data.length+(mode==1?1:0),null,folder,
                            new ByteArrayInputStream(mode==3?"<html>".getBytes():data),cancel,(n,total)->cancel.set(stop));
                    throw new AssertionError("invalid save "+mode);
                } catch(CloudLibrary.Problem p) {require(!stop,"cancel");}
                catch(InterruptedIOException e) {require(stop,"unexpected interruption");}
            }
            try(Cursor row=resolver.query(downloads,new String[]{"_display_name","is_pending"},"relative_path=?",new String[]{folder},null)) {
                require(row!=null && row.getCount()==1 && row.moveToFirst() && name.equals(row.getString(0)) && row.getInt(1)==0,"partial file cleanup");
            }
            require(Arrays.equals(data,read(resolver.openInputStream(entry.source))),"existing file kept");
        } finally {
            List<GameTitle> titles=new ArrayList<>();
            RetailLibrary.restore(c,titles);
            for(GameTitle game:titles) if(tag.equals(game.title) && RetailLibrary.media(game)) RetailLibrary.forget(c,game);
            // Instrumentation stops its process as soon as finish() returns.
            require(c.getSharedPreferences("original-titles",0).edit().commit(),"flush removed test entry");
            resolver.delete(downloads,"relative_path=?",new String[]{folder});
        }
    }
    @Override public void onStart() {
        Bundle report=new Bundle();
        try {
            lists();transfer();
            report.putString("stream","PASS Baidu/Quark listings, auth, domains, Android Downloads, restore, bytes, duplicate, truncated, cancel, HTML");
            finish(Activity.RESULT_OK,report);
        } catch(Throwable problem) {
            report.putString("stream",android.util.Log.getStackTraceString(problem));
            finish(Activity.RESULT_CANCELED,report);
        }
    }
}
