// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.webkit.CookieManager;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** User's own drive, read-only. Web login, list and download endpoints may change independently. */
enum NetDrive {
    BAIDU("百度网盘","https://pan.baidu.com/disk/main","/"),
    QUARK("夸克网盘","https://pan.quark.cn/list#/list/all","0");

    static final int PAGE_SIZE=100;
    final String title,home,root;
    private static final String QUARK_API="https://drive-pc.quark.cn/1/clouddrive/file/";
    private static final String QUARK_QUERY="?pr=ucpro&fr=pc&uc_param_str=";
    NetDrive(String title,String home,String root) {this.title=title;this.home=home;this.root=root;}

    static final class Item {
        final String id,name;
        final boolean folder;
        final long size;
        Item picture;
        Item(String id,String name,boolean folder,long size) {
            this.id=id;this.name=name;this.folder=folder;this.size=size;
        }
    }
    static final class Page {
        final List<Item> items=new ArrayList<>();
        boolean more;
    }
    static final class Error extends IOException {
        final boolean login;
        Error(String message,boolean login) { super(message);this.login=login; }
    }

    private static boolean domain(String host,String suffix) {
        return host.equals(suffix) || host.endsWith("."+suffix);
    }
    boolean allows(String value,boolean web) {
        try {
            URI uri=new URI(value);
            String host=uri.getHost();
            if(host==null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo()!=null ||
                    (uri.getPort()!=-1 && uri.getPort()!=443)) return false;
            host=host.toLowerCase(Locale.ROOT);
            if(this==BAIDU) {
                if(web) return domain(host,"baidu.com");
                return host.equals("pan.baidu.com") || domain(host,"pcs.baidu.com") || domain(host,"baidupcs.com");
            }
            if(web) return domain(host,"quark.cn") || domain(host,"uc.cn") || domain(host,"taobao.com") ||
                    domain(host,"alipay.com") || domain(host,"alibaba.com");
            return domain(host,"quark.cn");
        } catch(URISyntaxException invalid) { return false; }
    }

    // No credentials are copied to preferences, URLs or logs. Only request cookies
    // WebView would send to this exact HTTPS origin and path. Re-evaluate on redirect.
    private HttpsURLConnection request(String address,String body,long start,int count) throws IOException {
        for(int hop=0;hop<6;hop++) {
            if(!allows(address,false)) throw new Error("网盘返回了未支持的下载域名",false);
            URL url=new URL(address);
            HttpsURLConnection conn=(HttpsURLConnection)url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(35000);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept-Encoding","identity");
            conn.setRequestProperty("Referer",this==BAIDU?"https://pan.baidu.com/":"https://pan.quark.cn/");
            conn.setRequestProperty("User-Agent","HNR/0.29 (Android)");
            String cookies=CookieManager.getInstance().getCookie(address);
            if(cookies!=null && !cookies.isEmpty()) conn.setRequestProperty("Cookie",cookies);
            if(count>0) conn.setRequestProperty("Range","bytes="+start+"-"+(start+count-1));
            boolean success=false;
            try {
                if(body!=null) {
                    byte[] data=body.getBytes(StandardCharsets.UTF_8);
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type","application/json;charset=UTF-8");
                    conn.setRequestProperty("Origin","https://pan.quark.cn");
                    conn.setDoOutput(true);
                    conn.setFixedLengthStreamingMode(data.length);
                    try(OutputStream out=conn.getOutputStream()) { out.write(data); }
                }
                int status=conn.getResponseCode();
                if(status>=300 && status<400 && body==null) {
                    String location=conn.getHeaderField("Location");
                    if(location==null) throw new IOException("Redirect missing");
                    address=new URL(url,location).toExternalForm();
                    continue;
                }
                if(status==401 || status==403) throw new Error("请在网盘官网确认登录和文件权限，再重试",true);
                if(status==429) throw new Error("网盘访问频繁，请稍后再试",false);
                if(count>0 && status!=206) throw new Error("网盘未提供分段读取",false);
                if(count==0 && status!=200) throw new Error("网盘响应异常 · HTTP "+status,false);
                success=true;
                return conn;
            } finally { if(!success) conn.disconnect(); }
        }
        throw new Error("网盘重定向过多，请重新登录",true);
    }

    private JSONObject json(String address,String body) throws IOException,JSONException {
        HttpsURLConnection conn=request(address,body,0,0);
        try(InputStream in=conn.getInputStream()) {
            ByteArrayOutputStream response=new ByteArrayOutputStream();
            byte[] buf=new byte[8192];
            for(int n;(n=in.read(buf))!=-1;) {
                if(n==0 || response.size()+n>4*1024*1024) throw new IOException("Invalid listing length");
                response.write(buf,0,n);
            }
            String raw=response.toString("UTF-8").trim();
            if(!raw.startsWith("{")) throw new Error("请先在网盘官网完成登录",true);
            return new JSONObject(raw);
        } finally { conn.disconnect(); }
    }

    private void verify(JSONObject json) throws Error {
        int code=json.optInt(this==BAIDU?"errno":"code",-1);
        int status=this==BAIDU?200:json.optInt("status",200);
        if(code==0 && status==200) return;
        if(this==QUARK && code==23018)
            throw new Error("夸克限制了此文件的网页下载大小，未取得下载地址 · 23018",false);
        boolean login=code==-6 || code==401 || code==40101 || status==401 || status==403;
        throw new Error(login?"请完成登录或重新授权":"网盘未接受请求 · "+code,login);
    }

