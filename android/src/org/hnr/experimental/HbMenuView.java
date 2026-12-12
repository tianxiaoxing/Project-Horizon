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
    private static native String runOriginal(byte[] guest, String[] names, byte[][] images, byte[] keys, Screen screen);

    static String execute(Context context, byte[] guest, String[] names, byte[][] images, Screen screen) throws IOException {
        if (!ORIGINAL.equals(RuntimeCore.imageId(guest))) throw new IOException("hbmenu 3.6.1 校验失败");
        if (names.length != images.length || names.length == 0) throw new IOException("程序库为空");
        try (InputStream keys=context.getAssets().open("hnr-keys.ttf")) {
            return runOriginal(guest,names,images,RuntimeCore.readImage(keys),screen);
        }
    }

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

    private final class Session implements Screen, Runnable {
        final List<String> labels;
        final List<CatalogProgram> entries;
        final Map<String,Integer> indices = new LinkedHashMap<>();
        final BlockingQueue<Integer> events = new ArrayBlockingQueue<>(16);
        final byte[] original;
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
                    String name = filename(labels.get(i), program.id);
                    if (!used.add(name)) {
                        name = program.id + ".nro";
                        while (!used.add(name)) name = "_" + name;
                    }
                    indices.put(name,i);
                    images.add(program.menuImage());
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

    void catalogue(List<String> titles,List<CatalogProgram> programs,int preferred,byte[] original) {
        cancel();
        image = null;
        setContentDescription("正在启动原版 hbmenu 3.6.1");
        invalidate();
        current = new Session(titles,programs,preferred,original);
        worker.execute(current);
    }

    void action(int keys) {
        Session session = current;
        if (session == null || image == null) return;
        session.events.offer(keys == 1 ? LEFT : keys == 2 ? RIGHT : A);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xff17232b);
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
