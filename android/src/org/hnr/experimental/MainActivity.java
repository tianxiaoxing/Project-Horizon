// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import android.util.AtomicFile;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int PICK = 1;
    static final int CAPACITY = 12;
    private static final int BYTE_CAPACITY = 33 * 1024 * 1024;
    private final List<String> sampleAssets = new ArrayList<>(Arrays.asList("save42.nro", "save7.nro", "horizon-frame.nro", NativeRuntime.LOADER_SAMPLE, NativeRuntime.GRAPHICS_SAMPLE));
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private final ArrayList<CatalogProgram> choices = new ArrayList<>();
    private final Map<String, CatalogProgram> programs = new LinkedHashMap<>();
    private final Map<String, String> sampleLabels = new HashMap<>();
    private ArrayAdapter<String> labels;
    private Spinner selection;
    private CheckBox softwareRenderer;
    private EditText save;
    private TextView log, nativeOutcome;
    private GuestSurface display;
    private Button pick, samples, run, nativeSample, ipcSample, tlsSample, loaderSample, graphicsSample, mediaSample, audoutSample, storageSample, stopButton, read, write;
    private AtomicBoolean stop;
    private boolean closed, operationInProgress, graphicsPreview, mediaPreview;
    private final BlockingQueue<Integer> buttonEvents = new ArrayBlockingQueue<>(32);
    private volatile int graphicsInput;
    private int keyInput, stickInput, touchInput;
    private static final int LEFT = 1, RIGHT = 2, UP = 4, DOWN = 8;
    private int totalImageBytes;

    private FrameLayout pages;
    private ScrollView toolsPage;
    private LinearLayout libraryPage, sessionPage, toolsColumn;
    private TextView libraryStatus, sessionTitle;
    private HbMenuView menu;
    private byte[] originalMenu;
    private boolean inSession, toolsOpen;
    private String lastOutcome = "";
    private int hatDirection;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        scroll.addView(column);
        pages = new FrameLayout(this);
        toolsPage = scroll;
        toolsColumn = column;
        pages.addView(scroll);
        setContentView(pages);
        TextView info = new TextView(this);
        info.setText("Horizon Native Runtime\nHomebrew 程序库\n"
            + "样本存档、像素输出 · Android API " + Build.VERSION.SDK_INT
            + " · " + String.join(", ", Build.SUPPORTED_ABIS)
            + " · 页字节数 " + Os.sysconf(OsConstants._SC_PAGESIZE)
            + "\n" + NativeRuntime.status());
        column.addView(info);
        labels = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new ArrayList<>());
        selection = new Spinner(this);
        selection.setAdapter(labels);
        column.addView(selection);
        softwareRenderer = new CheckBox(this);
        softwareRenderer.setText("此程序使用软件绘图");
        softwareRenderer.setVisibility(View.GONE);
        column.addView(softwareRenderer);
        softwareRenderer.setOnClickListener(view -> getSharedPreferences("renderers", MODE_PRIVATE).edit()
            .putBoolean(selected(), softwareRenderer.isChecked()).apply());
        selection.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> parent) { softwareRenderer.setVisibility(View.GONE); }
            public void onItemSelected(AdapterView<?> parent, View row, int position, long itemId) {
                CatalogProgram program = choices.get(position);
                softwareRenderer.setVisibility(program.usesNroBackend() ? View.VISIBLE : View.GONE);
                softwareRenderer.setChecked(getSharedPreferences("renderers", MODE_PRIVATE).getBoolean(program.id, false));
            }
        });
        pick = button(column, "导入 NRO", view -> pickDocument());
        samples = button(column, "添加内置样本", view -> submit(this::addSamples));
        run = button(column, "运行所选程序", view -> runSelected());
        nativeSample = button(column, "运行 JNI Homebrew 样本", view -> runNativeSample(NativeRuntime.SAMPLE));
        ipcSample = button(column, "运行 IPC 样本", view -> runNativeSample(NativeRuntime.IPC_SAMPLE));
        tlsSample = button(column, "运行 TLS IPC 样本", view -> runNativeSample(NativeRuntime.TLS_SAMPLE));
        loaderSample = button(column, "运行装载样本", view -> runNativeSample(NativeRuntime.LOADER_SAMPLE));
        graphicsSample = button(column, "运行图形样本", view -> {
            resetInput();
            runNativeSample(NativeRuntime.GRAPHICS_SAMPLE);
        });
        nativeOutcome = new TextView(this);
        nativeOutcome.setTextIsSelectable(true);
        nativeOutcome.setVisibility(View.GONE);
        column.addView(nativeOutcome);
        mediaSample = button(column, "运行音视频样本", view -> {
            resetInput();
            runNativeSample(NativeRuntime.MEDIA_SAMPLE);
        });
        audoutSample = button(column, "运行标准音频样本", view -> runNativeSample(NativeRuntime.AUDOUT_AUTO_SAMPLE));
        storageSample = button(column, "运行私有存档样本", view -> runNativeSample(NativeRuntime.STORAGE_SAMPLE));
        stopButton = button(column, "停止", view -> { if (stop != null) stop.set(true); });
        display = new GuestSurface(this);
        display.setVisibility(View.GONE);
        column.addView(display, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pad * 13));
        save = new EditText(this);
        save.setHint("所选程序的存档内容");
        save.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(1024)});
        column.addView(save);
        write = button(column, "写入存档", view -> saveSelected(true));
        read = button(column, "读取存档", view -> saveSelected(false));
        log = new TextView(this);
        log.setTextIsSelectable(true);
        column.addView(log);
        try {
            if (Arrays.asList(getAssets().list("")).contains("hbmenu.nro")) buildLibrary();
        } catch (IOException error) { throw new IllegalStateException("无法读取安装包资源", error); }
        submit(this::restore);
    }

    private void buildLibrary() {
        libraryPage = new LinearLayout(this);
        libraryPage.setOrientation(LinearLayout.VERTICAL);
        libraryPage.setBackgroundColor(0xff17232b);
        menu = new HbMenuView(this, new HbMenuView.Listener() {
            public void selected(int index) {
                if (index < choices.size()) selection.setSelection(index);
            }
            public void launch(int index) {
                if (operationInProgress || toolsOpen || inSession || index >= choices.size()) return;
                selection.setSelection(index);
                getSharedPreferences("menu",MODE_PRIVATE).edit().putString("focus",choices.get(index).id).apply();
                inSession = true;
                lastOutcome = "";
                String title=labels.getItem(index);
                sessionTitle.setText("口袋迷宫".equals(title) ? "口袋迷宫    方向键移动蓝块，抵达金色出口通关。B 返回程序库" : title);
                if (display.getParent() == toolsColumn) {
                    toolsColumn.removeView(display);
                    sessionPage.addView(display,1,new LinearLayout.LayoutParams(-1,0,1));
                }
                showPage(sessionPage);
                runSelected();
            }
            public void error(String detail) { libraryStatus.setText("菜单运行失败 · " + detail); }
        });
        libraryPage.addView(menu,new LinearLayout.LayoutParams(-1,0,1));
        libraryStatus = new TextView(this);
        libraryStatus.setSingleLine(true);
        libraryStatus.setText("正在载入程序库…");
        libraryPage.addView(libraryStatus);
        LinearLayout bar = new LinearLayout(this);
        libraryPage.addView(bar);
        menuButton(bar,"◀",v -> menu.action(1));
        menuButton(bar,"▶",v -> menu.action(2));
        menuButton(bar,"启动",v -> menu.action(16));
        menuButton(bar,"导入 NRO",v -> { if (!operationInProgress) pickDocument(); });
        menuButton(bar,"工具",v -> { if (!operationInProgress) { menu.cancel(); toolsOpen=true; showPage(toolsPage); } });
        sessionPage = new LinearLayout(this);
        sessionPage.setOrientation(LinearLayout.VERTICAL);
        sessionPage.setFocusableInTouchMode(true);
        sessionTitle = new TextView(this);
        sessionPage.addView(sessionTitle);
        LinearLayout controls = new LinearLayout(this);
        sessionPage.addView(controls);
        String[] captions = {"◀","▲","▼","▶","A","B"};
        int[] masks = {LEFT,UP,DOWN,RIGHT,16,32};
        for (int i=0;i<masks.length;i++) {
            int mask=masks[i];
            Button key=menuButton(controls,captions[i],v -> buttonEvents.offer(mask));
            key.setOnTouchListener((v,event) -> {
                int action=event.getActionMasked();
                if (action==MotionEvent.ACTION_DOWN) { touchInput |= mask; key.setPressed(true); }
                else if (action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
                    touchInput &= ~mask;
                    key.setPressed(false);
                }
                updateInput();
                return true;
            });
        }
        menuButton(controls,"退出",v -> { if (stop!=null) stop.set(true); });
        pages.addView(libraryPage);
        pages.addView(sessionPage);
        if (Build.VERSION.SDK_INT >= 30) pages.setOnApplyWindowInsetsListener((view,insets) -> {
            android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars() |
                android.view.WindowInsets.Type.displayCutout());
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return android.view.WindowInsets.CONSUMED;
        });
        Button back = new Button(this);
        back.setText("返回 hbmenu 程序库");
        back.setOnClickListener(v -> { if (!operationInProgress) returnToLibrary(); });
        toolsColumn.addView(back,0);
        showPage(libraryPage);
    }

    private Button menuButton(LinearLayout bar,String text,View.OnClickListener listener) {
        Button b=new Button(this);
        b.setText(text);
        b.setOnClickListener(listener);
        bar.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        return b;
    }

    private void showPage(View visible) {
        for (int i=0;i<pages.getChildCount();i++) {
            View page=pages.getChildAt(i);
            page.setVisibility(page==visible ? View.VISIBLE : View.GONE);
        }
        if (visible==sessionPage) sessionPage.requestFocus();
        else if (visible==libraryPage) menu.requestFocus();
    }

    private void returnToLibrary() {
        if (display.getParent()==sessionPage) {
            sessionPage.removeView(display);
            display.clearFrame();
            toolsColumn.addView(display,toolsColumn.indexOfChild(save),new LinearLayout.LayoutParams(-1,
                (int)(208*getResources().getDisplayMetrics().density)));
        }
        inSession=toolsOpen=false;
        showPage(libraryPage);
        refreshLibrary();
    }

    private void refreshLibrary() {
        List<String> titles=new ArrayList<>();
        for (int i=0;i<labels.getCount();i++) titles.add(labels.getItem(i));
        int index=-1;
        String preferred=getSharedPreferences("menu",MODE_PRIVATE).getString("focus","");
        for(int i=0;i<choices.size();i++) if(choices.get(i).id.equals(preferred)) { index=i; break; }
        menu.catalogue(titles,choices,index,originalMenu);
        libraryStatus.setText(lastOutcome.isEmpty() ? "点选程序卡片，再点启动" : lastOutcome);
    }

    @Override public void onBackPressed() {
        if (inSession) { if (stop!=null) stop.set(true); return; }
        if (toolsOpen) { if (!operationInProgress) returnToLibrary(); return; }
        super.onBackPressed();
    }

    private Button button(LinearLayout column, String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(listener);
        column.addView(button);
        return button;
    }

    private void busy(boolean active) {
        operationInProgress = active;
        if (!active) mediaPreview = false;
        pick.setEnabled(!active);
        samples.setEnabled(!active);
        selection.setEnabled(!active);
        softwareRenderer.setEnabled(!active);
        boolean selected = !active && !choices.isEmpty();
        run.setEnabled(selected);
        nativeSample.setEnabled(!active);
        ipcSample.setEnabled(!active);
        tlsSample.setEnabled(!active);
        loaderSample.setEnabled(!active);
        graphicsSample.setEnabled(!active);
        mediaSample.setEnabled(!active);
        audoutSample.setEnabled(!active);
        storageSample.setEnabled(!active);
        read.setEnabled(selected);
        write.setEnabled(selected);
        stopButton.setEnabled(active && stop != null);
        if (!active && menu!=null && !toolsOpen) {
            if (inSession) returnToLibrary();
            else refreshLibrary();
        }
    }

    private interface Work { void run() throws IOException; }

    private void submit(Work task) {
        busy(true);
        WORKER.execute(() -> {
            try { task.run(); }
            catch (RuntimeCore.Fault error) { event("fault", "", error.getMessage()); }
            catch (IOException | RuntimeException error) { event("fault", "", "HOST_IO"); }
            finally {
                runOnUiThread(() -> {
                    if (closed) return;
                    stop = null;
                    busy(false);
                });
            }
        });
    }

    private void event(String kind, String session, String detail) {
        String line = eventLine(kind, session, detail);
        runOnUiThread(() -> {
            if (!closed) {
                appendLog(line);
                if (menu!=null && !toolsOpen && ("fault".equals(kind) || "stopped".equals(kind) ||
                        ("exited".equals(kind) && lastOutcome.isEmpty()))) lastOutcome=kind+" · "+detail;
            }
        });
    }

    private static String eventLine(String kind, String session, String detail) {
        return "{\"kind\":" + JSONObject.quote(kind) + ",\"session\":"
            + JSONObject.quote(session) + ",\"detail\":" + JSONObject.quote(detail) + "}\n";
    }

    private void appendLog(String lines) {
        CharSequence previous = log.length() + lines.length() > 6000 ? "" : log.getText();
        log.setText(previous.toString() + lines);
    }

    private void publishNativeOutcome(String summary, String events) {
        runOnUiThread(() -> {
            if (closed) return;
            nativeOutcome.setText(summary);
            if (inSession) lastOutcome=summary.replace("客体调试输出\n","").replace('\n',' ');
            appendLog(events);
        });
    }

    private File path(String folder, String filename) throws IOException {
        File directory = new File(getFilesDir(), folder);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("directory");
        return new File(directory, filename);
    }

    private void register(CatalogProgram program) throws IOException {
        if (menu != null && HbMenuView.ORIGINAL.equals(program.id)) {
            originalMenu = program.menuImage();
            return;
        }
        programs.put(program.id, program);
        totalImageBytes += program.imageSize();
        String label = sampleLabels.getOrDefault(program.id,
            getSharedPreferences("titles", MODE_PRIVATE).getString(program.id, program.id.substring(0, 16)));
        runOnUiThread(() -> {
            if (closed) return;
            choices.add(program);
            labels.add(label);
        });
    }

    private void restore() throws IOException {
        List<String> assets=Arrays.asList(getAssets().list(""));
        if (assets.contains("display-journal.nro")) sampleAssets.add("display-journal.nro");
        if (assets.contains("pocket-maze.nro")) sampleAssets.add("pocket-maze.nro");
        for (String name : sampleAssets) {
            try (InputStream input = getAssets().open(name)) {
                sampleLabels.put(CatalogProgram.load(input).id, sampleName(name));
            }
        }
        File directory = path("programs", "unused").getParentFile();
        File[] files = directory.listFiles((dir, name) -> name.matches("[a-f0-9]{64}\\.nro"));
        if (files == null) throw new IOException("catalogue");
        Arrays.sort(files);
        for (File file : files) {
            if (programs.size() == CAPACITY) break;
            try (InputStream input = new AtomicFile(file).openRead()) {
                CatalogProgram program = CatalogProgram.load(input);
                if (!file.getName().equals(program.id + ".nro")) throw new IOException("digest");
                checkCapacity(program);
                register(program);
            } catch (IOException error) { event("fault", "", "CATALOGUE_ENTRY"); }
        }
        if (menu != null) {
            for (String name : Arrays.asList("pocket-maze.nro","display-journal.nro","horizon-frame.nro",NativeRuntime.GRAPHICS_SAMPLE)) {
                if (programs.size() >= CAPACITY) break;
                try (InputStream input=getAssets().open(name)) {
                    CatalogProgram demo=CatalogProgram.load(input);
                    if (programs.containsKey(demo.id) || totalImageBytes+demo.imageSize()>BYTE_CAPACITY) continue;
                    install(demo);
                }
            }
        }
    }

    private static String sampleName(String name) {
        switch(name) {
            case "pocket-maze.nro": return "口袋迷宫";
            case "display-journal.nro": return "显示与存档手记";
            case "native-graphics.nro": return "图形演示";
            case "horizon-frame.nro": return "像素画";
            default: return name;
        }
    }

    private void pickDocument() {
        graphicsPreview = false;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(intent, PICK); }
        catch (android.content.ActivityNotFoundException error) { event("fault", "", "NO_DOCUMENT_PICKER"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        submit(() -> {
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("document");
                CatalogProgram item=CatalogProgram.load(input);
                try (android.database.Cursor c=getContentResolver().query(uri,
                        new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)) {
                    if (c!=null && c.moveToFirst() && !c.isNull(0)) getSharedPreferences("titles",MODE_PRIVATE)
                        .edit().putString(item.id,c.getString(0)).apply();
                }
                if (menu != null && HbMenuView.ORIGINAL.equals(item.id)) {
                    originalMenu = item.menuImage();
                    runOnUiThread(() -> {
                        toolsOpen = false;
                        lastOutcome = "已载入原版 hbmenu 3.6.1";
                        showPage(libraryPage);
                    });
                } else install(item);
            }
        });
    }

    private void addSamples() throws IOException {
        for (String name : sampleAssets) {
            try (InputStream input = getAssets().open(name)) { install(input); }
        }
    }

    private void install(InputStream input) throws IOException {
        install(CatalogProgram.load(input));
    }

    private void install(CatalogProgram program) throws IOException {
        if (programs.containsKey(program.id)) { event("already_imported", "", program.id); return; }
        checkCapacity(program);
        writeAtomic(path("programs", program.id + ".nro"), program::writeImage);
        register(program);
        event("imported", "", program.id);
    }

    private void checkCapacity(CatalogProgram program) throws RuntimeCore.Fault {
        if (programs.size() >= CAPACITY || totalImageBytes + program.imageSize() > BYTE_CAPACITY) {
            throw new RuntimeCore.Fault("LIBRARY_FULL");
        }
    }

    private String selected() { return choices.get(selection.getSelectedItemPosition()).id; }

    private void runSelected() {
        graphicsPreview = false;
        CatalogProgram program = choices.get(selection.getSelectedItemPosition());
        String id = program.id;
        mediaPreview = program.usesNroBackend();
        boolean software = getSharedPreferences("renderers", MODE_PRIVATE).getBoolean(id, false);
        resetInput();
        String session = UUID.randomUUID().toString();
        AtomicBoolean cancellation = new AtomicBoolean();
        stop = cancellation;
        display.clearFrame();
        if (program.usesNroBackend()) {
            nativeOutcome.setVisibility(View.VISIBLE);
            nativeOutcome.setText("正在运行程序…");
        } else {
            nativeOutcome.setVisibility(View.GONE);
        }
        submit(() -> {
            event("running", session, id);
            try {
                if (program.usesNroBackend()) {
                    try (MediaPlayback playback = playback(session, cancellation)) {
                        publishNativeResult(session, program.runImported(cancellation, playback, volumeRoot(), software), playback.status());
                    }
                } else {
                    int code = program.runFixture(cancellation, savePort(id, session),
                        (width, height, pixels) -> presentFrame(session, width, height, pixels));
                    event("exited", session, Integer.toString(code));
                }
            } catch (RuntimeCore.Fault fault) {
                if (program.usesNroBackend()) publishNativeFault(session, fault);
                else event("STOPPED".equals(fault.getMessage()) ? "stopped" : "fault", session, fault.getMessage());
            }
        });
    }

    private static int gamepadKey(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_LEFT: return LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return RIGHT;
            case KeyEvent.KEYCODE_DPAD_UP: return UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return DOWN;
            case KeyEvent.KEYCODE_BUTTON_A: return 1 << 4;
            case KeyEvent.KEYCODE_BUTTON_B: return 1 << 5;
            case KeyEvent.KEYCODE_BUTTON_X: return 1 << 6;
            case KeyEvent.KEYCODE_BUTTON_Y: return 1 << 7;
            case KeyEvent.KEYCODE_BUTTON_L1: return 1 << 8;
            case KeyEvent.KEYCODE_BUTTON_R1: return 1 << 9;
            case KeyEvent.KEYCODE_BUTTON_START: return 1 << 10;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return 1 << 11;
            default: return 0;
        }
    }

    private void resetInput() { keyInput = stickInput = touchInput = graphicsInput = hatDirection = 0; buttonEvents.clear(); }

    private void updateInput() {
        final int combined = keyInput | stickInput | touchInput;
        if (mediaPreview) {
            int pressed = combined & ~graphicsInput;
            if (pressed!=0) buttonEvents.offer(pressed);
            graphicsInput = combined;
        }
        else if (graphicsPreview && !operationInProgress && combined != 0 && combined != graphicsInput) {
            graphicsInput = combined;
            runNativeSample(NativeRuntime.GRAPHICS_SAMPLE);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (menu!=null && !toolsOpen && !inSession && !operationInProgress) {
            int key=event.getKeyCode();
            int mask=key==KeyEvent.KEYCODE_DPAD_LEFT?LEFT:key==KeyEvent.KEYCODE_DPAD_RIGHT?RIGHT:
                key==KeyEvent.KEYCODE_BUTTON_A || key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_DPAD_CENTER?16:0;
            if (mask!=0) {
                if (event.getAction()==KeyEvent.ACTION_DOWN && (mask!=16 || event.getRepeatCount()==0)) menu.action(mask);
                return true;
            }
        }
        if (graphicsPreview || mediaPreview) {
            final int button = gamepadKey(event.getKeyCode());
            if (button != 0) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) keyInput |= button;
                else if (event.getAction() == KeyEvent.ACTION_UP) keyInput &= ~button;
                updateInput();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (menu!=null && !toolsOpen && !inSession && !operationInProgress && event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                && event.getActionMasked()==MotionEvent.ACTION_MOVE) {
            float axis=event.getAxisValue(MotionEvent.AXIS_HAT_X);
            if (Math.abs(axis)<0.5f) axis=event.getAxisValue(MotionEvent.AXIS_X);
            int dir=axis<-.5f?LEFT:axis>.5f?RIGHT:0;
            if (dir!=hatDirection && dir!=0) menu.action(dir);
            hatDirection=dir;
            return true;
        }
        if ((graphicsPreview || mediaPreview) && event.getActionMasked() == MotionEvent.ACTION_MOVE &&
                event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            final float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
            final float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            final float x = Math.abs(hatX) > 0.5f ? hatX : event.getAxisValue(MotionEvent.AXIS_X);
            final float y = Math.abs(hatY) > 0.5f ? hatY : event.getAxisValue(MotionEvent.AXIS_Y);
            stickInput = (x < -0.5f ? LEFT : x > 0.5f ? RIGHT : 0) |
                         (y < -0.5f ? UP : y > 0.5f ? DOWN : 0);
            updateInput();
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean active) {
        super.onWindowFocusChanged(active);
        if (!active) resetInput();
    }

    private void runNativeSample(String sample) {
        graphicsPreview = NativeRuntime.GRAPHICS_SAMPLE.equals(sample);
        boolean streaming = NativeRuntime.MEDIA_SAMPLE.equals(sample) ||
            NativeRuntime.AUDOUT_SAMPLE.equals(sample) || NativeRuntime.AUDOUT_AUTO_SAMPLE.equals(sample);
        mediaPreview = streaming;
        int buttons = graphicsPreview ? graphicsInput : 0;
        String session = UUID.randomUUID().toString();
        AtomicBoolean cancellation = new AtomicBoolean();
        stop = cancellation;
        display.clearFrame();
        nativeOutcome.setVisibility(View.VISIBLE);
        nativeOutcome.setText("正在运行样本…");
        submit(() -> {
            event("running", session, sample);
            try (InputStream image = getAssets().open(sample);
                    MediaPlayback playback = streaming ? playback(session, cancellation) : null) {
                NativeRuntime.Result result = NativeRuntime.runBundled(image, cancellation, sample, buttons, playback, volumeRoot());
                publishNativeResult(session, result, playback == null ? "" : playback.status());
            } catch (RuntimeCore.Fault fault) {
                publishNativeFault(session, fault);
            } catch (IOException error) {
                publishNativeOutcome("无法读取内置样本", eventLine("fault", session, "NATIVE_SAMPLE_IO"));
            }
        });
    }

    private File volumeRoot() { return new File(getFilesDir(), "native-volumes"); }

    private MediaPlayback playback(String session, AtomicBoolean cancellation) {
        MediaPlayback output = new MediaPlayback(cancellation, () -> graphicsInput,
            frame -> presentFrame(session, frame.width, frame.height, frame.pixels));
        output.useButtons(buttonEvents);
        return output;
    }

    private void publishNativeResult(String session, NativeRuntime.Result result, String mediaStatus) {
        String engine = result.compatibilityMode ? "arm64-compat" : result.nativeArm64 ? "arm64-native" : "cpp-interpreter";
        String exit = engine + ":" + result.code;
        String debug = result.debugOutput;
        String summary = debug.isEmpty() ? "未收到客体调试输出" : "客体调试输出\n" + debug;
        String events = debug.isEmpty() ? "" : eventLine("guest_debug", session, debug);
        NativeRuntime.Frame frame = result.frame;
        if (frame != null) {
            presentFrame(session, frame.width, frame.height, frame.pixels);
            summary += "\n图形后端 " + frame.renderer;
        }
        if (!mediaStatus.isEmpty()) summary += "\n" + mediaStatus;
        publishNativeOutcome(summary + "\n退出结果 " + exit, events + eventLine("exited", session, exit));
    }

    private void publishNativeFault(String session, RuntimeCore.Fault fault) {
        String code = fault.getMessage();
        boolean stopped = "STOPPED".equals(code);
        publishNativeOutcome(stopped ? "程序已停止" : "程序运行失败 " + code,
            eventLine(stopped ? "stopped" : "fault", session, code));
    }

    private void presentFrame(String session, int width, int height, int[] pixels) {
        Bitmap frame = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        runOnUiThread(() -> {
            if (closed) return;
            display.showFrame(frame);
        });
        event("frame", session, width + "x" + height);
    }

    private void saveSelected(boolean writing) {
        String id = selected();
        String text = save.getText().toString();
        submit(() -> {
            RuntimeCore.SavePort slot = savePort(id, "");
            if (writing) {
                slot.write(text.getBytes(StandardCharsets.UTF_8));
                return;
            }
            byte[] bytes = slot.read();
            if (bytes == null) throw new RuntimeCore.Fault("VFS_NOT_FOUND");
            String value = new String(bytes, StandardCharsets.UTF_8);
            runOnUiThread(() -> { if (!closed) save.setText(value); });
        });
    }

    private RuntimeCore.SavePort savePort(String programId, String session) {
        return new RuntimeCore.SavePort() {
            @Override public byte[] read() throws IOException {
                File file = path("saves", programId + ".txt");
                try (FileInputStream input = new AtomicFile(file).openRead()) {
                    ByteArrayOutputStream content = new ByteArrayOutputStream();
                    byte[] chunk = new byte[512];
                    int count;
                    while ((count = input.read(chunk)) != -1) {
                        if (content.size() + count > RuntimeCore.MAX_SAVE) throw new RuntimeCore.Fault("VFS_QUOTA");
                        content.write(chunk, 0, count);
                    }
                    event("loaded_save", session, programId);
                    return content.toByteArray();
                } catch (FileNotFoundException error) {
                    if (file.exists()) throw error;
                    return null;
                }
            }

            @Override public void write(byte[] bytes) throws IOException {
                if (bytes.length > RuntimeCore.MAX_SAVE) throw new RuntimeCore.Fault("VFS_QUOTA");
                writeAtomic(path("saves", programId + ".txt"), output -> output.write(bytes));
                event("saved", session, programId);
            }
        };
    }

    private interface Write { void write(OutputStream output) throws IOException; }

    private static void writeAtomic(File target, Write writer) throws IOException {
        AtomicFile file = new AtomicFile(target);
        FileOutputStream stream = file.startWrite();
        try { writer.write(stream); file.finishWrite(stream); }
        catch (IOException | RuntimeException error) { file.failWrite(stream); throw error; }
    }

    @Override protected void onPause() {
        resetInput();
        if (operationInProgress && stop != null) stop.set(true);
        super.onPause();
    }

    @Override protected void onDestroy() {
        closed = true;
        if (menu!=null) menu.close();
        if (stop != null) stop.set(true);
        super.onDestroy();
    }
}