    Page list(String directory,int page) throws IOException,JSONException {
        String dir=URLEncoder.encode(directory,"UTF-8");
        String api=this==BAIDU?"https://pan.baidu.com/api/list?web=1&dir="+dir+"&page="+page+
                "&num="+PAGE_SIZE+"&order=name&desc=0&showempty=0":
                QUARK_API+"sort"+QUARK_QUERY+"&pdir_fid="+dir+"&_page="+page+"&_size="+PAGE_SIZE+
                "&_fetch_total=1&_sort=file_type:asc,file_name:asc";
        return parseList(json(api,null),page);
    }

    Page parseList(JSONObject response,int page) throws JSONException,Error {
        verify(response);
        boolean baidu=this==BAIDU;
        JSONArray rows=(baidu?response:response.getJSONObject("data")).getJSONArray("list");
        Page result=new Page();
        Map<String,Item> pictures=new HashMap<>();
        for(int i=0;i<rows.length();i++) {
            JSONObject row=rows.getJSONObject(i);
            boolean dir=baidu?row.optInt("isdir")==1:row.has("dir")?
                    (row.optBoolean("dir") || row.optInt("dir")==1):row.optInt("file_type",-1)==0;
            String name=row.optString(baidu?"server_filename":"file_name","");
            String id=row.optString(baidu?"path":"fid","");
            if(name.isEmpty() || id.isEmpty()) continue;
            Item item=new Item(id,name,dir,row.optLong("size",-1));
            if(dir || CloudLibrary.extension(name)) result.items.add(item);
            else if(item.size>0 && item.size<=2*1024*1024 && name.matches("(?i).+[.](jpg|jpeg|png|webp)"))
                pictures.put(stem(name),item);
        }
        for(Item item:result.items) if(!item.folder) item.picture=pictures.get(stem(item.name));
        JSONObject metadata=response.optJSONObject("metadata");
        long total=metadata==null?-1:metadata.optLong("_total",-1);
        result.more=total>=0?(long)page*PAGE_SIZE<total:rows.length()>=PAGE_SIZE;
        return result;
    }

    private static String stem(String name) {
        return name.substring(0,name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
    }

    String link(Item file) throws IOException,JSONException {
        JSONArray ids=new JSONArray().put(file.id);
        JSONObject response=this==BAIDU?
            json("https://pan.baidu.com/api/filemetas?web=1&dlink=1&target="+URLEncoder.encode(ids.toString(),"UTF-8"),null):
            json(QUARK_API+"download"+QUARK_QUERY,new JSONObject().put("fids",ids).toString());
        return parseLink(file,response);
    }

    String parseLink(Item file,JSONObject response) throws JSONException,Error {
        verify(response);
        JSONArray rows=response.optJSONArray(this==BAIDU?"info":"data");
        if(rows==null || rows.length()!=1) throw new Error("网盘未提供单文件下载地址",false);
        JSONObject selected=rows.getJSONObject(0);
        String id=selected.optString(this==BAIDU?"path":"fid",file.id);
        if(!file.id.equals(id) || selected.optLong("size",file.size)!=file.size)
            throw new Error("文件已变化，请刷新列表",false);
        String value=selected.optString(this==BAIDU?"dlink":"download_url","");
        if(!allows(value,false)) throw new Error("网盘未提供可用的 HTTPS 下载地址",false);
        return value;
    }

    byte[] cover(Item item,TitleIcon decoder,java.util.function.BooleanSupplier cancelled) throws IOException,JSONException,java.security.GeneralSecurityException {
        if(item.picture!=null) {
            Item picture=item.picture;
            HttpsURLConnection conn=request(link(picture),null,0,0);
            try {
                byte[] data=new byte[(int)picture.size];
                try(DataInputStream in=new DataInputStream(conn.getInputStream())) {
                    in.readFully(data);
                    if(in.read()!=-1) throw new IOException("Unexpected picture size");
                }
                return data;
            } finally {conn.disconnect();}
        }
        if(item.size<3072 || decoder==null || !decoder.available()) return null;
        String url=link(item);
        TitleIcon.Source source=TitleIcon.segmented(item.size,(position,read)->{
            if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            HttpsURLConnection conn=request(url,null,position,read);
            try {
                String range="bytes "+position+"-"+(position+read-1)+"/"+item.size;
                if(!range.equals(conn.getHeaderField("Content-Range"))) throw new IOException("Unexpected range");
                byte[] data=new byte[read];
                try(DataInputStream in=new DataInputStream(conn.getInputStream())) {in.readFully(data);}
                return data;
            } finally { conn.disconnect(); }
        });
        return decoder.read(source,item.size,item.name.toLowerCase(Locale.ROOT).endsWith(".xci"));
    }

    long save(android.content.Context c,Item item,DriveDestination dest,AtomicBoolean cancel,
              CloudLibrary.Progress progress) throws IOException,JSONException {
        if(item.size<=0) throw new Error("网盘未报告文件长度，请刷新后重试",false);
        String url=link(item);
        if(cancel.get()) throw new InterruptedIOException();
        HttpsURLConnection conn=request(url,null,0,0);
        try {
            if(conn.getContentLengthLong()>=0 && conn.getContentLengthLong()!=item.size)
                throw new Error("下载长度和网盘记录不一致，请确认登录和下载权限",false);
            try(InputStream in=conn.getInputStream()) {
                return CloudLibrary.transfer(c,item.name,item.size,dest.tree,dest.path,in,cancel,progress);
            }
        } finally { conn.disconnect(); }
    }
}
