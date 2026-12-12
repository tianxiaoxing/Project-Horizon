// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;

final class HbMenuView extends View {
    static final String EDIZON = "d85ecaec9ff045baa3a569191f94c993802a3787bbfbb83268ffec6fe5e48edb";
    static final String ORIGINAL = "6cf6d130515723ebe0041c2479420caf9726895087439ff7b2e528c2ed39c100";
    static final String ROOT = "sdmc:/switch/";
    private static final int LEFT = 1 << 12, RIGHT = 1 << 14, A = 1;
    private static final int WIDTH = 1280, HEIGHT = 720;
    private static final int CANCEL = -1, TILE = 0x10000;
    interface Listener {
        void selected(int index);
        void launch(int index);
        void error(String detail);
    }
    interface Screen {
        int present(ByteBuffer pixels, String path, int position, int scroll);
    }
    private static native String boot(byte[] executable,byte[] menu,Screen screen);
    private static native String runOriginal(byte[] guest, String[] names, byte[][] images, byte[] keys, Screen screen);

    private static native String runApplication(byte[] image, byte[] font, Object signals, int battery, Screen screen,
                                                int ro, int data, int bss, boolean continuous);

    static String runEdiZon(Context context, byte[] image, java.util.concurrent.atomic.AtomicBoolean stop,
                            java.io.File root, BlockingQueue<Integer> events,
                            java.util.function.Consumer<Bitmap> show) throws IOException {
        if (!EDIZON.equals(RuntimeCore.imageId(image))) throw new IOException("EdiZon SE 文件校验失败");
        try (InputStream font=context.getAssets().open("hnr-ui.ttf")) {
            return runLinear(context,image,RuntimeCore.readImage(font),EDIZON,null,stop,root,events,()->0,show);
        }
    }

