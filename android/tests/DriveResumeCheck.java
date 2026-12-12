// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.security.cert.Certificate;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

/** Offline transport on an empty test AVD. Pass -e large yes only with at least 18 GiB free. */
public final class DriveResumeCheck extends Instrumentation {
    private long size,stop;
    private boolean change;
    private long offset;
    private static final int BLOCK=512*1024;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        boolean big="yes".equals(args.getString("large"));
        size=(big?16L<<30:6L<<20)+17007;
        stop=(big?5L<<30:2L<<20)+BLOCK;
        start();
    }
    private static void check(boolean pass,String reason) {if(!pass) throw new AssertionError(reason);}
    private final class Reply extends HttpsURLConnection {
        private final byte[] json;
        Reply(URL url) throws IOException {
            super(url);
            switch(url.getPath()) {
                case "/api/filemetas":
                    json="{errno:0,info:[{dlink:'https://d.pcs.baidu.com/body'}]}".getBytes("UTF-8"); break;
                case "/1/clouddrive/file/download":
                    json="{code:0,data:[{download_url:'https://dl.pds.quark.cn/body'}]}".getBytes("UTF-8"); break;
                case "/body":json=null;break;
                default:throw new IOException("Not in fixture");
            }
        }
        @Override public int getResponseCode() {
            if(json!=null) return 200;
            String range=getRequestProperty("Range");
            offset=range==null?0:Long.parseLong(range.substring(6,range.length()-1));
            if(offset!=0) check("\"file1\"".equals(getRequestProperty("If-Range")),"missing validator");
            return offset==0?200:206;
        }
        @Override public String getHeaderField(String key) {
            if(key.equalsIgnoreCase("ETag")) return change?"\"file2\"":"\"file1\"";
            if(key.equalsIgnoreCase("Content-Range") && offset>0) return "bytes "+offset+"-"+(size-1)+"/"+size;
            return null;
        }
        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public boolean usingProxy(){return false;}
        @Override public String getCipherSuite(){return "fixture";}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
        @Override public long getContentLengthLong(){return json==null?size-offset:json.length;}
        @Override public OutputStream getOutputStream(){return new ByteArrayOutputStream();}
        @Override public InputStream getInputStream(){
            if(json!=null) return new ByteArrayInputStream(json);
            return new InputStream(){
                long pos=offset;
                @Override public int available(){return (int)Math.min(BLOCK,size-pos);}
                @Override public int read(){throw new AssertionError("unexpected byte read");}
                @Override public int read(byte[] data,int start,int length) throws IOException {
                    if(pos==size) return -1;
                    if(offset==0 && pos>=stop) throw new SocketTimeoutException("test interruption");
                    int n=(int)Math.min(length,size-pos);
                    Arrays.fill(data,start,start+n,(byte)(pos/BLOCK%251));
                    ByteBuffer.wrap(data,start,8).putLong(pos);
                    if(pos==0) ByteBuffer.wrap(data).putInt(256,0x48454144);
                    pos+=n;
                    return n;
                }
            };
        }
    }
    private void exercise(NetDrive drive) throws Exception {
        Context c=getTargetContext();
        String id="test"+UUID.randomUUID(),path="Download/HNR/"+id+"/";
        NetDrive.Item item=new NetDrive.Item("/"+id,id+".xci",false,size);
        DriveJob first=new DriveJob(c,drive,item,new DriveDestination(null,path));
        CloudLibrary.Progress progress=(n,total)->{
            if((n&((1L<<30)-1))<64L*1024*1024) android.util.Log.i("HNR.Test",drive+" progress "+n);
        };
        try {
            first.remember();
            try { first.transfer(c,null,progress);throw new AssertionError("missing disconnect"); }
            catch(SocketTimeoutException expected) {check(first.position==stop,"wrong stop");}
            DriveJob resumed=DriveJob.restore(c);
            check(resumed.position==stop,"wrong checkpoint");
            change=true;
            try {resumed.transfer(c,null,progress);throw new AssertionError("ETag reuse");}
            catch(CloudLibrary.Problem expected){check(expected.getMessage().contains("相同"),"ETag mismatch");}
            change=false;
            check(DriveJob.restore(c).position==stop,"lost progress");
            resumed.transfer(c,null,progress);
            check(resumed.done && offset==stop && resumed.position==size && DriveJob.restore(c)==null,"resumption");
            List<GameTitle> titles=new ArrayList<>();RetailLibrary.restore(c,titles);
            GameTitle saved=titles.stream().filter(g->id.equals(g.title)).findFirst().orElseThrow(AssertionError::new);
            try(android.content.res.AssetFileDescriptor desc=c.getContentResolver().openAssetFileDescriptor(saved.source,"r");
                    FileInputStream in=desc.createInputStream()) {
                check(desc.getLength()==size,"reported length");
                for(long pos=0;pos<size;pos+=BLOCK) {
                    ByteBuffer sample=ByteBuffer.allocate(8);
                    check(in.getChannel().read(sample,pos)==8 && sample.getLong(0)==pos,"block "+pos);
                }
                ByteBuffer end=ByteBuffer.allocate(1);
                check(in.getChannel().read(end,size-1)==1 && end.get(0)==(byte)((size-1)/BLOCK%251),"last byte");
            }
            android.util.Log.i("HNR.Test",drive+" PASS "+size+" resume "+stop);
        } finally {
            DriveJob left=DriveJob.restore(c);
            if(left!=null && left.file.id.equals(item.id)) left.discard(c);
            List<GameTitle> titles=new ArrayList<>();RetailLibrary.restore(c,titles);
            for(GameTitle g:titles) if(id.equals(g.title) && RetailLibrary.media(g)) RetailLibrary.forget(c,g);
            c.getSharedPreferences("original-titles",0).edit().commit();
            c.getContentResolver().delete(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,"relative_path=?",new String[]{path});
        }
    }
    @Override public void onStart() {
        Bundle out=new Bundle();
        try {
            Context c=getTargetContext();
            check("x86_64".equals(Build.SUPPORTED_ABIS[0]) && DriveJob.restore(c)==null,"requires idle test AVD");
            for(NetDrive d:NetDrive.values()) check(!c.getSharedPreferences("drives",0).getBoolean(d.name(),false),"test accounts only");
            URL.setURLStreamHandlerFactory(p->"https".equals(p)?new URLStreamHandler(){
                protected URLConnection openConnection(URL u) throws IOException {return new Reply(u);}
            }:null);
            try {DriveJob.validateResponse(200,stop,size,size,null);throw new AssertionError("unsafe restart");}
            catch(CloudLibrary.Problem expected){check(expected.getMessage().contains("断点"),"range");}
            try {DriveJob.validateResponse(206,stop,size,size-stop,"bytes 1-2/3");throw new AssertionError("invalid range");}
            catch(CloudLibrary.Problem expected){check(expected.getMessage().contains("位置"),"bounds");}
            try {DriveJob.checkSpace(1024,size);throw new AssertionError("full disk");}
            catch(CloudLibrary.Problem expected){check(expected.getMessage().contains("不足"),"full");}
            for(NetDrive d:NetDrive.values()) exercise(d);
            out.putString("stream","PASS offline Baidu and Quark: each "+size+" bytes, resumed from "+stop+", ETag, range, disk checks, block markers");
            finish(Activity.RESULT_OK,out);
        } catch(Throwable error) {
            out.putString("stream",android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED,out);
        }
    }
}
