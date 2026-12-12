// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.*;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class HbMenuView extends View {
    interface Listener {
        void selected(int index);
        void launch(int index);
        void error(String detail);
    }
    private static final int WIDTH = 1280, HEIGHT = 720, HEADER = 8192;
    private static final int NAME_BYTES = 96, CAPTION_SIZE = 148;
    private static native int step(byte[] nro, ByteBuffer exchange);
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayDeque<int[]> pending = new ArrayDeque<>();
    private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF screen = new RectF();
    private static final int ART = HEADER + WIDTH * HEIGHT * 4, ART_STEP = 262144;
    private final ByteBuffer exchange = ByteBuffer.allocateDirect(ART + MainActivity.CAPACITY * ART_STEP)
        .order(ByteOrder.LITTLE_ENDIAN);
    private byte[] guest;
    private CatalogProgram[] entries = {};
    private final Map<String,byte[]> artwork = new HashMap<>(); // Owned by the rendering worker.
    private CatalogProgram[] uploaded;
    private String[] names = {};
    private Bitmap image;
    private int focus, generation;
    private boolean rendering, closed;
    private float downX, downY;

    HbMenuView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setFocusableInTouchMode(true);
        setClickable(true);
        setContentDescription("正在载入 hbmenu");
    }

    void catalogue(List<String> titles, List<CatalogProgram> programs, int selected) {
        entries=programs.toArray(new CatalogProgram[0]);
        names = titles.toArray(new String[0]);
        focus = Math.max(0, Math.min(selected, names.length - 1));
        generation++;
        pending.clear();
        action(0, -1);
    }

    void action(int keys, int touched) {
        if (closed || pending.size() >= 12) return;
        pending.addLast(new int[]{keys, touched});
        pump();
    }

    private void pump() {
        if (rendering || closed || pending.isEmpty()) return;
        rendering = true;
        int[] event = pending.removeFirst();
        int stamp = generation, selected = focus;
        String[] rows = names;
        CatalogProgram[] catalog=entries;
        worker.execute(() -> {
            try {
                if (guest == null) try (InputStream input = getContext().getAssets().open("hnr-hbmenu.nro")) {
                    guest = RuntimeCore.readImage(input);
                }
                exchange.putInt(0, 0x48424d31);
                exchange.putInt(4, rows.length);
                exchange.putInt(8, selected);
                exchange.putInt(12, event[0]);
                exchange.putInt(16, event[1]);
                exchange.putInt(20, 0);
                for (int i=0; i<rows.length; i++) {
                    byte[] title = rows[i].getBytes(StandardCharsets.UTF_8);
                    int n = Math.min(title.length, NAME_BYTES - 1);
                    while (n > 0 && n < title.length && (title[n] & 0xc0) == 0x80) n--;
                    exchange.position(32 + i * NAME_BYTES);
                    exchange.put(title, 0, n).put((byte)0);
                }
                if (!Arrays.equals(uploaded,catalog)) {
                    int artMask=0;
                    for (int i=0;i<catalog.length;i++) {
                        String id=catalog[i].id;
                        if (!artwork.containsKey(id)) artwork.put(id, tileArt(catalog[i],rows[i]));
                        byte[] bytes=artwork.get(id);
                        if (bytes!=null) {
                            exchange.position(ART+i*ART_STEP);
                            exchange.put(bytes);
                            artMask |= 1<<i;
                        }
                    }
                    exchange.putInt(32+MainActivity.CAPACITY*NAME_BYTES+4+32*CAPTION_SIZE,artMask);
                    uploaded=catalog;
                }
                int rc = step(guest, exchange);
                if (rc != 0 || exchange.getInt(20) != 0x46524d31)
                    throw new IOException("hbmenu 客体返回 " + rc);
                int index = exchange.getInt(24), launch = exchange.getInt(28);
                if (index < 0 || index >= Math.max(1, rows.length) || launch < -1 ||
                        launch >= rows.length || (launch >= 0 && launch != index))
                    throw new IOException("hbmenu 返回的程序编号无效");
                exchange.position(HEADER);
                Bitmap frame = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
                frame.copyPixelsFromBuffer(exchange);
                drawCaptions(frame);
                post(() -> {
                    rendering = false;
                    if (closed) return;
                    if (stamp == generation) {
                        image = frame;
                        focus = index;
                        setContentDescription("hbmenu 程序库 · " + (rows.length == 0 ? "空" : rows[index]));
                        invalidate();
                        if (rows.length > 0) listener.selected(index);
                        if (launch >= 0) { pending.clear(); listener.launch(launch); }
                    }
                    pump();
                });
            } catch (IOException | RuntimeException | LinkageError error) {
                post(() -> {
                    rendering = false;
                    if (closed) return;
                    if (stamp == generation) { pending.clear(); listener.error(error.getMessage()); }
                    pump();
                });
            }
        });
    }

    private byte[] tileArt(CatalogProgram program,String label) {
        Bitmap tile=program.icon();
        if (tile==null) {
            boolean maze=label.equals("口袋迷宫"), journal=label.equals("显示与存档手记");
            boolean art=label.equals("像素画"), gpu=label.equals("图形演示");
            if (!maze && !journal && !art && !gpu) return null;
            tile=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(tile);
            Paint p=new Paint();
            canvas.drawColor(maze?0xff345368:journal?0xff355b49:art?0xff725379:0xff395688);
            if (maze) {
                p.setColor(0xff152d3e);
                for (int i=0;i<4;i++) {
                    int x=45+i*48, y=i%2==0?46:107;
                    canvas.drawRect(x,y,x+20,y+104,p);
                }
                p.setColor(0xff53dde8); canvas.drawRect(17,49,37,69,p);
                p.setColor(0xffffc358); canvas.drawRect(215,184,237,206,p);
            } else if (journal) {
                p.setColor(0xffeee9cb); canvas.drawRect(65,41,192,212,p);
                p.setColor(0xff93af80); canvas.drawRect(65,41,82,212,p);
                for(int y=78;y<180;y+=24) canvas.drawRect(97,y,170,y+5,p);
            } else {
                p.setColor(art?0xffeeab74:0xff7aaeee); canvas.drawRect(42,54,155,155,p);
                p.setColor(art?0xffffdf91:0xff87d8dc); canvas.drawRect(112,117,207,209,p);
                p.setColor(art?0xffa45261:0xff3f779f); canvas.drawRect(112,117,155,155,p);
            }
        }
        byte[] result=new byte[(256*256+140*140)*3];
        int offset=0;
        for (int size:new int[]{256,140}) {
            Bitmap scaled=Bitmap.createScaledBitmap(tile,size,size,true);
            int[] colors=new int[size*size];
            scaled.getPixels(colors,0,size,0,0,size,size);
            for(int c:colors) {
                result[offset++]=(byte)(c>>>16);
                result[offset++]=(byte)(c>>>8);
                result[offset++]=(byte)c;
            }
        }
        return result;
    }

    private void drawCaptions(Bitmap frame) throws IOException {
        Canvas canvas = new Canvas(frame);
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        int offset = 32 + MainActivity.CAPACITY * NAME_BYTES;
        int count = exchange.getInt(offset);
        if (count < 0 || count > 32) throw new IOException("hbmenu 文字数据无效");
        byte[] text = new byte[128];
        for (int i=0; i<count; i++) {
            int base = offset + 4 + i * CAPTION_SIZE;
            paint.setTextSize(exchange.getInt(base+8));
            int rgba = exchange.getInt(base+16);
            paint.setColor(Color.argb(rgba >>> 24, rgba & 255, rgba >>> 8 & 255, rgba >>> 16 & 255));
            exchange.position(base+20);
            exchange.get(text);
            int length = 0;
            while (length < text.length && text[length] != 0) length++;
            String s = new String(text, 0, length, StandardCharsets.UTF_8);
            String fit = TextUtils.ellipsize(s, paint, exchange.getInt(base+12), TextUtils.TruncateAt.END).toString();
            canvas.drawText(fit, exchange.getInt(base), exchange.getInt(base+4), paint);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xffeaf1f4);
        float scale = Math.min(getWidth() / (float) WIDTH, getHeight() / (float) HEIGHT);
        float x=(getWidth()-WIDTH*scale)/2, y=(getHeight()-HEIGHT*scale)/2;
        screen.set(x,y,x+WIDTH*scale,y+HEIGHT*scale);
        if (image != null) canvas.drawBitmap(image,null,screen,filter);
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX=e.getX(); downY=e.getY(); return true;
        }
        if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
        float dx=e.getX()-downX;
        if (Math.abs(dx)>getWidth()*0.06f && Math.abs(dx)>Math.abs(e.getY()-downY)) {
            action(dx<0?2:1,-1); return true;
        }
        if (!screen.contains(e.getX(),e.getY())) return true;
        float x=(e.getX()-screen.left)*WIDTH/screen.width(), y=(e.getY()-screen.top)*HEIGHT/screen.height();
        if (x>=29 && y>=470 && y<=652 && ((int)x-29)%170<140) {
            int index=Math.max(0,focus-6)+((int)x-29)/170;
            if(index<names.length) action(index==focus?16:0,index);
        } else if(y>=110 && y<=366 && x>=117 && x<=1000) performClick();
        return true;
    }
    @Override public boolean performClick() {
        super.performClick();
        action(16,-1);
        return true;
    }
    void close() { closed=true; pending.clear(); worker.shutdown(); }
}
