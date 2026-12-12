// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONException;

/** First-party sign in, then a read-only native browser for the two private drives. */
public final class NetDiskActivity extends Activity {
    private static final int F=-1, W=-2;
    private final ExecutorService files=Executors.newSingleThreadExecutor();
    private final ExecutorService icons=Executors.newFixedThreadPool(2);
    private final AtomicBoolean cancel=new AtomicBoolean();
    private final Deque<Dir> history=new ArrayDeque<>();
    private SharedPreferences prefs;
    private NetDrive drive;
    private Dir current;
    private WebView browser;
    private TextView location;
    private LinearLayout root;
    private int ink,muted,paper,surface,accent,pale;
    private boolean dark,saving;
    private volatile int generation;
    private static final class Dir {
        final String id,label;
        final int page;
        Dir(String id,String label,int page) {this.id=id;this.label=label;this.page=page;}
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if(Build.VERSION.SDK_INT>=33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::onBackPressed);
        prefs=getSharedPreferences("drives",0);
        dark=getSharedPreferences("desktop",0).getBoolean("dark",false);
        ink=dark?0xfff5f7fa:0xff202c36;
        muted=dark?0xffbcc4cf:0xff556574;
        paper=dark?0xff25272b:0xfff2f4f6;
        surface=dark?0xff35393f:Color.WHITE;
        root=column();
        root.setBackgroundColor(paper);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            int side=dp(16);
            v.setPadding(side+insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                    side+insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom()+dp(6));
            return insets;
        });
        setContentView(root);
        if(Build.VERSION.SDK_INT>=30) {
            WindowInsetsController control=getWindow().getInsetsController();
            if(control!=null) {
                control.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                control.hide(WindowInsets.Type.systemBars());
            }
        }
        getWindow().setStatusBarColor(paper);
        getWindow().setNavigationBarColor(paper);
        if(!dark) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        select("QUARK".equals(prefs.getString("last",""))?NetDrive.QUARK:NetDrive.BAIDU);
    }
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout column() {
        LinearLayout view=new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }
    private LinearLayout row() {
        LinearLayout view=new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    private GradientDrawable fill(int color,int radius) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    private TextView text(String value,int size,int color) {
        TextView label=new TextView(this);
        label.setText(value);label.setTextColor(color);label.setTextSize(size);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);label.setEllipsize(TextUtils.TruncateAt.END);
        return label;
    }
    private TextView button(String value,boolean active,Runnable action) {
        TextView b=text(value,14,active?Color.WHITE:ink);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(12),0,dp(12),0);
        b.setMinHeight(dp(40));
        b.setBackground(fill(active?accent:surface,20));
        if(action!=null) b.setOnClickListener(v->action.run());
        b.setFocusable(true);
        b.setOnFocusChangeListener((v,focus)->{
            GradientDrawable shape=fill(active?accent:surface,20);
            if(focus) shape.setStroke(dp(3),0xff00cdb7);
            v.setBackground(shape);
        });
        android.util.TypedValue style=new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground,style,true);
        b.setForeground(getDrawable(style.resourceId));
        return b;
    }
    private void add(LinearLayout row,View child) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(W,W);
        p.setMargins(dp(3),0,dp(3),0);
        row.addView(child,p);
    }
    private void flex(LinearLayout row,View v) { row.addView(v,new LinearLayout.LayoutParams(0,W,1)); }
    private void body(View v) { root.addView(v,new LinearLayout.LayoutParams(F,0,1)); }
    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:
                android.R.style.Theme_Material_Light_Dialog_Alert);
    }
    private void tell(String message) { Toast.makeText(this,message,Toast.LENGTH_LONG).show(); }
    private void resetView() {
        generation++;
        if(browser!=null) {
            WebView old=browser;
            browser=null;
            root.removeView(old);old.stopLoading();old.setWebViewClient(null);old.destroy();
        }
        location=null;
        root.removeAllViews();
    }
    private void header() {
        resetView();
        LinearLayout bar=row();
        add(bar,button("‹  返回",false,this::onBackPressed));
        for(NetDrive d:NetDrive.values()) {
            add(bar,button(d.title,drive==d,()->{ if(d!=drive) select(d); }));
        }
        flex(bar,new View(this));
        add(bar,button("下载目录",false,this::destination));
        add(bar,button("更多",false,this::options));
        root.addView(bar,F,dp(56));
    }
    private void select(NetDrive next) {
        drive=next;
        accent=drive==NetDrive.BAIDU?0xff1966e3:0xff6549ce;
        pale=dark?0xff454b58:drive==NetDrive.BAIDU?0xffe6f0ff:0xfff0ecff;
        history.clear();
        current=null;
        if(prefs.getBoolean(drive.name(),false)) load(favorite());
        else welcome(null);
    }
    private Dir base() {return new Dir(drive.root,"全部文件",1);}
    private Dir favorite() {
        return new Dir(prefs.getString(drive+".dir",drive.root),prefs.getString(drive+".name","全部文件"),1);
    }
    private void options() {
        dialog().setTitle("网盘游戏").setItems(new String[]{"登录或切换"+drive.title+"账号","打开全部文件",
                "清除两家网盘的登录状态","其他来源 · 系统文档"},(d,i)->{
            if(i==0) login();
            if(i==1) {history.clear();load(base());}
            if(i==2) logout();
            if(i==3) {setResult(RESULT_OK,new Intent().putExtra("legacy",true)); finish();}
        }).show();
    }
    private void clearFavorite() {
        prefs.edit().remove(drive+".dir").remove(drive+".name").apply();
        history.clear();current=null;
    }
    private void logout() {
        dialog().setTitle("退出百度和夸克账号？")
                .setMessage("清除 HNR 内两家网盘的网页登录状态和常用目录。保留手机上的游戏与存档。")
                .setNegativeButton("取消",null).setPositiveButton("退出",(d,i)->{
            resetView();
            SharedPreferences.Editor edit=prefs.edit();
            for(NetDrive n:NetDrive.values()) edit.remove(n.name()).remove(n+".dir").remove(n+".name");
            edit.remove("last").apply();
            current=null;history.clear();
            try {
                CookieManager cookies=CookieManager.getInstance();
                WebStorage.getInstance().deleteAllData();
                cookies.removeAllCookies(any->{
                    cookies.flush();
                    if(!isFinishing() && !isDestroyed()) welcome(null);
                });
            } catch(RuntimeException failure) { welcome("无法清除网页登录状态，请检查系统 WebView"); }
        }).show();
    }
    private void destination() {
        EditText name=new EditText(this);
        name.setSingleLine(true);
        name.setTextColor(ink);
        name.setHintTextColor(muted);
        String folder=prefs.getString("folder","");
        name.setText(folder.isEmpty()?"HNR/Games":folder);
        name.setSelection(name.length());
        LinearLayout form=column();
        form.setPadding(dp(24),dp(10),dp(24),0);
        form.addView(text("当前   "+new DriveDestination(this).path,14,muted));
        form.addView(text("在手机 Download 下创建或使用子目录",14,muted));
        form.addView(name,F,W);
        AlertDialog.Builder b=dialog().setTitle("下载目录").setView(form)
                .setNegativeButton("取消",null).setPositiveButton("保存",null);
        android.net.Uri tree=GameFolder.current(this);
        if(tree!=null && GameFolder.writable(this,tree))
            b.setNeutralButton("沿用游戏目录",(d,i)->useFolder(""));
        AlertDialog box=b.show();
        box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=name.getText().toString().trim();
            if(!DriveDestination.valid(value)) {name.setError("请填写有效的子目录，例如 HNR/Games");return;}
            box.dismiss();useFolder(value);
        });
    }
    private void useFolder(String folder) {
        prefs.edit().putString("folder",folder).apply();
        String path="下载到   "+new DriveDestination(this).path;
        if(location!=null) location.setText(path);
        tell(path);
    }
    private View cloud() {
        return new View(this) {
            protected void onDraw(Canvas c) {
                Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(accent);
                c.scale(getWidth()/100f,getHeight()/80f);
                c.drawCircle(26,44,21,p);c.drawCircle(48,32,27,p);c.drawCircle(73,43,22,p);
                c.drawRect(26,41,73,65,p);
                p.setColor(Color.WHITE);p.setStrokeWidth(5);p.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(50,25,50,52,p);c.drawLine(39,42,50,53,p);c.drawLine(61,42,50,53,p);
            }
        };
    }
    private void welcome(String error) {
        header();
        LinearLayout center=column();
        center.setGravity(Gravity.CENTER);
        center.setBackground(fill(surface,18));
        boolean compact=getResources().getConfiguration().screenHeightDp<440;
        center.addView(cloud(),dp(compact?66:94),dp(compact?52:76));
        TextView title=text(drive.title+"游戏库",compact?21:26,ink);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        center.addView(title,F,dp(compact?34:48));
        TextView hint=text(error==null?"在官网完成登录后，选择网盘里的游戏文件夹":error,14,muted);
        hint.setSingleLine(false);hint.setMaxLines(2);
        center.addView(hint,F,dp(compact?36:52));
        LinearLayout controls=row();
        add(controls,button("登录"+drive.title,true,this::login));
        if(error!=null) add(controls,button("重试",false,()->load(current==null?favorite():current)));
        center.addView(controls,W,W);
        body(center);
        location=text("下载到   "+new DriveDestination(this).path,13,muted);
        root.addView(location,F,dp(34));
    }

    @SuppressWarnings("SetJavaScriptEnabled")
    private void login() {
        resetView();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        try {
            LinearLayout bar=row();
            add(bar,button("‹  关闭",false,this::closeLogin));
            TextView site=text(drive.title+"   ·   "+android.net.Uri.parse(drive.home).getHost(),14,ink);
            flex(bar,site);
            add(bar,button("登录后进入游戏库",true,()->{
                CookieManager.getInstance().flush();
                clearFavorite();
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
                load(base());
            }));
            root.addView(bar,F,dp(52));
            browser=new WebView(this);
            WebSettings settings=browser.getSettings();
            settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
            settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
            settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            settings.setSupportZoom(true);settings.setBuiltInZoomControls(true);settings.setDisplayZoomControls(false);
            settings.setUseWideViewPort(true);settings.setLoadWithOverviewMode(true);
            browser.setWebViewClient(new WebViewClient(){
                @Override public boolean shouldOverrideUrlLoading(WebView web,WebResourceRequest request) {
                    if(web!=browser) return true;
                    if(!request.isForMainFrame()) return !"https".equals(request.getUrl().getScheme());
                    if(drive.allows(request.getUrl().toString(),true)) return false;
                    tell("请在网盘官网内完成登录");return true;
                }
                @Override public void onPageStarted(WebView web,String url,Bitmap icon) {
                    if(web!=browser) return;
                    if(!drive.allows(url,true)) {web.stopLoading();site.setText("已阻止离开网盘登录页");return;}
                    site.setText(drive.title+"   ·   "+android.net.Uri.parse(url).getHost());
                }
                @Override public void onReceivedError(WebView web,WebResourceRequest r,WebResourceError e) {
                    if(web==browser && r.isForMainFrame()) site.setText("官网加载失败，请检查网络后重试");
                }
            });
            body(browser);
            browser.loadUrl(drive.home);
        } catch(RuntimeException failure) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            welcome("无法打开登录页，请更新 Android System WebView");
        }
    }
    private void closeLogin() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if(current!=null) load(current);
        else welcome(null);
    }

    private String problem(Exception failure) {
        if(failure instanceof NetDrive.Error || failure instanceof CloudLibrary.Problem) return failure.getMessage();
        if(failure instanceof JSONException) return "网盘返回格式已变化，请稍后再试";
        if(failure instanceof java.net.SocketTimeoutException) return "连接超时，请检查网络";
        if(failure instanceof java.net.UnknownHostException) return "无法连接网盘，请检查网络";
        return "操作失败，请检查网络、网盘授权和本机空间";
    }
    private void load(Dir dir) {
        header();
        current=dir;
        NetDrive selected=drive;
        int ticket=generation;
        body(text("正在读取 "+dir.label+" …",16,muted));
        files.execute(()->{
            try {
                NetDrive.Page page=selected.list(dir.id,dir.page);
                if(ticket!=generation) return;
                TitleIcon reader=null;
                try { reader=new TitleIcon(new File(RetailContent.system(this),"suyu/keys/prod.keys")); }
                catch(IOException e) { RunReport.event(this,"网盘 · 本机封面配置读取失败"); }
                TitleIcon decoder=reader;
                runOnUiThread(()->{
                    if(ticket!=generation) return;
                    prefs.edit().putBoolean(selected.name(),true).putString("last",selected.name()).apply();
                    RunReport.event(this,selected.title+" · 已读取目录 · 可显示 "+page.items.size()+" 项");
                    library(page,decoder);
                });
            } catch(IOException | JSONException | RuntimeException failure) {
                runOnUiThread(()->{
                    if(ticket!=generation) return;
                    if(failure instanceof NetDrive.Error && ((NetDrive.Error)failure).login)
                        prefs.edit().remove(selected.name()).apply();
                    String reason=problem(failure);
                    RunReport.event(this,selected.title+" · 目录读取失败 · "+reason);
                    welcome(reason);
                });
            }
        });
    }
    private void library(NetDrive.Page page,TitleIcon decoder) {
        header();
        LinearLayout bar=row();
        if(!drive.root.equals(current.id)) add(bar,button("上一级",false,this::up));
        TextView title=text(current.label,17,ink);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        title.setPadding(dp(8),0,dp(8),0);
        flex(bar,title);
        if(current.page>1) add(bar,button("上一页",false,()->page(-1)));
        if(current.page>1 || page.more) add(bar,text("第 "+current.page+" 页",13,muted));
        if(page.more) add(bar,button("下一页",false,()->page(1)));
        add(bar,button("刷新",false,()->load(current)));
        boolean pinned=favorite().id.equals(current.id);
        TextView pin=button(pinned?"常用目录":"设为游戏库",pinned,null);
        pin.setOnClickListener(v->{
            prefs.edit().putString(drive+".dir",current.id).putString(drive+".name",current.label).apply();
            tell("下次打开"+drive.title+"将直接进入这里");
            pin.setText("常用目录");
        });
        add(bar,pin);
        root.addView(bar,F,dp(52));
        if(page.items.isEmpty()) body(text(page.more?"本页没有游戏，请查看下一页":"这里没有文件夹或 XCI、NSP、NSZ 文件",16,muted));
        else {
            GridView grid=new GridView(this);
            int width=getResources().getConfiguration().screenWidthDp;
            grid.setNumColumns(Math.max(3,Math.min(8,(width-24)/148)));
            grid.setVerticalSpacing(dp(10));grid.setHorizontalSpacing(dp(10));
            grid.setPadding(dp(4),dp(6),dp(4),dp(6));
            grid.setDrawSelectorOnTop(true);
            grid.setAdapter(new Covers(page.items,decoder));
            grid.setOnItemClickListener((g,v,index,id)->{
                NetDrive.Item item=page.items.get(index);
                if(item.folder) {history.push(current);load(new Dir(item.id,item.name,1));}
                else confirm(item);
            });
            body(grid);
        }
        root.addView(text(decoder==null || !decoder.available()?"可显示网盘中的同名图片   ·   内嵌封面需要本机配置":
                "选择游戏即可下载   ·   网盘支持分段读取时显示内嵌封面",13,muted),F,dp(30));
    }
    private void up() {load(history.isEmpty()?base():history.pop());}
    private void page(int delta) {load(new Dir(current.id,current.label,current.page+delta));}

    private final class Covers extends BaseAdapter {
        private final List<NetDrive.Item> entries;
        private final Map<NetDrive.Item,Bitmap> images=new HashMap<>();
        private final TitleIcon reader;
        private final NetDrive selected=drive;
        private final int ticket=generation;
        private final AtomicBoolean reported=new AtomicBoolean();
        Covers(List<NetDrive.Item> entries,TitleIcon reader) {this.entries=entries;this.reader=reader;}
        @Override public int getCount(){return entries.size();}
        @Override public NetDrive.Item getItem(int index){return entries.get(index);}
        @Override public long getItemId(int index){return index;}
        @Override public View getView(int index,View old,ViewGroup parent) {
            NetDrive.Item entry=getItem(index);
            LinearLayout tile=column();
            tile.setBackground(fill(surface,12));
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(8),dp(9),dp(8),dp(8));
            int side=dp(getResources().getConfiguration().screenHeightDp<440?92:120);
            FrameLayout art=new FrameLayout(NetDiskActivity.this);
            art.setBackground(fill(pale,10));
            if(entry.folder) {
                art.addView(new View(NetDiskActivity.this) {
                    protected void onDraw(Canvas c) {
                        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
                        p.setColor(accent);
                        c.scale(getWidth()/100f,getHeight()/100f);
                        c.drawRoundRect(19,26,48,48,5,5,p);
                        c.drawRoundRect(19,33,81,74,5,5,p);
                        p.setColor(0x45ffffff);c.drawRoundRect(19,41,81,74,5,5,p);
                    }
                },F,F);
            } else {
                String format=entry.name.substring(entry.name.length()-3).toUpperCase(Locale.ROOT);
                TextView ext=text(format,21,dark?ink:accent);
                ext.setTypeface(Typeface.DEFAULT_BOLD);art.addView(ext,F,F);
                if(images.get(entry)!=null) {
                    ImageView image=new ImageView(NetDiskActivity.this);
                    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    image.setImageBitmap(images.get(entry));art.addView(image,F,F);
                } else if((entry.picture!=null || (reader!=null && reader.available())) && !images.containsKey(entry) && ticket==generation) {
                    images.put(entry,null);
                    icons.execute(()->fetch(entry));
                }
            }
            tile.addView(art,side,side);
            TextView name=text(entry.name,14,ink);
            name.setSingleLine(false);name.setMaxLines(2);name.setLines(2);
            tile.addView(name,F,dp(46));
            tile.addView(text(entry.folder?"文件夹":entry.size>0?CloudLibrary.size(entry.size):"长度未知",12,muted),F,dp(18));
            return tile;
        }
        private void fetch(NetDrive.Item entry) {
            if(ticket!=generation) return;
            try {
                byte[] data=selected.cover(entry,reader,()->ticket!=generation);
                if(data==null || ticket!=generation) return;
                BitmapFactory.Options bounds=new BitmapFactory.Options();
                bounds.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(data,0,data.length,bounds);
                int width=bounds.outWidth,height=bounds.outHeight;
                if(entry.picture==null && (width!=256 || height!=256)) return;
                if(width<=0 || height<=0 || width>8192 || height>8192) return;
                bounds.inJustDecodeBounds=false;
                bounds.inSampleSize=1;
                while(Math.max(width,height)/bounds.inSampleSize>384) bounds.inSampleSize*=2;
                Bitmap image=BitmapFactory.decodeByteArray(data,0,data.length,bounds);
                runOnUiThread(()->{
                    if(ticket==generation && image!=null) {images.put(entry,image);notifyDataSetChanged();}
                });
            } catch(IOException | JSONException | java.security.GeneralSecurityException | RuntimeException failure) {
                if(ticket==generation && reported.compareAndSet(false,true)) RunReport.event(NetDiskActivity.this,selected.title+" · 封面读取失败 · "+
                        (failure instanceof NetDrive.Error?failure.getMessage():failure.getClass().getSimpleName()));
            }
        }
    }
    private void confirm(NetDrive.Item item) {
        DriveDestination target=new DriveDestination(this);
        dialog().setTitle("下载到手机").setMessage(item.name+"\n"+(item.size>0?CloudLibrary.size(item.size):"长度未知")+
                "\n\n"+target.path+"\n下载时请保持 HNR 在前台。")
                .setPositiveButton("下载",(d,i)->download(item,target))
                .setNeutralButton("更改目录",(d,i)->destination()).setNegativeButton("取消",null).show();
    }
    private void download(NetDrive.Item item,DriveDestination target) {
        if(saving) return;
        saving=true;cancel.set(false);
        NetDrive selected=drive;
        resetView();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout content=column();
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(40),0,dp(40),0);
        content.addView(text(item.name,18,ink),F,dp(48));
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);bar.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        content.addView(bar,F,dp(14));
        TextView status=text("正在取得下载地址…",14,muted);
        content.addView(status,F,dp(54));
        content.addView(button("取消下载",false,()->{cancel.set(true);status.setText("正在取消…");}),W,W);
        body(content);
        RunReport.event(this,selected.title+" · 开始下载 · "+item.size+" 字节");
        files.execute(()->{
            try {
                long bytes=selected.save(this,item,target,cancel,(n,total)->runOnUiThread(()->{
                    if(cancel.get()) return;
                    bar.setProgress((int)(1000.0*n/total));
                    status.setText(CloudLibrary.size(n)+"  /  "+CloudLibrary.size(total));
                }));
                RunReport.event(this,selected.title+" · 长度校验通过 · 已保存 "+bytes+" 字节");
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    saving=false;
                    setResult(RESULT_OK,new Intent().putExtra("tree",target.tree!=null));
                    finish();
                });
            } catch(IOException | JSONException | RuntimeException failure) {
                String reason=cancel.get()?"已取消下载":problem(failure);
                RunReport.event(this,selected.title+" · 下载未完成 · "+reason);
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    saving=false;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    load(current);
                    dialog().setTitle(selected.title).setMessage(reason).setPositiveButton("知道了",null).show();
                });
            }
        });
    }
    @Override public void onBackPressed() {
        if(saving) {tell("如需停止，请点取消下载");return;}
        if(browser!=null) {if(browser.canGoBack()) browser.goBack();else closeLogin();return;}
        if(current!=null && !history.isEmpty()) {up();return;}
        finish();
    }
    @Override protected void onDestroy() {
        cancel.set(true);
        if(root!=null) resetView();
        icons.shutdownNow();files.shutdownNow();
        super.onDestroy();
    }
}
