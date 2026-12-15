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
    private static final int PICK = 1, RETAIL = 2, PICK_UPDATE = 3, PICK_FOLDER = 4, PICK_CLOUD = 5, PICK_REMOTE_FILE = 6, DRIVES = 7;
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
    private HorizonHome home;
    private final List<GameTitle> games=new ArrayList<>();
    private GameTitle playing, pendingGame;
    private CloudLibrary.Item pendingDownload;
    private final AtomicBoolean cancelTransfer=new AtomicBoolean();
    private byte[] pendingMain;
    private String retailId, retailOutcome, updateFor;
    private long retailStart;
    private boolean retailFailed;
    private volatile int homebrewActions;
    private boolean onHome;
    private int quickLaunch=-1;
    private byte[] originalMenu, bootstrap;
    private boolean inSession, toolsOpen;
    private String lastOutcome = "";
    private int hatDirection;
    private final Map<Integer,Button> controlsByMask=new LinkedHashMap<>();
    private Button leave;
    private float swipeX,swipeY;
    private boolean swiping;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // A launcher intent can be delivered as a second activity when the
        // original task was started from an installer or a debugging tool.
        Intent entry=getIntent();
        if(!isTaskRoot() && Intent.ACTION_MAIN.equals(entry.getAction()) &&
                entry.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish();
            return;
        }
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        if(state!=null) {
            retailId=state.getString("retailId");
            retailStart=state.getLong("retailStart");
            updateFor=state.getString("updateFor");
        }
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
        if(menu!=null) {
            RunReport.boot(this,state==null);
            if(Build.VERSION.SDK_INT>=33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::onBackPressed);
        }
        submit(this::restore);
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private LinearLayout dock() {
        LinearLayout dock = new LinearLayout(this);
        dock.setGravity(android.view.Gravity.CENTER_VERTICAL);
        dock.setPadding(dp(12),dp(7),dp(12),dp(7));
        dock.setBackgroundColor(0xfffafbfc);
        return dock;
    }

    private void buildLibrary() {
        libraryPage = new LinearLayout(this);
        libraryPage.setOrientation(LinearLayout.VERTICAL);
        libraryPage.setBackgroundColor(0xfff5f7f9);
        pages.setBackgroundColor(0xfff5f7f9);
        toolsPage.setBackgroundColor(0xff202633);
        if (Build.VERSION.SDK_INT>=30) {
            android.view.WindowInsetsController c=getWindow().getInsetsController();
            if (c!=null) {
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(android.view.WindowInsets.Type.systemBars());
            }
        }
        home=new HorizonHome(this,new HorizonHome.Actions() {
            public void open(int index) {
                if (operationInProgress) return;
                if(index<=-2) {
                    GameTitle game=games.get(-2-index);
                    openGame(game);
                    return;
                }
                quickLaunch=index;
                lastOutcome="";
                showPage(libraryPage);
                submit(MainActivity.this::developerLibrary);
            }
            public void forget(GameTitle game) { if(!operationInProgress) gameOptions(game); }
            public boolean available() {return !operationInProgress && retailId==null;}
            public void cloud() {
                if(!operationInProgress) startActivityForResult(new Intent(MainActivity.this,NetDiskActivity.class),DRIVES);
            }
            public void folder() { if(!operationInProgress) manageFolder(); }
            public void document() { if (!operationInProgress) pickDocument(); }
            public void report() { RunReport.show(MainActivity.this); }
            public void validate(GameTitle game) { if(available()) checkNvn(game); }
            public void tools() { if (!operationInProgress) { toolsOpen=true; showPage(toolsPage); } }
        });
        pages.addView(home);
        menu = new HbMenuView(this, new HbMenuView.Listener() {
            public void selected(int index) {
                if (index < choices.size()) {
                    selection.setSelection(index);
                    if (quickLaunch>=0) {
                        int requested=quickLaunch;
                        quickLaunch=-1;
                        if(requested==index) menu.action(16);
                        else libraryStatus.setText("未选中目标程序，请重新选择");
                    }
                    if (lastOutcome.isEmpty()) libraryStatus.setText(labels.getItem(index));
                }
            }
            public void launch(int index) {
                if (operationInProgress || toolsOpen || inSession || index >= choices.size()) return;
                selection.setSelection(index);
                getSharedPreferences("menu",MODE_PRIVATE).edit().putString("focus",choices.get(index).id).apply();
                lastOutcome = "";
                String title=labels.getItem(index);
                boolean editor=HbMenuView.EDIZON.equals(choices.get(index).id);
                enterSession(editor ? "EdiZon SE     L  配置      B  返回" :
                    "口袋迷宫".equals(title) ? "口袋迷宫    方向键移动蓝块，抵达金色出口通关。B 返回程序库" : title,editor);
                runSelected();
            }
            public void error(String detail) {
                RunReport.event(MainActivity.this,"hbmenu 运行失败 · "+CoreDiagnosis.category(detail));
                libraryStatus.setText("菜单运行失败 · " + detail);
                showProblem("菜单运行失败",detail);
            }
        });
        libraryPage.addView(menu,new LinearLayout.LayoutParams(-1,0,1));
        libraryStatus = new TextView(this);
        libraryStatus.setSingleLine(true);
        libraryStatus.setText("正在载入程序库…");
        libraryStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        libraryStatus.setTextColor(0xff364650);
        libraryStatus.setTextSize(15);
        LinearLayout bar=dock();
        libraryPage.addView(bar);
        TextView brand=new TextView(this);
        brand.setText("HNR");
        brand.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(.07f);
        brand.setTextColor(0xff007f79);
        brand.setTextSize(18);
        brand.setPadding(dp(8),0,dp(15),0);
        if (getResources().getConfiguration().screenWidthDp>=530) bar.addView(brand);
        bar.addView(libraryStatus,new LinearLayout.LayoutParams(0,-2,1));
        menuButton(bar,"桌面",v -> { if (!operationInProgress) desktop(); });
        menuButton(bar,"导入",v -> { if (!operationInProgress) pickDocument(); });
        menuButton(bar,"工具",v -> { if (!operationInProgress) { menu.cancel(); toolsOpen=true; showPage(toolsPage); } });
        menuButton(bar,"◀",v -> menu.action(1)).setContentDescription("上一项");
        menuButton(bar,"▶",v -> menu.action(2)).setContentDescription("下一项");
        menuButton(bar,"启动",v -> menu.action(16));
        sessionPage = new LinearLayout(this);
        sessionPage.setOrientation(LinearLayout.VERTICAL);
        sessionPage.setFocusableInTouchMode(true);
        sessionTitle = new TextView(this);
        sessionPage.setBackgroundColor(0xfff5f7f9);
        sessionTitle.setTextSize(14);
        sessionTitle.setTextColor(0xff364650);
        sessionTitle.setGravity(android.view.Gravity.CENTER);
        sessionTitle.setSingleLine(true);
        sessionPage.addView(sessionTitle,new LinearLayout.LayoutParams(-1,dp(32)));
        LinearLayout controls=dock();
        sessionPage.addView(controls);
        String[] captions = {"◀","▲","▼","▶","L","R","−","+","X","Y","B","A"};
        int[] masks = {LEFT,UP,DOWN,RIGHT,256,512,2048,1024,64,128,32,16};
        for (int i=0;i<masks.length;i++) {
            int mask=masks[i];
            Button key=menuButton(controls,captions[i],v -> buttonEvents.offer(mask));
            controlsByMask.put(mask,key);
            key.setOnTouchListener((v,event) -> {
                int action=event.getActionMasked();
                if (action==MotionEvent.ACTION_DOWN) {
                    if(getSharedPreferences("desktop",0).getBoolean("haptic",true))
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    touchInput |= mask; key.setPressed(true);
                }
                else if (action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
                    touchInput &= ~mask;
                    key.setPressed(false);
                }
                updateInput();
                return true;
            });
        }
        leave=menuButton(controls,"退出",v -> exitSession());
        display.setOnTouchListener((view,event)->{
            if(playing==null || !GameTitle.BUNDLED.equals(playing.id)) return false;
            switch(event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    swipeX=event.getX();
                    swipeY=event.getY();
                    swiping=true;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    swiping=false;
                    break;
                case MotionEvent.ACTION_UP:
                    float dx=event.getX()-swipeX,dy=event.getY()-swipeY;
                    if(swiping && Math.max(Math.abs(dx),Math.abs(dy))>=dp(22))
                        buttonEvents.offer(Math.abs(dx)>Math.abs(dy)?(dx<0?LEFT:RIGHT):(dy<0?UP:DOWN));
                    swiping=false;
                    break;
            }
            return true;
        });
        pages.addView(libraryPage);
        pages.addView(sessionPage);
        if (Build.VERSION.SDK_INT >= 30) pages.setOnApplyWindowInsetsListener((view,insets) -> {
            android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.displayCutout());
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return android.view.WindowInsets.CONSUMED;
        });
        Button back = new Button(this);
        back.setText("返回 HNR 桌面");
        back.setOnClickListener(v -> { if (!operationInProgress) { toolsOpen=false; desktop(); } });
        toolsColumn.addView(back,0);
        showPage(home);
    }

    private void desktop() {
        menu.cancel();
        quickLaunch=-1;
        lastOutcome="";
        showPage(home);
        home.populate(games);
    }

    private Button menuButton(LinearLayout bar,String text,View.OnClickListener listener) {
        Button b=new Button(this);
        b.setText(text);
        b.setOnClickListener(listener);
        b.setAllCaps(false);
        boolean accent="启动".equals(text) || "A".equals(text);
        b.setTextColor(accent ? 0xffffffff : 0xff233d47);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setTextSize(15);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0,0,0,0);
        b.setStateListAnimator(null);
        android.graphics.drawable.GradientDrawable pill=new android.graphics.drawable.GradientDrawable();
        pill.setCornerRadius(dp(24));
        pill.setColor(accent ? 0xff007f79 : 0xffe9eff2);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x4421cbbf),pill,null));
        int width=text.length()==1 ? 44 : getResources().getConfiguration().screenWidthDp<630 ? 54 : 72;
        boolean session=bar.getParent()==sessionPage && sessionPage!=null;
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(session?0:dp(width),dp(44),session?1:0);
        params.setMargins(dp(3),0,dp(3),0);
        bar.addView(b,params);
        return b;
    }

    private void showPage(View visible) {
        onHome=visible==home;
        for (int i=0;i<pages.getChildCount();i++) {
            View page=pages.getChildAt(i);
            page.setVisibility(page==visible ? View.VISIBLE : View.GONE);
        }
        if (visible==sessionPage) sessionPage.requestFocus();
        else if (visible==libraryPage) menu.requestFocus();
    }

    private void enterSession(String title,boolean extended) {
        inSession=true;
        sessionTitle.setText(title);
        boolean puzzle=playing!=null && GameTitle.BUNDLED.equals(playing.id);
        boolean pong=playing!=null && GameTitle.PONG.equals(playing.id);
        for(Map.Entry<Integer,Button> item:controlsByMask.entrySet()) {
            int mask=item.getKey();
            boolean visible=puzzle ? (mask<=8 || mask==32) :
                pong ? (mask==UP || mask==DOWN || mask==16 || mask==32) : (extended || mask<64);
            item.getValue().setVisibility(visible?View.VISIBLE:View.GONE);
        }
        controlsByMask.get(32).setText(puzzle?"B  新局":pong?"B  重置":"B");
        controlsByMask.get(16).setText(pong?"A  发球":"A");
        leave.setText(puzzle?"保存并退出":"退出");
        if(display.getParent()==toolsColumn) {
            toolsColumn.removeView(display);
            sessionPage.addView(display,1,new LinearLayout.LayoutParams(-1,0,1));
        }
        showPage(sessionPage);
    }

    private void exitSession() {
        if(stop==null) return;
        if(playing!=null && (GameTitle.BUNDLED.equals(playing.id) || GameTitle.PONG.equals(playing.id))) {
            buttonEvents.clear();
            buttonEvents.offer(1024); // let the game write its own state before SelfExit
        } else stop.set(true);
    }

    private void returnToLibrary() {
        if (display.getParent()==sessionPage) {
            sessionPage.removeView(display);
            display.clearFrame();
            toolsColumn.addView(display,toolsColumn.indexOfChild(save),new LinearLayout.LayoutParams(-1,
                (int)(208*getResources().getDisplayMetrics().density)));
        }
        inSession=toolsOpen=false;
        if(playing!=null) {
            int i=games.indexOf(playing);
            if(i<0 && GameFolder.scanned(playing)) {
                for(int k=0;k<games.size();k++) if(playing.source.equals(games.get(k).source)) { i=k; break; }
            }
            playing=null;
            String result=lastOutcome;
            desktop();
            if(i>=0) home.selectGame(i);
            home.cue(HomeFeedback.RETURN);
            if(result.startsWith("无法运行 · ")) showProblem("程序运行失败",result);
            else home.notice(result);
            return;
        }
        showPage(libraryPage);
        refreshLibrary();
    }

    private void refreshLibrary() {
        List<String> titles=new ArrayList<>();
        for (int i=0;i<labels.getCount();i++) titles.add(labels.getItem(i));
        int index=-1;
        String preferred=getSharedPreferences("menu",MODE_PRIVATE).getString("focus",HbMenuView.EDIZON);
        if (!getSharedPreferences("menu",MODE_PRIVATE).contains("edition19") && programs.containsKey(HbMenuView.EDIZON)) {
            preferred=HbMenuView.EDIZON;
            getSharedPreferences("menu",MODE_PRIVATE).edit().putBoolean("edition19",true).putString("focus",preferred).apply();
        }
        for(int i=0;i<choices.size();i++) if(choices.get(i).id.equals(preferred)) { index=i; break; }
        if (quickLaunch>=0) index=quickLaunch;
        menu.catalogue(titles,choices,index,originalMenu,sampleLabels.keySet(),bootstrap);
        libraryStatus.setText(lastOutcome.isEmpty() ? "程序库" : lastOutcome);
    }

    @Override public void onBackPressed() {
        if(menu!=null && !onHome) home.cue(HomeFeedback.BACK);
        if (inSession) { exitSession(); return; }
        if (toolsOpen) { if (!operationInProgress) { toolsOpen=false; desktop(); } return; }
        if (menu!=null && !onHome) { if(!operationInProgress) desktop(); return; }
        if(Build.VERSION.SDK_INT>=33 && menu!=null) finishAfterTransition();
        else super.onBackPressed();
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
            if(retailOutcome!=null) { finishRetail(); return; }
            if (pendingGame!=null) {
                GameTitle game=pendingGame;
                byte[] nso=pendingMain;
                pendingGame=null;
                pendingMain=null;
                play(game,nso);
            } else if (inSession) returnToLibrary();
            else if(onHome) {
                home.populate(games);
                if (!lastOutcome.isEmpty()) home.notice(lastOutcome);
            } else refreshLibrary();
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
        File directory = new File("saves".equals(folder)?Players.home(this,Players.current(this)):getFilesDir(),folder);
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
        if(menu!=null) {
            GameTitle.restore(this,games);
            GameFolder.embeddedCovers(this,games);
            android.net.Uri root=GameFolder.current(this);
            if(root!=null) scanFolder(root,false,0);
        }
        List<String> assets=Arrays.asList(getAssets().list(""));
        if (assets.contains("display-journal.nro")) sampleAssets.add("display-journal.nro");
        if (assets.contains("EdiZon.nro")) sampleAssets.add("EdiZon.nro");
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
                if(menu!=null && sampleLabels.containsKey(program.id)) continue;
                checkCapacity(program);
                register(program);
            } catch (IOException error) { event("fault", "", "CATALOGUE_ENTRY"); }
        }
    }

    // Developer tools are mounted from assets only when requested. Never install them into the user's catalogue.
    private void developerLibrary() throws IOException {
        for (String name : Arrays.asList("EdiZon.nro","pocket-maze.nro","display-journal.nro","horizon-frame.nro",NativeRuntime.GRAPHICS_SAMPLE)) {
            if (programs.size() >= CAPACITY) break;
            try (InputStream input=getAssets().open(name)) {
                CatalogProgram demo=CatalogProgram.load(input);
                if (programs.containsKey(demo.id) || totalImageBytes+demo.imageSize()>BYTE_CAPACITY) continue;
                register(demo);
            }
        }
    }

    private static String sampleName(String name) {
        switch(name) {
            case "EdiZon.nro": return "EdiZon SE";
            case "pocket-maze.nro": return "口袋迷宫";
            case "display-journal.nro": return "显示与存档手记";
            case "native-graphics.nro": return "图形演示";
            case "horizon-frame.nro": return "像素画";
            default: return name;
        }
    }

    private void openCloud() {
        android.net.Uri tree=CloudLibrary.current(this);
        if(tree==null) { cloudOptions(); return; }
        browseCloud(CloudLibrary.folder(tree),"网盘游戏",null);
    }

    private void cloudOptions() {
        boolean connected=CloudLibrary.current(this)!=null;
        android.app.AlertDialog.Builder dialog=new android.app.AlertDialog.Builder(this)
                .setTitle("网盘游戏")
                .setMessage("先在手机上登录网盘，再从系统文件选择器侧栏选择网盘目录。只浏览文件名和大小，点选后才下载到本机游戏目录。\n\n如果网盘只支持选文件，请用“单个文件”。没有出现在系统选择器中的网盘暂不支持。")
                .setPositiveButton(connected?"更换网盘目录":"连接网盘目录",(d,i)->{
                    Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|
                                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                    try { startActivityForResult(intent,PICK_CLOUD); }
                    catch(android.content.ActivityNotFoundException e) { importFailure("没有系统文件选择器"); }
                })
                .setNegativeButton("单个文件",(d,i)->pickDocument(PICK_REMOTE_FILE));
        if(connected) dialog.setNeutralButton("断开网盘",(d,i)->{
            try { CloudLibrary.connect(this,null);home.notice("已断开网盘，保留本机游戏"); }
            catch(IOException | RuntimeException e) { home.notice("无法断开网盘"); }
        });
        dialog.show();
    }

    private void browseCloud(android.net.Uri parent,String title,Runnable back) {
        home.notice("正在读取网盘目录…");
        submit(()->{
            try {
                List<CloudLibrary.Item> items=CloudLibrary.list(this,parent);
                String[] labels=new String[items.size()];
                for(int i=0;i<items.size();i++) labels[i]=items.get(i).label();
                runOnUiThread(()->{
                    if(closed) return;
                    Runnable again=()->browseCloud(parent,title,back);
                    android.app.AlertDialog.Builder panel=new android.app.AlertDialog.Builder(this)
                            .setTitle(title).setNeutralButton("管理", (d,k)->cloudOptions())
                            .setPositiveButton("刷新",(d,k)->again.run())
                            .setNegativeButton(back==null?"关闭":"上一级",(d,k)->{if(back!=null) back.run();});
                    if(items.isEmpty()) panel.setMessage("此目录没有 XCI、NSP 或 NSZ 游戏。");
                    else panel.setItems(labels,(d,k)->{
                        CloudLibrary.Item selected=items.get(k);
                        if(selected.directory) browseCloud(selected.uri,selected.name,again);
                        else confirmDownload(selected);
                    });
                    if(back!=null) panel.setOnCancelListener(d->back.run());
                    panel.show();
                });
            } catch(IOException | RuntimeException error) {
                RunReport.event(this,"网盘目录暂不可用 · "+error.getClass().getSimpleName());
                runOnUiThread(()->{
                    if(closed) return;
                    android.widget.Button copy=new android.widget.Button(this);
                    copy.setText("复制本次报告");
                    copy.setOnClickListener(v->RunReport.copyCurrent(this,v));
                    new android.app.AlertDialog.Builder(this,gameTheme()).setTitle("网盘目录暂不可用")
                        .setMessage("可能正在同步，请检查网盘登录状态、网络及目录权限。").setView(copy)
                        .setNeutralButton("管理",(d,k)->cloudOptions())
                        .setPositiveButton("重试",(d,k)->browseCloud(parent,title,back)).setNegativeButton("关闭",null).show();
                });
            }
        });
    }

    private void confirmDownload(CloudLibrary.Item game) {
        android.net.Uri target=GameFolder.current(this);
        if(target==null || !GameFolder.writable(this,target)) {
            new android.app.AlertDialog.Builder(this).setTitle("设置本机游戏目录")
                    .setMessage("请选择允许写入的本机文件夹，随后确认下载此游戏。")
                    .setNegativeButton("取消",null).setPositiveButton("选择目录",(d,i)->{ pendingDownload=game; chooseFolder(); }).show();
            return;
        }
        new android.app.AlertDialog.Builder(this).setTitle("下载到游戏目录")
                .setMessage(game.label()+"\n\n"+android.provider.DocumentsContract.getTreeDocumentId(target)+
                    "\n\n下载时请保持 HNR 在前台。已有同名文件会保留。")
                .setNegativeButton("取消",null).setPositiveButton("下载",(d,i)->downloadGame(game,target)).show();
    }

    private void downloadGame(CloudLibrary.Item game,android.net.Uri target) {
        cancelTransfer.set(false);
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setPadding(dp(24),dp(8),dp(24),dp(8));
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle(game.name)
                .setMessage("正在连接网盘…").setView(bar).setCancelable(false).setNegativeButton("取消下载",null).show();
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dialog.getButton(-2).setOnClickListener(v->{
            cancelTransfer.set(true);
            v.setEnabled(false);
            dialog.setMessage("正在取消，等待网盘响应…");
        });
        RunReport.event(this,"开始网盘下载");
        submit(()->{
            String problem=null;
            try {
                long bytes=CloudLibrary.download(this,game,target,cancelTransfer,(written,total)->runOnUiThread(()->{
                    if(closed || cancelTransfer.get() || !dialog.isShowing()) return;
                    String status=CloudLibrary.size(written);
                    if(total>0) {
                        int percent=(int)(100.0*written/total);
                        bar.setIndeterminate(false);
                        bar.setProgress(percent);
                        status+=" / "+CloudLibrary.size(total)+"     "+percent+"%";
                    }
                    dialog.setMessage(status);
                }));
                RunReport.event(this,"网盘文件写入完成 · "+bytes+" 字节");
                scanFolder(target,true,0);
            } catch(CloudLibrary.Problem e) { problem=e.getMessage(); }
            catch(IOException | RuntimeException e) {
                problem=cancelTransfer.get()?"已取消下载":"网盘下载未完成，请检查连接、授权和本机剩余空间";
            }
            String message=problem;
            if(message!=null) RunReport.event(this,"网盘 · "+message);
            runOnUiThread(()->{
                if(closed) return;
                dialog.dismiss();
                if(message!=null && !cancelTransfer.get()) showProblem("网盘下载未完成",message);
                else if(message!=null) lastOutcome=message;
                else lastOutcome="已下载 · "+lastOutcome;
                home.cue(message==null?HomeFeedback.OK:cancelTransfer.get()?HomeFeedback.BACK:HomeFeedback.ERROR);
            });
        });
    }

    private void gameOptions(GameTitle game) {
        android.content.SharedPreferences hidden=getSharedPreferences("home-hidden",0);
        boolean off=hidden.getBoolean(game.id,false);
        List<String> items=new ArrayList<>();
        items.add(off?"放回桌面":"从桌面移除");
        boolean linked=game.source!=null && RetailLibrary.update(this,game)!=null;
        if(game.source!=null) items.add(linked?"游戏更新  ·  已关联":"游戏更新");
        if(LibraryCheck.supports(game)) items.add("完整性校验与修复");
        items.add("卸载软件");
        new android.app.AlertDialog.Builder(this,gameTheme()).setTitle(LibraryCheck.supports(game)?LibraryCheck.file(game):game.displayName())
                .setItems(items.toArray(new String[0]),(d,i)->{
            if(i==0) {
                if(off) hidden.edit().remove(game.id).apply();
                else hidden.edit().putBoolean(game.id,true).apply();
                desktop();
                if(off) home.selectGame(games.indexOf(game));
                else home.notice("已移除，可在全部软件中长按放回桌面");
            } else if(i==items.size()-1) confirmUninstall(game);
            else if(i==2) checkMenu(game);
            else if(!linked) chooseUpdate(game);
            else new android.app.AlertDialog.Builder(this,gameTheme()).setTitle("游戏更新")
                    .setMessage("每次启动时读取已选择的更新包。取消关联会保留更新文件和存档。旧版本游戏可能无法读取新版本的存档。")
                    .setPositiveButton("更换更新包",(panel,button)->chooseUpdate(game))
                    .setNeutralButton("取消关联",(panel,button)->linkUpdate(game,null))
                    .setNegativeButton("返回",null).show();
        }).setNegativeButton("取消",null).show();
    }

    private final AtomicBoolean cancelCheck=new AtomicBoolean();
    private void checkMenu(GameTitle game) {
        String status=LibraryCheck.status(this,game);
        String previous=status.isEmpty()?"":status.startsWith("+")?"上次内容校验通过。\n":"上次内容校验失败。\n";
        new android.app.AlertDialog.Builder(this,gameTheme()).setTitle(LibraryCheck.file(game))
                .setMessage(previous+"逐个核对 NCA 内容。修复时另选同版本副本，生成并复核新文件，原件和存档保持不变。")
                .setPositiveButton("开始校验",(d,i)->runCheck(game,null))
                .setNeutralButton("用副本修复",(d,i)->chooseDonor(game))
                .setNegativeButton("返回",null).show();
    }

    private void chooseDonor(GameTitle game) {
        List<GameTitle> library=new ArrayList<>(games);
        submit(()->{
            try {
                List<GameTitle> options=LibraryCheck.matches(this,game,library);
                runOnUiThread(()->{if(!closed) showDonors(game,options);});
            } catch(IOException | RuntimeException e) {
                RunReport.event(this,"副本筛选失败 · "+e.getClass().getSimpleName());
                runOnUiThread(()->showProblem("无法比对副本","请检查游戏目录权限和文件头，重新校验后再试。"));
            }
        });
    }

    private void showDonors(GameTitle game,List<GameTitle> options) {
        if(options.isEmpty()) {
            showProblem("需要另一份副本","请先将同版本、同格式副本放入游戏目录并刷新，或从桌面导入。");
            return;
        }
        options.sort(Comparator.comparing(g->!g.displayName().equals(game.displayName())));
        String[] names=new String[options.size()];
        for(int i=0;i<names.length;i++) names[i]=LibraryCheck.file(options.get(i));
        new android.app.AlertDialog.Builder(this,gameTheme()).setTitle("选择同版本副本 · 另存为新文件")
            .setItems(names,(d,i)->runCheck(game,options.get(i))).setNegativeButton("返回",null).show();
    }

    private void runCheck(GameTitle game,GameTitle donor) {
        if(operationInProgress || retailId!=null) return;
        cancelCheck.set(false);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this,gameTheme())
            .setTitle(donor==null?"完整性校验":"校验与修复").setMessage("正在核对文件目录…")
            .setCancelable(false).setNegativeButton("取消",null).show();
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dialog.getButton(-2).setOnClickListener(v->{
            cancelCheck.set(true);
            v.setEnabled(false);
            dialog.setMessage("正在取消…");
        });
        submit(()->{
            final long[] last={0};
            LibraryCheck result=null;
            String message=null;
            try {
                result=new LibraryCheck(this,game,donor,(stage,done,total)->{
                    if(cancelCheck.get()) throw new InterruptedIOException();
                    long now=android.os.SystemClock.elapsedRealtime();
                    if(done==0 || now-last[0]>=350) {
                        if(done==0) RunReport.event(this,"文件检查 · "+stage);
                        last[0]=now;
                        String label=stage+"    "+(int)(100d*done/total)+"%\n"+CloudLibrary.size(done)+"  /  "+CloudLibrary.size(total);
                        runOnUiThread(()->{if(dialog.isShowing() && !cancelCheck.get()) dialog.setMessage(label);});
                    }
                });
                if(result.saved!=null && GameFolder.scanned(result.saved))
                    scanFolder(GameFolder.current(this),false,0);
            } catch(PackageCheck.Problem e) { message=e.getMessage(); }
            catch(IOException | RuntimeException e) {
                message=cancelCheck.get()?"已取消检查":"文件或目录不可用，请核对文件结构、授权和剩余空间";
                RunReport.event(this,"文件检查结束 · "+e.getClass().getSimpleName());
            }
            final LibraryCheck checked=result;
            final String failure=message;
            runOnUiThread(()->{
                if(closed) return;
                dialog.dismiss();
                if(failure!=null) {
                    RunReport.event(this,"文件检查 · "+failure);
                    if(cancelCheck.get()) lastOutcome=failure;
                    else showProblem("检查未完成",failure);
                    return;
                }
                GameTitle target=checked.saved==null?game:games.stream()
                    .filter(g->g.id.equals(checked.saved.id)).findFirst().orElse(checked.saved);
                boolean ok=checked.saved!=null || checked.pkg.bad.isEmpty();
                if(checked.saved!=null && games.stream().noneMatch(g->g.id.equals(target.id))) games.add(0,target);
                String detail=checked.saved!=null?"已另存并复核 "+checked.pkg.parts.size()+" 个 NCA。\n"+LibraryCheck.file(target):checked.summary;
                android.app.AlertDialog.Builder done=new android.app.AlertDialog.Builder(this,gameTheme())
                    .setTitle(ok?checked.saved==null?"内容校验通过":"修复完成":"检测到损坏")
                    .setMessage(detail).setNegativeButton("返回桌面",null);
                if(ok) done.setPositiveButton("启动游戏",(d,i)->openGame(target));
                else done.setPositiveButton("用副本修复",(d,i)->chooseDonor(game));
                done.show();
            });
        });
    }

    private void openGame(GameTitle game) {
        if(operationInProgress || retailId!=null) return;
        if(GameFolder.scanned(game) || RetailLibrary.media(game)) openFolderGame(game);
        else play(game,null);
    }

    private void chooseUpdate(GameTitle game) {
        updateFor=game.id;
        pickDocument(PICK_UPDATE);
    }

    private void linkUpdate(GameTitle game,android.net.Uri file) {
        try {
            RetailLibrary.setUpdate(this,game,file);
            home.notice(file==null?"已取消关联，下次启动使用本体":"已关联更新包，启动时检查是否匹配");
        } catch(IOException ex) { showProblem("游戏更新",ex.getMessage()); }
    }
    private void showProblem(String title,String message) {
        if(closed || isFinishing() || isDestroyed()) return;
        RunReport.showCopyable(this,new android.app.AlertDialog.Builder(this,gameTheme())
            .setTitle(title).setMessage(message).setPositiveButton("知道了",null));
    }

    private void checkNvn(GameTitle game) {
        android.app.AlertDialog progress=new android.app.AlertDialog.Builder(this,gameTheme())
                .setTitle("HNR NVN → Vulkan").setMessage("正在分块读取并验证游戏程序…")
                .setCancelable(false).show();
        submit(()->{
            String text;
            try(android.content.res.AssetFileDescriptor asset=getContentResolver().openAssetFileDescriptor(game.source,"r")) {
                if(asset==null || asset.getStartOffset()!=0 || asset.getLength()<=0 ||
                        asset.getParcelFileDescriptor().getStatSize()!=asset.getLength()) {
                    text="需要可随机读取的本机完整 XCI 或 NSP 文件";
                } else try(FileInputStream in=new FileInputStream(asset.getFileDescriptor())) {
                    text=RetailContent.checkNvn(this,in,"XCI".equals(game.format));
                }
            } catch(IOException | RuntimeException error) {
                text="无法读取本机游戏文件，请检查目录授权";
            }
            String result=text;
            RunReport.event(this,"HNR NVN → Vulkan · 独立验证，非游戏首帧 · "+result);
            runOnUiThread(()->{
                if(closed || isFinishing()) return;
                progress.dismiss();
                RunReport.showCopyable(this,new android.app.AlertDialog.Builder(this,gameTheme()).setTitle("HNR NVN → Vulkan")
                        .setMessage(result+"\n\n仅检查原程序的部分图形调用。使用测试参数，不启动完整游戏，不读写存档。")
                        .setPositiveButton("返回桌面",null));
            });
        });
    }
    private int gameTheme() {
        return getSharedPreferences("desktop",0).getBoolean("dark",false)?
                android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert;
    }
    private void confirmUninstall(GameTitle game) {
        boolean owned=RetailLibrary.media(game) && game.source.getPathSegments().contains("downloads");
        String scope=owned?"将删除 HNR 下载的本机游戏文件和运行缓存。网盘原文件不受影响。":
                game.source==null?"将删除 HNR 内安装的游戏副本。":
                GameFolder.scanned(game)?"将清除运行缓存，并在目录扫描中忽略此游戏。保留目录中的原文件。":
                "将移除游戏库条目并清除运行缓存。保留外部原文件。";
        new android.app.AlertDialog.Builder(this,gameTheme()).setTitle("卸载 "+game.title+"？")
                .setMessage(scope+"\n\n此操作影响所有用户，保留每位用户的存档。")
                .setNegativeButton("取消",null).setPositiveButton("卸载",(d,i)->submit(()->{
            try {
                if(game.source==null) {
                    java.nio.file.Files.deleteIfExists(path("games",game.id+".nso").toPath());
                    getSharedPreferences("game-library",0).edit().remove(game.id).apply();
                } else {
                    if(owned) {
                        try(android.database.Cursor row=getContentResolver().query(game.source,
                                new String[]{"owner_package_name"},null,null,null)) {
                            if(row==null || !row.moveToFirst() || !getPackageName().equals(row.getString(0)))
                                throw new IOException("Not an app download");
                        }
                        if(getContentResolver().delete(game.source,null,null)!=1) throw new IOException("Cannot delete");
                    }
                    if(GameFolder.scanned(game)) {
                        RetailContent.discard(this,game.id);
                        getSharedPreferences("excluded-games",0).edit().putBoolean(game.id,true).apply();
                    } else RetailLibrary.forget(this,game);
                }
                if(game.source!=null) RetailLibrary.setUpdate(this,game,null);
                getSharedPreferences("home-hidden",0).edit().remove(game.id).apply();
                runOnUiThread(()->{games.remove(game);lastOutcome="已卸载，存档已保留";});
            } catch(IOException | RuntimeException e) {
                RunReport.event(this,"卸载失败 · "+e.getClass().getSimpleName());
                runOnUiThread(()->showProblem("未能完成卸载","请检查游戏文件和访问权限"));
            }
        })).show();
    }
    private void manageFolder() {
        android.net.Uri root=GameFolder.current(this);
        if(root==null) { chooseFolder(); return; }
        android.content.SharedPreferences excluded=getSharedPreferences("excluded-games",0);
        if(!excluded.getAll().isEmpty()) {
            new android.app.AlertDialog.Builder(this,gameTheme()).setTitle("游戏目录")
                .setItems(new String[]{"重新添加已忽略的目录游戏","管理当前目录"},(d,i)->{
                    if(i==0) {excluded.edit().clear().apply();refreshFolder(root);}
                    else folderDetails(root);
                }).setNegativeButton("取消",null).show();
        } else folderDetails(root);
    }
    private void folderDetails(android.net.Uri root) {
        String path=android.provider.DocumentsContract.getTreeDocumentId(root);
        new android.app.AlertDialog.Builder(this).setTitle("游戏目录")
            .setMessage(path+"\n\n启动时扫描子目录中的 XCI、NSP 和 NSZ。同名 JPG、PNG 或 WebP 图片会用作封面。断开会保留文件和存档。")
            .setPositiveButton("刷新",(d,i)->refreshFolder(root))
            .setNegativeButton("更换目录",(d,i)->chooseFolder())
            .setNeutralButton("断开",(d,i)->refreshFolder(null)).show();
    }

    private void chooseFolder() {
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try { startActivityForResult(pick,PICK_FOLDER); }
        catch(android.content.ActivityNotFoundException e) { importFailure("系统没有可用的文件夹选择器"); }
    }

    private void refreshFolder(android.net.Uri root) {
        home.notice(root==null?"正在断开目录…":"正在扫描游戏目录…");
        submit(()->scanFolder(root,true,0));
    }

    private boolean scanFolder(android.net.Uri root,boolean manual,int grants) {
        try {
            GameFolder result=GameFolder.scan(this,root,games,grants);
            String summary=root==null?"已断开游戏目录":result.summary();
            RunReport.event(this,summary);
            runOnUiThread(()->{
                if(closed) return;
                games.removeIf(GameFolder::scanned);
                games.addAll(0,result.found);
                if(manual || result.skipped>0 || result.invalidCovers>0 || result.limited) lastOutcome=summary;
            });
            return true;
        } catch(IOException | RuntimeException e) {
            RunReport.event(this,"游戏目录读取失败 · "+e.getClass().getSimpleName());
            runOnUiThread(()->{
                lastOutcome="目录不可用，请在游戏目录中重新选择本机文件夹";
                if(manual) showProblem("游戏目录读取失败",lastOutcome);
            });
            return false;
        }
    }

    // Small homebrew packages can run straight from the tree too. Inspect
    // only these at launch, never copy their executable into the library.
    private void openFolderGame(GameTitle source) {
        if("NSZ".equals(source.format)) { launchRetail(source); return; }
        submit(()->{
            try(android.content.res.AssetFileDescriptor file=getContentResolver().openAssetFileDescriptor(source.source,"r")) {
                if(file==null) throw new IOException("Missing document");
                long size=file.getLength();
                if(size<0 || size>HorizonPackage.MAX_EXEFS) throw new HorizonPackage.FullPackage("完整游戏镜像");
                try(InputStream input=file.createInputStream()) {
                    byte[] main=HorizonPackage.document(input,size,"XCI".equals(source.format));
                    GameTitle game=new GameTitle(RuntimeCore.imageId(main),source.title,source.format,source.source);
                    runOnUiThread(()->{pendingGame=game;pendingMain=main;});
                }
            } catch(HorizonPackage.FullPackage full) {
                runOnUiThread(()->pendingGame=source);
            } catch(IOException | SecurityException error) {
                RunReport.event(this,"目录游戏读取失败 · "+error.getClass().getSimpleName());
                runOnUiThread(()->showProblem("无法读取目录游戏","请刷新目录并检查文件完整性"));
            }
        });
    }

    private void pickDocument() { pickDocument(PICK); }

    private void pickDocument(int request) {
        graphicsPreview = false;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, request); }
        catch (android.content.ActivityNotFoundException error) { importFailure("系统没有可用的文件选择器"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request==DRIVES) {
            if(result!=RESULT_OK || data==null) return;
            if(data.getBooleanExtra("legacy",false)) { openCloud(); return; }
            if(data.getBooleanExtra("tree",false)) { refreshFolder(GameFolder.current(this)); return; }
            home.notice("正在读取下载的游戏…");
            submit(()->{
                List<GameTitle> saved=new ArrayList<>();
                RetailLibrary.restore(this,saved);
                saved.removeIf(g->!RetailLibrary.media(g) || games.stream().anyMatch(old->g.id.equals(old.id)));
                GameFolder.embeddedCovers(this,saved);
                runOnUiThread(()->{
                    if(closed) return;
                    games.addAll(0,saved);
                    if(!saved.isEmpty()) home.post(()->{ if(!closed) home.select(0); });
                    lastOutcome=saved.isEmpty()?"下载完成 · 更新包保存在指定目录":"已下载到游戏目录并加入桌面";
                    home.cue(HomeFeedback.OK);
                });
            });
            return;
        }
        if(request==PICK_CLOUD || request==PICK_REMOTE_FILE) {
            if(result!=RESULT_OK || data==null || data.getData()==null) return;
            android.net.Uri uri=data.getData();
            if(request==PICK_REMOTE_FILE) {
                confirmDownload(new CloudLibrary.Item(uri,documentName(uri),-1,false));
            } else {
                if(uri.equals(GameFolder.current(this))) { importFailure("网盘来源和本机游戏目录应分开选择"); return; }
                try { CloudLibrary.connect(this,uri); openCloud(); }
                catch(IOException | RuntimeException e) { importFailure("无法保留网盘目录访问权限，可尝试选择单个文件"); }
            }
            return;
        }
        if(request==PICK_FOLDER) {
            CloudLibrary.Item selected=pendingDownload;
            pendingDownload=null;
            if(result==RESULT_OK && data!=null && data.getData()!=null) {
                if(data.getData().equals(CloudLibrary.current(this))) { importFailure("请另选本机目录作为下载位置"); return; }
                home.notice("正在扫描游戏目录…");
                submit(()->{
                    if(scanFolder(data.getData(),true,data.getFlags()) && selected!=null) runOnUiThread(()->{
                        if(closed) return;
                        if(GameFolder.writable(this,data.getData())) confirmDownload(selected);
                        else lastOutcome="目录只允许读取，请更换可写的本机目录";
                    });
                });
            }
            return;
        }
        if(request==PICK_UPDATE) {
            String base=updateFor;
            updateFor=null;
            if(result!=RESULT_OK || data==null || data.getData()==null) return;
            for(GameTitle game:games) {
                if(game.id.equals(base) && game.source!=null) {
                    linkUpdate(game,data.getData());
                    return;
                }
            }
            importFailure("未找到要更新的游戏，请重新选择");
            return;
        }
        if(request==RETAIL && menu!=null) {
            boolean returned=result==RESULT_OK && data!=null && data.getStringExtra("outcome")!=null;
            retailOutcome=returned ? data.getStringExtra("outcome") : "游戏进程异常中止";
            boolean frame=returned && data.getBooleanExtra("frame",false);
            boolean cleanExit=frame && data.getBooleanExtra("cleanExit",false);
            boolean cancelled=returned && "已取消载入".equals(retailOutcome);
            retailFailed=!cleanExit && !cancelled;
            if(cancelled) RunReport.cancelled(this);
            else {
                if(!cleanExit && returned) RunReport.event(this,"会话结果 · "+CoreDiagnosis.category(retailOutcome));
                RunReport.returned(this,cleanExit,frame,!returned,retailStart);
            }
            home.cue(cleanExit?HomeFeedback.RETURN:cancelled?HomeFeedback.BACK:HomeFeedback.ERROR);
            appendLog(eventLine(cleanExit?"exited":cancelled?"stopped":"fault","","retail · "+retailOutcome));
            if(!operationInProgress) finishRetail();
            return;
        }
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        boolean keep=(data.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)!=0;
        submit(()->importDocument(uri,keep));
    }

    private String documentName(android.net.Uri uri) {
        try(android.database.Cursor names=getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(names!=null && names.moveToFirst() && !names.isNull(0)) {
                String value=names.getString(0).trim();
                if(!value.isEmpty()) return value;
            }
        } catch(IllegalArgumentException | UnsupportedOperationException e) {
            android.util.Log.i("HNR","Provider does not expose a display name");
        }
        String segment=uri.getLastPathSegment();
        return segment==null ? "" : segment.substring(segment.lastIndexOf('/')+1).trim();
    }

    private void importDocument(android.net.Uri uri,boolean keep) throws IOException {
        if(menu==null) {
            try(InputStream input=getContentResolver().openInputStream(uri)) {
                if(input==null) throw new IOException("document");
                importProgram(input,documentName(uri));
            }
            return;
        }
        String kind="文件";
        runOnUiThread(()->home.notice("正在识别文件…"));
        try(android.content.res.AssetFileDescriptor file=getContentResolver().openAssetFileDescriptor(uri,"r")) {
            if(file==null) throw new IOException("无法读取文件");
            String filename=documentName(uri);
            String name=filename.toLowerCase(Locale.ROOT);
            long length=file.getLength();
            String size=length<0?"长度未知":length+" 字节";
            try(PushbackInputStream input=new PushbackInputStream(file.createInputStream(),HorizonPackage.PREFIX)) {
                RunReport.event(this,"打开文档 · "+size);
                kind=HorizonPackage.identify(input,name);
                boolean game=kind.equals("XCI") || kind.equals("NSP");
                if(game) {
                    InputStream source=input;
                    if(kind.equals("NSP")) {
                        HorizonPackage.Pfs pfs=new HorizonPackage.Pfs(input,length);
                        RunReport.event(this,pfs.summary());
                        if(pfs.updateOnly) throw new IOException("只检测到更新票据。请先导入游戏本体，再长按封面点“游戏更新”，选择这个文件。");
                        kind=pfs.format();
                        source=pfs.replay(input);
                    }
                    String reported=name.endsWith(".nsz")?"NSZ":name.endsWith(".nsp")?"NSP":
                            name.endsWith(".xci")?"XCI":name.endsWith(".xcz")?"XCZ":"其他或无后缀";
                    RunReport.event(this,"选择器后缀 "+reported+" · 实际内容 "+kind);
                    importGame(source,length,uri,HorizonPackage.gameName(filename,kind),kind,keep);
                } else if(kind.equals("ZIP")) {
                    runOnUiThread(()->home.notice("正在读取本机固件…"));
                    int count=RetailFirmware.install(RetailContent.system(this),input,
                        percent->runOnUiThread(()->home.notice("正在校验固件   "+percent+"%")));
                    runOnUiThread(()->{
                        toolsOpen=false;
                        desktop();
                        lastOutcome="已安装本机固件，共 "+count+" 个 NCA";
                        RunReport.event(this,"固件安装完成 · NCA "+count);
                    });
                } else if(kind.equals("KEYS")) {
                    RetailKeys.install(RetailContent.system(this),name,input);
                    if(name.equals(RetailKeys.PROD)) GameFolder.embeddedCovers(this,games);
                    RunReport.event(this,name.equals(RetailKeys.PROD)?"本机配置格式通过 · 尚未验证游戏匹配":"标题配置已导入");
                    runOnUiThread(()->{
                        toolsOpen=false;
                        desktop();
                        lastOutcome=name.equals(RetailKeys.PROD)
                                ? "NCA 头密钥格式已检查，实际匹配性将在启动时验证"
                                : "已保存本机标题配置";
                    });
                } else {
                    if(length>RuntimeCore.MAX_IMAGE) throw new IOException("NRO 超过 16 MiB，当前自制程序运行器无法载入");
                    importProgram(input,filename);
                }
            }
        } catch(RuntimeCore.Fault e) {
            importFailure("SIZE".equals(e.getMessage()) ? "NRO 文件大小异常，请检查文件是否完整且不超过 16 MiB" :
                    "LIBRARY_FULL".equals(e.getMessage()) ? "自制程序库已满" : "自制程序载入失败 · "+e.getMessage());
        } catch(RetailFirmware.Invalid | RetailKeys.Invalid e) {
            importFailure(e.getMessage());
        } catch(SecurityException | FileNotFoundException e) {
            importFailure("无法读取文件，请从本机存储重新选择并授予读取权限");
        } catch(IOException e) {
            if(e instanceof EOFException) importFailure(kind+" 文件已截断");
            else if("ZIP".equals(kind)) importFailure("固件安装失败，请检查固件 ZIP 和剩余空间");
            else if("KEYS".equals(kind)) importFailure("无法保存本机运行资料，请检查所选文件");
            else importFailure(e.getMessage()==null?"文件读取失败":e.getMessage());
        }
    }

    private void importGame(InputStream source,long length,android.net.Uri uri,String filename,
                            String format,boolean keep) throws IOException {
        byte[] main;
        try {
            if("NSZ".equals(format)) throw new HorizonPackage.FullPackage("包含 NCZ 的完整游戏");
            main=HorizonPackage.document(source,length,"XCI".equals(format));
        } catch(HorizonPackage.FullPackage full) {
            GameTitle game=RetailLibrary.remember(this,uri,filename,games,keep);
            getSharedPreferences("home-hidden",0).edit().remove(game.id).apply();
            GameFolder.embeddedCovers(this,Collections.singletonList(game));
            RunReport.event(this,"进入完整游戏加载器 · "+game.format);
            runOnUiThread(()->{
                if(closed) return;
                games.removeIf(g->g.id.equals(game.id) || (GameFolder.scanned(g) &&
                        GameFolder.identity(this,g.source).equals(GameFolder.identity(this,uri))));
                games.add(0,game);
                if(!keep) Toast.makeText(this,"提供方只允许本次打开，重启后需重新选择",Toast.LENGTH_LONG).show();
                toolsOpen=false;
                pendingGame=game;
            });
            return;
        }
        if(HorizonPackage.isLoader(main)) {
            byte[] loaded=HorizonPackage.loader(main);
            runOnUiThread(()->{
                bootstrap=loaded;
                toolsOpen=false;
                lastOutcome="已载入 nx-hbloader 2.4.5";
                showPage(libraryPage);
            });
        } else {
            GameTitle item=GameTitle.imported(filename,main);
            runOnUiThread(()->{
                toolsOpen=false;
                pendingGame=item;
                pendingMain=main;
            });
        }
    }

    private void importProgram(InputStream input,String filename) throws IOException {
        CatalogProgram item=CatalogProgram.load(input);
        if(!filename.isEmpty()) getSharedPreferences("titles",MODE_PRIVATE)
            .edit().putString(item.id,filename).apply();
        if(menu!=null && HbMenuView.ORIGINAL.equals(item.id)) {
            originalMenu=item.menuImage();
            runOnUiThread(()->{
                toolsOpen=false;
                lastOutcome="已载入原版 hbmenu 3.6.1";
                showPage(libraryPage);
            });
        } else {
            install(item);
            if(menu!=null) runOnUiThread(()->{
                toolsOpen=false;
                lastOutcome="已加入程序库";
                getSharedPreferences("menu",MODE_PRIVATE).edit().putString("focus",item.id).apply();
                showPage(libraryPage);
            });
        }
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

    private void importFailure(String message) {
        RunReport.event(this,"导入失败 · "+CoreDiagnosis.category(message));
        runOnUiThread(()->{
            if(closed) return;
            lastOutcome=message;
            home.cue(HomeFeedback.ERROR);
            showProblem("无法导入",message);
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("retailId",retailId);
        state.putLong("retailStart",retailStart);
        state.putString("updateFor",updateFor);
        super.onSaveInstanceState(state);
    }

    private void launchRetail(GameTitle game) {
        if(retailId!=null) return;
        if(!LibraryCheck.supports(game) || !LibraryCheck.failed(this,game)) { startRetail(game); return; }
        List<GameTitle> library=new ArrayList<>(games);
        submit(()->{
            String status=LibraryCheck.status(this,game);
            if(!status.startsWith("-")) {
                runOnUiThread(()->{ if(!closed) startRetail(game); });
                return;
            }
            GameTitle match=null;
            for(GameTitle g:library) if(g.source!=null && g.format.equals(game.format) && !g.id.equals(game.id)
                    && ("+"+status.substring(1)).equals(LibraryCheck.status(this,g))) {
                match=g;
                break;
            }
            GameTitle copy=match;
            runOnUiThread(()->{
                if(closed) return;
                android.app.AlertDialog.Builder problem=new android.app.AlertDialog.Builder(this,gameTheme())
                    .setTitle("这份游戏未通过校验").setMessage(LibraryCheck.file(game))
                    .setNegativeButton("返回",null).setNeutralButton("校验与修复",(d,i)->checkMenu(game));
                if(copy!=null) {
                    problem.setMessage("可使用已校验的同版本副本，按该副本的更新设置启动。\n"+LibraryCheck.file(copy));
                    problem.setPositiveButton("启动副本",(d,i)->openGame(copy));
                }
                problem.show();
            });
        });
    }

    private void startRetail(GameTitle game) {
        int mode=game.source==null?0:PhoneRuntime.mode(this);
        android.net.Uri update=game.source==null?null:RetailLibrary.update(this,game);
        if(retailId!=null) return;
        retailFailed=false;
        retailId=game.id;
        retailStart=System.currentTimeMillis();
        RunReport.launch(this,GameFolder.scanned(game)?"目录 "+game.format:game.source==null?"原生桌面 qlaunch 23.5.0":"完整 "+game.format,update!=null);
        Intent request=new Intent(this,RetailActivity.class).setData(game.source)
                .putExtra("format",game.format).putExtra("title",game.displayName())
                .putExtra("graphics",mode)
                .putExtra("smooth",mode==PhoneRuntime.MODE && PhoneRuntime.smooth(this))
                .putExtra("rumble",getSharedPreferences("desktop",0).getBoolean("rumble",true))
                .putExtra("haptic",getSharedPreferences("desktop",0).getBoolean("haptic",true));
        request.putExtra("player",Players.current(this));
        request.putExtra("padSize",getSharedPreferences("desktop",0).getInt("padSize",1));
        request.putExtra("padOpacity",getSharedPreferences("desktop",0).getInt("padOpacity",1));
        request.putExtra("dark",getSharedPreferences("desktop",0).getBoolean("dark",false));
        if(game.cover!=null) {
            java.io.ByteArrayOutputStream thumbnail=new java.io.ByteArrayOutputStream();
            android.graphics.Bitmap.createScaledBitmap(game.cover,240,240,true)
                    .compress(android.graphics.Bitmap.CompressFormat.JPEG,90,thumbnail);
            request.putExtra("cover",thumbnail.toByteArray());
        }
        if(update!=null) request.putExtra("update",update.toString());
        try {
            startActivityForResult(request,RETAIL);
            overridePendingTransition(android.R.anim.fade_in,android.R.anim.fade_out);
        } catch(android.content.ActivityNotFoundException | SecurityException error) {
            retailFailed=true;
            retailOutcome="系统拒绝启动游戏进程，请重新选择游戏文件";
            RunReport.event(this,"系统拒绝启动游戏进程");
            RunReport.returned(this,false,false,false,retailStart);
            finishRetail();
        }
    }

    private void finishRetail() {
        desktop();
        for(int i=0;i<games.size();i++)
            if(games.get(i).id.equals(retailId)) { home.selectGame(i); break; }
        if("qlaunch".equals(retailId)) retailOutcome="qlaunch  ·  "+retailOutcome;
        lastOutcome=retailOutcome;
        GameTitle item=games.stream().filter(g->g.id.equals(retailId)).findFirst().orElse(null);
        if(retailFailed && item!=null && LibraryCheck.supports(item) && retailOutcome!=null && retailOutcome.contains("0x0023F802"))
            RunReport.showCopyable(this,new android.app.AlertDialog.Builder(this,gameTheme())
                .setTitle("游戏内容读取失败").setMessage(retailOutcome)
                .setNegativeButton("返回",null).setPositiveButton("校验本体",(d,i)->checkMenu(item)));
        else if(retailFailed) showProblem("游戏运行异常",retailOutcome);
        else home.notice(retailOutcome);
        retailFailed=false;
        retailOutcome=retailId=null;
    }

    private byte[] readMain(GameTitle game) throws IOException {
        try(InputStream in=new AtomicFile(path("games",game.id+".nso")).openRead()) {
            return RuntimeCore.readImage(in);
        }
    }

    private void remember(GameTitle game,byte[] main) throws IOException {
        if(GameFolder.individual(games)>=CAPACITY && games.stream().noneMatch(g -> g.id.equals(game.id)))
            throw new IOException("游戏库已满");
        writeAtomic(path("games",game.id+".nso"),out->out.write(main));
        getSharedPreferences("home-hidden",0).edit().remove(game.id).apply();
        if(!getSharedPreferences("game-library",MODE_PRIVATE).edit()
                .putString(game.id,game.format+game.title).commit()) throw new IOException("无法保存游戏标题");
        runOnUiThread(()->{
            games.removeIf(g->g.id.equals(game.id));
            games.add(0,game);
        });
    }

    private void play(GameTitle game,byte[] imported) {
        menu.cancel();
        resetInput();
        toolsOpen=graphicsPreview=false;
        if(game.source!=null && imported==null) { launchRetail(game); return; }
        homebrewActions=0;
        RunReport.launch(this,"自制程序 "+game.format,false);
        mediaPreview=true;
        lastOutcome="";
        playing=game;
        AtomicBoolean cancel=new AtomicBoolean();
        stop=cancel;
        display.clearFrame();
        boolean puzzle=GameTitle.BUNDLED.equals(game.id);
        enterSession(game.title+"   ·   "+game.format+
            (puzzle?"       滑动棋盘或按方向键移动      +  保存并退出":
                GameTitle.PONG.equals(game.id)?"       长按上下移动球拍      先得 5 分获胜":""),true);
        String session=UUID.randomUUID().toString();
        submit(()->{
            int[] frames={0};
            boolean normal=false;
            try {
                byte[] main=imported!=null ? imported : readMain(game);
                if(!game.id.equals(RuntimeCore.imageId(main))) throw new IOException("程序校验失败");
                NsoImage nso=NsoImage.decode(main);
                event("running",session,game.format+" "+game.id);
                String outcome=HbMenuView.runLinear(this,nso.image,null,game.id,nso,cancel,volumeRoot(),buttonEvents,
                        ()->graphicsInput,image->{
                            // The worker reuses its bitmap only after SurfaceView has drawn it.
                            CountDownLatch drawn=new CountDownLatch(1);
                            runOnUiThread(()->{
                                try {
                                    if(!closed && stop==cancel) {
                                        display.showFrame(image);
                                        if(++frames[0]==1) RunReport.event(this,"自制程序首帧 "+image.getWidth()+"×"+image.getHeight());
                                    }
                                }
                                finally { drawn.countDown(); }
                            });
                            try {
                                if(!drawn.await(4,TimeUnit.SECONDS)) cancel.set(true);
                            } catch(InterruptedException e) {
                                cancel.set(true);
                                Thread.currentThread().interrupt();
                            }
                        });
                if("EXIT".equals(outcome)) {
                    if(imported!=null && !GameFolder.scanned(game) && !RetailLibrary.media(game)) remember(game,main);
                    normal=true;
                    publishNativeOutcome(game.title+(puzzle?"  已保存并退出":"  已退出"),
                        eventLine("exited",session,game.format+" arm64-compat:0"));
                } else if("STOPPED".equals(outcome)) {
                    publishNativeOutcome("运行已中止",eventLine("stopped",session,"STOPPED"));
                } else {
                    String reason=outcome==null?"加载失败":outcome;
                    if(reason.contains("Unsupported display library")) reason="尚不支持此游戏使用的图形库";
                    throw new IOException(reason);
                }
            } catch(IOException error) {
                String reason=String.valueOf(error.getMessage());
                RunReport.event(this,"自制程序运行失败 · "+CoreDiagnosis.category(reason));
                publishNativeOutcome("无法运行 · "+reason,eventLine("fault",session,reason));
            } finally {
                RunReport.event(this,"自制程序提交帧数 "+frames[0]+" · 按键事件 "+homebrewActions);
                RunReport.returned(this,normal,frames[0]!=0,false,0);
            }
        });
    }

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
                if (HbMenuView.EDIZON.equals(id) && menu!=null) {
                    RunReport.event(this,"从 hbmenu 启动 EdiZon SE");
                    String outcome=HbMenuView.runEdiZon(this,program.menuImage(),cancellation,volumeRoot(),buttonEvents,
                        image -> runOnUiThread(() -> { if (!closed && stop==cancellation) display.showFrame(image); }));
                    if ("EXIT".equals(outcome)) {
                        RunReport.event(this,"EdiZon SE · 正常退出");
                        publishNativeOutcome("EdiZon SE 已退出",eventLine("exited",session,"arm64-compat:0"));
                    } else if ("STOPPED".equals(outcome)) {
                        RunReport.event(this,"EdiZon SE · 请求停止");
                        publishNativeOutcome("程序已停止",eventLine("stopped",session,"STOPPED"));
                    } else {
                        String reason=outcome==null ? "NATIVE_MAP" : outcome;
                        RunReport.event(this,"EdiZon SE · 运行失败");
                        runOnUiThread(()->showProblem("EdiZon SE 运行失败",reason));
                        publishNativeOutcome("EdiZon SE 运行失败 · "+reason,eventLine("fault",session,reason));
                    }
                } else if (program.usesNroBackend()) {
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
            if (pressed!=0 && buttonEvents.offer(pressed) && playing!=null) ++homebrewActions;
            graphicsInput = combined;
        }
        else if (graphicsPreview && !operationInProgress && combined != 0 && combined != graphicsInput) {
            graphicsInput = combined;
            runNativeSample(NativeRuntime.GRAPHICS_SAMPLE);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (menu!=null && !onHome && !toolsOpen && !inSession && !operationInProgress) {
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
            if (dir!=hatDirection && dir!=0) {
                if(onHome) home.step(dir==LEFT?-1:1);
                else menu.action(dir);
            }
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
        else if(menu!=null && onHome) home.refreshStatus();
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

    private File volumeRoot() { return new File(Players.home(this,Players.current(this)),"native-volumes"); }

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
        if (operationInProgress && stop != null) exitSession();
        super.onPause();
    }

    @Override protected void onDestroy() {
        cancelCheck.set(true);
        cancelTransfer.set(true);
        closed = true;
        if (menu!=null) menu.close();
        if(home!=null) home.close();
        if (stop != null) stop.set(true);
        super.onDestroy();
    }
}