    static String runLinear(Context context, byte[] image, byte[] font, String id, NsoImage game,
                            java.util.concurrent.atomic.AtomicBoolean stop, java.io.File root,
                            BlockingQueue<Integer> events, java.util.function.IntSupplier held,
                            java.util.function.Consumer<Bitmap> show) {
        Object signals=NativeRuntime.applicationSignals(stop,root,id);
        int charge=context.getSystemService(android.os.BatteryManager.class)
            .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
        boolean continuous=game!=null && !GameTitle.BUNDLED.equals(id);
        Bitmap shared=game!=null?Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888):null;
        long[] deadline={System.nanoTime()};
        int[] lastRoute={0};
        return runApplication(image,font,signals,charge,(pixels,path,number,route) -> {
            if (route!=lastRoute[0]) {
                lastRoute[0]=route;
                String mode=route==1?"Vulkan 转换 · 首帧与 CPU 逐字节一致":
                        route==3?"首帧像素不一致 · 已切至 CPU":"Vulkan 计算不可用 · 已切至 CPU";
                RunReport.event(context,"HNR nvdrv / VI · 1280×720 RGBA8 · "+mode);
                android.util.Log.i("HNR.VI",mode);
            }
            if (stop.get()) return CANCEL;
            Bitmap frame=shared!=null?shared:Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888);
            frame.copyPixelsFromBuffer(pixels);
            show.accept(frame);
            if (game==null && number==1) return 0; // splash screen
            try {
                while (!stop.get()) {
                    Integer input;
                    if(continuous) {
                        long now=System.nanoTime();
                        deadline[0]=Math.max(now,deadline[0]+16666667L);
                        input=events.poll(deadline[0]-now,TimeUnit.NANOSECONDS);
                        input=(input==null?0:input)|held.getAsInt();
                    } else {
                        input=events.poll(60,TimeUnit.MILLISECONDS);
                        if(input==null) continue;
                    }
                    int keys=(input & 0xf0) >>> 4 | (input & 0x300) >>> 2 | (input & 0xc00);
                    if ((input&1)!=0) keys|=LEFT;
                    if ((input&2)!=0) keys|=RIGHT;
                    if ((input&4)!=0) keys|=1<<13;
                    if ((input&8)!=0) keys|=1<<15;
                    if (continuous || keys!=0) return keys;
                }
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            return CANCEL;
        },game==null?0:game.roStart,game==null?0:game.dataStart,game==null?0:game.bssSize,continuous);
    }

    static String execute(Context context, byte[] guest, String[] names, byte[][] images, Screen screen) throws IOException {
        if (!ORIGINAL.equals(RuntimeCore.imageId(guest))) throw new IOException("hbmenu 3.6.1 校验失败");
        if (names.length != images.length || names.length == 0) throw new IOException("程序库为空");
        byte[] executable=screen instanceof HbMenuView.Session ? ((Session)screen).bootstrap : null;
        if (executable==null) try (InputStream source=context.getAssets().open("hbl.nsp")) {
            executable=HorizonPackage.load(source,40946,false);
        }
        String problem=boot(executable,guest,screen);
        if(problem!=null) throw new IOException("hbl.nsp · "+problem);
        try (InputStream keys=context.getAssets().open("hnr-keys.ttf")) {
            return runOriginal(guest,names,images,RuntimeCore.readImage(keys),screen);
        }
    }

    private final Set<String> demos = new HashSet<>();
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF screen = new RectF();
    private volatile Session current;
    private Bitmap image;
    private int scroll, position;
    private float downX, downY;

    HbMenuView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setFocusableInTouchMode(true);
        setClickable(true);
    }

    private static String filename(String label, String digest) {
        switch (label) {
            case "口袋迷宫": return "PocketMaze.nro";
            case "显示与存档手记": return "DisplayJournal.nro";
            case "图形演示": return "Graphics.nro";
            case "像素画": return "PixelArt.nro";
            default:
                String base = label.replaceFirst("(?i)\\.nro$", "").replaceAll("[^a-zA-Z0-9_-]", "_");
                if (base.isEmpty() || base.matches("_+")) base = "Program-" + digest.substring(0,8);
                return base.substring(0, Math.min(90,base.length())) + ".nro";
        }
    }

    static Bitmap icon(String name) {
        Bitmap icon=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(icon);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xffffffff);
        switch(name) {
            case "hbmenu":
                p.setShader(new android.graphics.LinearGradient(0,0,200,256,0xff2367ce,0xff12bfc6,android.graphics.Shader.TileMode.CLAMP));
                canvas.drawPaint(p);
                p.setShader(null);
                p.setColor(0xffffffff);
                for(int y:new int[]{61,136}) for(int x:new int[]{61,136})
                    canvas.drawRoundRect(x,y,x+59,y+59,11,11,p);
                break;
            case "DisplayJournal.nro":
                canvas.drawColor(0xff5766bf);
                canvas.drawRoundRect(56,41,200,215,18,18,p);
                p.setColor(0xff5766bf);
                for (int y=87;y<170;y+=33) canvas.drawRoundRect(83,y,y>130?142:173,y+11,5,5,p);
                p.setColor(0xffffca57);
                canvas.drawRect(151,41,174,78,p);
                break;
            case "PocketMaze.nro":
                canvas.drawColor(0xff087972);
                p.setStrokeWidth(16);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLines(new float[]{49,49,207,49,207,49,207,148,49,49,49,95,
                    49,153,49,207,49,207,207,207,101,104,154,104,154,104,154,154,154,154,99,154},p);
                p.setColor(0xffffd665);
                canvas.drawCircle(50,123,15,p);
                break;
            case "Graphics.nro":
                canvas.drawColor(0xff3b91cd);
                p.setColor(0xffffd371);
                canvas.drawCircle(166,87,34,p);
                p.setColor(0xffccf1fd);
                canvas.drawCircle(65,239,139,p);
                p.setColor(0xff44d3c3);
                canvas.drawCircle(244,276,140,p);
                break;
            case "PixelArt.nro":
                canvas.drawColor(0xfff26a61);
                String[] shape={"0110110","1111111","1111111","0111110","0011100","0001000"};
                for(int y=0;y<shape.length;y++) for(int x=0;x<7;x++) if(shape[y].charAt(x)=='1')
                    canvas.drawRect(44+x*24,56+y*24,68+x*24,80+y*24,p);
                break;
            default:
                canvas.drawColor(0xff667585);
                p.setTextSize(90);
                p.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(name.isEmpty()?"?":name.substring(0,1),128,158,p);
        }
        return icon;
    }

    static Bitmap homeIcon(CatalogProgram item,String title,boolean demo) {
        if (!demo || EDIZON.equals(item.id)) {
            // NRO0 stores the optional ASET immediately after the program.
            // Respect its icon offsets, including for third-party NRO imports.
            try {
                byte[] image=item.menuImage();
                ByteBuffer h=ByteBuffer.wrap(image).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                int base=image.length>=0x80?h.getInt(0x18):-1;
                if(base>=0x80 && base<=image.length-56 && h.getInt(base)==0x54455341) {
                    long off=h.getLong(base+8),len=h.getLong(base+16);
                    if(off>=56 && len>0 && len<=2097152 && off<=image.length-base-len) {
                        android.graphics.BitmapFactory.Options options=new android.graphics.BitmapFactory.Options();
                        options.inJustDecodeBounds=true;
                        android.graphics.BitmapFactory.decodeByteArray(image,base+(int)off,(int)len,options);
                        if(options.outWidth>0 && options.outWidth<=1024 && options.outHeight>0 && options.outHeight<=1024) {
                            options.inJustDecodeBounds=false;
                            Bitmap bmp=android.graphics.BitmapFactory.decodeByteArray(image,base+(int)off,(int)len,options);
                            if(bmp!=null) return bmp;
                        }
                    }
                }
            } catch(IOException e) { android.util.Log.w("HNR","Cannot read NRO icon",e); }
        }
        return icon(demo?filename(title,item.id):title);
    }

    // Add metadata only to HNR demos on the virtual SD card. Stored digests stay stable.
    private static byte[] withDemoArtwork(byte[] bytes, String name) throws IOException {
        if(bytes.length<128 || java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(24)!=bytes.length)
            return bytes;
        String title;
        switch (name) {
            case "DisplayJournal.nro": title="Journal"; break;
            case "Graphics.nro": title="Graphics"; break;
            case "PocketMaze.nro": title="Pocket Maze"; break;
            case "PixelArt.nro": title="Pixel Art"; break;
            default: return bytes;
        }
        Bitmap icon=icon(name);
        java.io.ByteArrayOutputStream jpg=new java.io.ByteArrayOutputStream();
        if(!icon.compress(Bitmap.CompressFormat.JPEG,94,jpg)) throw new IOException("图标编码失败");
        byte[] nacp=new byte[0x4000];
        for(int lang=0;lang<16;lang++) {
            System.arraycopy(title.getBytes(java.nio.charset.StandardCharsets.US_ASCII),0,nacp,lang*0x300,title.length());
            System.arraycopy(new byte[]{72,78,82},0,nacp,lang*0x300+0x200,3);
        }
        System.arraycopy(new byte[]{48,46,49,57},0,nacp,0x3060,4);
        return ByteBuffer.allocate(bytes.length+56+jpg.size()+nacp.length).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put(bytes).putInt(0x54455341).putInt(0).putLong(56).putLong(jpg.size())
            .putLong(56+jpg.size()).putLong(nacp.length).putLong(0).putLong(0).put(jpg.toByteArray()).put(nacp).array();
    }

    private final class Session implements Screen, Runnable {
        final List<String> labels;
        final List<CatalogProgram> entries;
        final Map<String,Integer> indices = new LinkedHashMap<>();
        final BlockingQueue<Integer> events = new ArrayBlockingQueue<>(16);
        final byte[] original;
        byte[] bootstrap;
        int restore;
        int target = -1;
        int settle;

        Session(List<String> titles,List<CatalogProgram> programs,int preferred,byte[] original) {
            this.labels = titles;
            this.entries = new ArrayList<>(programs);
            this.original = original;
            this.restore = preferred;
        }

        @Override public void run() {
            try {
                byte[] guest = original;
                if (guest == null) try (InputStream input = getContext().getAssets().open("hbmenu.nro")) {
                    guest = RuntimeCore.readImage(input);
                }
                List<byte[]> images = new ArrayList<>();
                Set<String> used = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                for (int i=0; i<entries.size(); i++) {
                    CatalogProgram program = entries.get(i);
                    if (program.id.equals(ORIGINAL)) continue;
                    String name = EDIZON.equals(program.id) ? "EdiZon.nro" : filename(labels.get(i), program.id);
                    if (!used.add(name)) {
                        name = program.id + ".nro";
                        while (!used.add(name)) name = "_" + name;
                    }
                    indices.put(name,i);
                    byte[] image=program.menuImage();
                    images.add(demos.contains(program.id) ? withDemoArtwork(image,name) : image);
                }
                if (current != this) return;
                if (!indices.containsValue(restore)) restore = -1;
                String next = execute(getContext(),guest,indices.keySet().toArray(new String[0]),images.toArray(new byte[0][]),this);
                if (current != this) return;
                Integer index = next != null && next.startsWith(ROOT) ? indices.get(next.substring(ROOT.length())) : null;
                if (index == null) throw new IOException(next == null ? "客体启动失败" : next);
                post(() -> {
                    if (current != this) return;
                    current = null;
                    listener.launch(index);
                });
            } catch (IOException | RuntimeException | LinkageError error) {
                post(() -> {
                    if (current != this) return;
                    current = null;
                    listener.error(error.getMessage());
                });
            }
        }

        @Override public int present(ByteBuffer pixels, String path, int focus, int offset) {
            if (current != this) return CANCEL;
            Integer index = indices.get(path.substring(ROOT.length()));
            if (index == null) return CANCEL;
            // Restore by sending controller events through the guest's own navigation loop.
            if (restore >= 0 && restore != index && focus+1 < indices.size()) return RIGHT;
            restore = -1;
            if (target >= 0 && focus != target) return focus < target ? RIGHT : LEFT;
            target = -1;
            // Let hbmenu finish scrolling before sleeping for the next input.
            int desired = -170 * Math.min(focus, Math.max(0,indices.size()-7));
            if (Math.abs(offset-desired)>5 && settle++ < 20) return 0;
            settle = 0;
            Bitmap frame = Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888);
            frame.copyPixelsFromBuffer(pixels);
            post(() -> {
                if (current != this) return;
                image = frame;
                scroll = offset;
                position = focus;
                setContentDescription("hbmenu 程序库 · " + labels.get(index));
                listener.selected(index);
                invalidate();
            });
            try {
                int key = events.take();
                if (key >= TILE) {
                    target = Math.min(indices.size()-1,key-TILE);
                    if (target != focus) return focus < target ? RIGHT : LEFT;
                    target = -1;
                    return A;
                }
                return key;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return CANCEL;
            }
        }
    }

    void catalogue(List<String> titles,List<CatalogProgram> programs,int preferred,byte[] original,Set<String> bundled,byte[] bootstrap) {
        if (demos.isEmpty()) {
            demos.addAll(bundled);
            demos.remove(EDIZON);
        }
        cancel();
        image = null;
        setContentDescription("正在启动原版 hbmenu 3.6.1");
        invalidate();
        current = new Session(titles,programs,preferred,original);
        current.bootstrap=bootstrap;
        worker.execute(current);
    }

    void action(int keys) {
        Session session = current;
        if (session == null || image == null) return;
        session.events.offer(keys == 1 ? LEFT : keys == 2 ? RIGHT : A);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xfff5f7f9);
        if(image==null) {
            Paint text=new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(18*getResources().getDisplayMetrics().scaledDensity);
            text.setColor(0xff42636b);
            canvas.drawText("正在打开 hbmenu…",getWidth()/2f,getHeight()/2f,text);
        }
        float scale = Math.min(getWidth() / (float) WIDTH, getHeight() / (float) HEIGHT);
        float x=(getWidth()-WIDTH*scale)/2, y=(getHeight()-HEIGHT*scale)/2;
        screen.set(x,y,x+WIDTH*scale,y+HEIGHT*scale);
        if (image != null) canvas.drawBitmap(image,null,screen,filter);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX=event.getX();
            downY=event.getY();
            return true;
        }
        if (event.getActionMasked() != MotionEvent.ACTION_UP || image==null || current==null) return true;
        float dx=event.getX()-downX;
        if (Math.abs(dx)>getWidth()*0.06f && Math.abs(dx)>Math.abs(event.getY()-downY)) {
            action(dx<0?2:1);
            return true;
        }
        if (!screen.contains(event.getX(),event.getY())) return true;
        float x=(event.getX()-screen.left)*WIDTH/screen.width();
        float y=(event.getY()-screen.top)*HEIGHT/screen.height();
        int tileX=(int)x-29-scroll;
        if (tileX>=0 && y>=470 && y<=652 && tileX%170<140) {
            int index=tileX/170;
            if (index < current.indices.size()) {
                if (index==position) performClick();
                else current.events.offer(TILE+index);
            }
        } else if ((y>=110 && y<=366 && x>=117 && x<=1000) || (y>660 && x>1100)) performClick();
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        action(16);
        return true;
    }

    void cancel() {
        Session old=current;
        current=null;
        if (old!=null) {
            old.events.clear();
            old.events.offer(CANCEL);
        }
    }
    void close() { cancel(); worker.shutdown(); }
}
