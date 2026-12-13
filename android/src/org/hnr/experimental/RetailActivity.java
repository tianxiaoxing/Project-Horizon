// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.Intent;
import static org.hnr.experimental.VirtualPad.*;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.util.List;

/** One full-package session, hosted in the private :retail process. */
public final class RetailActivity extends Activity implements SurfaceHolder.Callback,
        InputManager.InputDeviceListener {
    private static native String runCore(String path, String systemDir, String saveDir,int graphics);
    private static native boolean bindSurface(Surface surface);
    private static native void controls(int bits, int lx, int ly, int rx, int ry);
    private static native void requestStop();

    private static volatile RetailActivity current;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean receivedFrame, stopping;
    private boolean resumed, started, loaded, finished, userExit;
    private final Runnable firstFrameTimeout=()->{
        if(!receivedFrame) stopSession("等待游戏首帧超时");
    };
    private String stopMessage;
    private Surface surface;
    private boolean phoneMode() { return getIntent().getIntExtra("graphics",0)==PhoneRuntime.MODE; }
    private long firstFrameLimit() { return phoneMode()?360_000:120_000; }
    private TextView status;
    private LaunchScreen launch;
    private TextView warningLabel;
    private long lastFrameTime, lastPulseTime, frames, black, repeats;
    private String waitingReason="";
    private boolean warning;
    static void framePulse(long frames,long black,long repeats,int shaders) {
        RetailActivity a=current;
        if(a==null || a.stopping) return;
        a.main.post(()->{
            if(a.finished || a.stopping || !a.resumed || a.surface==null) return;
            a.lastPulseTime=android.os.SystemClock.elapsedRealtime();
            if(frames!=a.frames) {
                a.lastFrameTime=a.lastPulseTime;
                if(a.receivedFrame) {
                    a.launch.reveal();
                    a.overlay.setVisibility(View.VISIBLE);
                }
                if(a.warning) {
                    a.warning=false;
                    a.warningLabel.setVisibility(View.GONE);
                    if(a.phoneMode() && !a.receivedFrame) a.status.setText("正在等待首个游戏画面…");
                    RunReport.event(a,a.phoneMode()?"Vulkan 已恢复提交帧":"已恢复提交非黑画面");
                }
            }
            if(a.receivedFrame && frames==a.frames && black>a.black && a.lastPulseTime-a.lastFrameTime>=1200) {
                a.launch.showAgain(shaders>0?"正在准备着色器…":"正在等待游戏画面…");
                a.overlay.setVisibility(View.VISIBLE);
            }
            a.waitingReason=black>a.black?"核心持续输出纯黑画面":repeats>a.repeats?"核心重复上一帧":"尚无新画面";
            if(shaders>0) a.waitingReason+=" · 编译着色器 "+shaders;
            a.frames=frames;
            a.black=black;
            a.repeats=repeats;
        });
    }
    private final Runnable checkFrames=new Runnable() {
        @Override public void run() {
            if(stopping || finished) return;
            long now=android.os.SystemClock.elapsedRealtime();
            if(resumed && surface!=null && now-lastFrameTime>=5000) {
                String reason=now-lastPulseTime>=3000?"等待核心响应":waitingReason;
                if(!warning) {
                    RunReport.event(RetailActivity.this,"画面等待 · "+reason);
                    warning=true;
                }
                long seconds=(now-lastFrameTime)/1000;
                if(launch.getVisibility()==View.VISIBLE) {
                    status.setText((reason.contains("着色器")?"正在准备着色器":"正在等待游戏画面")+"   ·   "+seconds+" 秒");
                } else if(seconds>=10 && !reason.contains("重复")) {
                    warningLabel.setText("等待游戏响应   ·   "+seconds+" 秒");
                    warningLabel.setVisibility(View.VISIBLE);
                }
            }
            main.postDelayed(this,1000);
        }
    };
    private VirtualPad overlay;
    private int keys, axes, hardwareLx, hardwareLy, hardwareRx, hardwareRy;
    private int keyDevice=-1, stickDevice=-1;

    private android.os.Vibrator motor;
    private volatile boolean allowMotor;

    private static boolean hasMotor() {
        RetailActivity a=current;
        return a!=null && a.motor!=null;
    }
    private static void motor(int level) {
        RetailActivity a=current;
        if(a==null || a.motor==null || !a.allowMotor) return;
        try {
            if(level==0) a.motor.cancel();
            else a.motor.vibrate(android.os.VibrationEffect.createOneShot(115,
                    a.motor.hasAmplitudeControl()?level:android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        } catch(SecurityException denied) {
            a.allowMotor=false;
            RunReport.event(a,"系统未允许游戏震动");
        }
    }

    private float targetHz;
    private final Runnable lostSurface=()->stopSession("游戏显示窗口长时间不可用");
    private final Runnable loadTimeout=()->{
        if(!loaded) stopSession("核心加载超时");
    };
    private final Runnable slowLoad=new Runnable() {
        @Override public void run() {
            if(stopping || finished || loaded) return;
            status.setText("正在加载游戏资源…");
            RunReport.event(RetailActivity.this,"等待核心载入 · "+RunReport.resources(RetailActivity.this));
            main.postDelayed(this,45_000);
        }
    };

    // Requests a display cadence only when the core has negotiated one.
    private void refreshRate() {
        if(Build.VERSION.SDK_INT>=30 && targetHz>0 && surface!=null && surface.isValid()) {
            try {
                surface.setFrameRate(targetHz,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            } catch(IllegalStateException | IllegalArgumentException e) {
                RunReport.event(this,"系统未接受刷新率请求，沿用默认刷新率");
            }
        }
    }

    static void coreStep(String step) {
        RetailActivity a=current;
        if(a==null) return;
        if(step.startsWith("已提交画面 ")) RunReport.event(a,step);
        else RunReport.local(a,step);
    }

    static void gameLoaded(float hz) {
        RetailActivity activity=current;
        if(activity==null) return;
        if(hz>0) RunReport.local(activity,"核心已载入游戏 · 目标 "+hz+" Hz");
        activity.main.post(()->{
            if(activity.finished || activity.stopping || activity.loaded) return;
            activity.loaded=true;
            activity.launch.usePadExit();
            activity.lastFrameTime=activity.lastPulseTime=android.os.SystemClock.elapsedRealtime();
            activity.main.postDelayed(activity.checkFrames,1000);
            activity.main.removeCallbacks(activity.slowLoad);
            activity.main.removeCallbacks(activity.loadTimeout);
            activity.targetHz=hz;
            activity.refreshRate();
            if(!activity.receivedFrame) {
                activity.status.setText("游戏已载入，正在等待画面…");
                activity.overlay.setVisibility(View.VISIBLE);
                if(activity.surface!=null) activity.main.postDelayed(activity.firstFrameTimeout,activity.firstFrameLimit());
            }
        });
    }

    static void firstFrame() {
        RetailActivity activity=current;
        if(activity==null || activity.stopping || activity.receivedFrame) return;
        activity.receivedFrame=true;
        String output=activity.getIntent().getIntExtra("graphics",0)==2?"HNR Vulkan 纹理采样 → 交换链":"Android Surface";
        RunReport.local(activity,"首个非纯色画面已提交 · "+(activity.phoneMode()?"本机 Vulkan → Android 交换链":
                "完整游戏核心 XRGB8888 → "+output)+" · "+RunReport.resources(activity));
        activity.main.post(()->{
            activity.main.removeCallbacks(activity.firstFrameTimeout);
            if(!activity.stopping && !activity.finished) {
                activity.overlay.setVisibility(View.VISIBLE);
                activity.launch.reveal();
            }
        });
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Native state cannot be reconstructed from an Activity bundle.
        // Never replay a launch after the system killed a running session.
        if(saved!=null && saved.getBoolean("gameStarted")) {
            report("游戏进程已中断，请重新启动游戏");
            return;
        }
        if(current!=null) {
            report("上个游戏进程尚未退出，请稍后重试");
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        SurfaceView video=new SurfaceView(this) {
            @Override protected void onMeasure(int w,int h) {
                int width=MeasureSpec.getSize(w),height=MeasureSpec.getSize(h);
                setMeasuredDimension(Math.min(width,height*16/9),Math.min(height,width*9/16));
            }
        };
        video.getHolder().setFormat(PixelFormat.RGBA_8888);
        if(phoneMode()) video.getHolder().setFixedSize(1280,720);
        video.getHolder().addCallback(this);
        root.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        byte[] jpeg=getIntent().getByteArrayExtra("cover");
        android.graphics.Bitmap cover=jpeg==null?null:android.graphics.BitmapFactory.decodeByteArray(jpeg,0,jpeg.length);
        launch=new LaunchScreen(this,getIntent().getStringExtra("title"),cover,
                getIntent().getBooleanExtra("dark",false),this::exitGame);
        status=launch.status;
        root.addView(launch,new FrameLayout.LayoutParams(-1,-1));
        warningLabel=label("",13);
        warningLabel.setVisibility(View.GONE);
        warningLabel.setBackgroundColor(0x8f1f2935);
        root.addView(warningLabel,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_HORIZONTAL|Gravity.BOTTOM));
        overlay=new VirtualPad(this,getIntent().getIntExtra("padSize",1),
                getIntent().getIntExtra("padOpacity",1),getIntent().getBooleanExtra("haptic",true),
                this::sendInput,this::exitGame);
        overlay.setVisibility(View.INVISIBLE);
        root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        setContentView(root);
        immersive();
        current=this;
        if(getIntent().getBooleanExtra("rumble",true)) {
            android.os.Vibrator device=getSystemService(android.os.Vibrator.class);
            if(device!=null && device.hasVibrator()) motor=device;
        }
        if(Build.VERSION.SDK_INT>=33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::exitGame);
        getSystemService(InputManager.class).registerInputDeviceListener(this,main);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("gameStarted",started);
        super.onSaveInstanceState(state);
    }

    private void immersive() {
        if(Build.VERSION.SDK_INT>=30) {
            WindowInsetsController c=getWindow().getInsetsController();
            if(c!=null) {
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { }
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int width,int height) {
        if(width<=0 || height<=0) return;
        surface=holder.getSurface();
        main.removeCallbacks(lostSurface);
        if(started && !stopping && !finished) {
            if(!bindSurface(surface)) { stopSession("无法恢复游戏显示窗口"); return; }
            refreshRate();
            lastFrameTime=lastPulseTime=android.os.SystemClock.elapsedRealtime();
            if(loaded && !receivedFrame) {
                main.removeCallbacks(firstFrameTimeout);
                main.postDelayed(firstFrameTimeout,firstFrameLimit());
            }
            RunReport.event(this,"窗口重新连接 "+width+"×"+height);
        }
        startWhenReady();
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surface=null;
        if(started) {
            bindSurface(null);
            if(!stopping && !finished) {
                if(phoneMode()) { stopSession("本机 Vulkan 窗口已释放"); return; }
                clearInput();
                RunReport.event(this,"显示窗口暂离 · 等待重新连接");
                main.removeCallbacks(firstFrameTimeout);
                // Android may release a background Surface for several minutes.
                // The reconnect deadline applies only while in the foreground.
                if(resumed) main.postDelayed(lostSurface,15_000);
            }
        }
    }
    @Override protected void onResume() {
        super.onResume();
        resumed=true;
        if(started && surface==null && !finished && !stopping) main.postDelayed(lostSurface,15_000);
        allowMotor=true;
        startWhenReady();
    }
    @Override protected void onPause() {
        resumed=false;
        main.removeCallbacks(lostSurface);
        motor(0);
        allowMotor=false;
        // A transient dialog or split-screen focus change need not destroy
        // the surface. Keep the session until it actually becomes unavailable.
        clearInput();
        super.onPause();
    }
    @Override public void onWindowFocusChanged(boolean active) {
        super.onWindowFocusChanged(active);
        if(active) immersive();
        else clearInput();
    }
    @Override public void onBackPressed() { exitGame(); }

    private void exitGame() {
        if(stopping || finished) return;
        userExit=receivedFrame;
        stopSession(userExit ? "已退出游戏" : "已取消载入");
    }

    private void startWhenReady() {
        if(!resumed || started || stopping || finished || surface==null || !surface.isValid()) return;
        try {
            System.loadLibrary("hnr_runtime");
        } catch(UnsatisfiedLinkError | SecurityException error) {
            report("此设备无法加载 HNR 运行库");
            return;
        }
        if(!bindSurface(surface)) { report("无法连接游戏显示窗口"); return; }
        Surface target=surface;
        started=true;
        RunReport.event(this,"游戏进程已启动 · 窗口 "+overlay.getWidth()+"×"+overlay.getHeight());
        new Thread(null,()->{
            String error;
            if(phoneMode() && getIntent().hasExtra("update")) {
                main.post(()->report("本机 Vulkan 暂支持单独启动本体，带更新请切换兼容模式"));
                return;
            }
            try(RetailContent file=RetailContent.open(this,getIntent(),n->cacheProgress("原文件",n));
                RetailContent update=stopping ? null :
                    RetailContent.openUpdate(this,getIntent(),n->cacheProgress("更新包",n))) {
                // Only this dedicated process sees the explicit update. The
                // core verifies the base and update before it boots the pair.
                if(update!=null) android.system.Os.setenv("SUYU_LIBRETRO_UPDATE_PATH",update.path,true);
                main.post(()->{
                    if(!stopping && !finished) {
                        status.setText("正在启动游戏…");
                        main.postDelayed(slowLoad,45_000);
                        main.postDelayed(loadTimeout,240_000);
                    }
                });
                int player=getIntent().getIntExtra("player",0);
                if(phoneMode()) {
                    RunReport.local(this,"本机 Vulkan · HNR / Kenji-NX · 独立存档");
                    error=stopping?null:PhoneRuntime.play(this,target,player,file.path);
                } else {
                    String system=directory(Players.system(this,player));
                    String save=directory(new File(Players.home(this,player),"switch/save"));
                    int graphics=getIntent().getIntExtra("graphics",0);
                    RunReport.local(this,graphics==1?"兼容 1× · Accurate · 最近邻 · 短黑帧保护 150 ms":
                            graphics==2?"HNR Vulkan 显示 · suyu 输出成帧 · 实验性纹理采样":"标准 1× · Auto · 双线性");
                    if(!stopping && !"QLaunch".equals(getIntent().getStringExtra("format"))) {
                        if(update!=null) update.probeBeforePlay(this,false,true);
                        else file.probeBeforePlay(this,"XCI".equals(getIntent().getStringExtra("format")),false);
                    }
                    if(!stopping) RunReport.local(this,"开始完整游戏会话 · suyu");
                    error=stopping ? null : runCore(file.path,system,save,graphics);
                }
            } catch(android.system.ErrnoException e) {
                error="无法配置游戏更新包";
            } catch(IOException | SecurityException e) {
                error=e.getMessage()==null ? "无法读取游戏文件" : e.getMessage();
                RunReport.local(this,"文件或设备预检 · "+CoreDiagnosis.category(error));
            } catch(RuntimeException | LinkageError e) {
                error="运行核心异常 · "+e.getClass().getSimpleName();
            }
            // Only a return from the selected runtime and file.close()
            // may complete a normal exit. A timeout must never use this path.
            final String outcome=error;
            main.post(()->{
                if(outcome!=null) report(outcome,false);
                else if(stopping) report(stopMessage,userExit && receivedFrame);
                else report(receivedFrame ? "游戏已结束" : "游戏已结束，未显示画面",receivedFrame);
            });
        },"HNR-Game",phoneMode()?8L*1024*1024:0).start();
    }

    private String expanding;
    private void cacheProgress(String name,int percent) throws IOException {
        if(stopping) throw new IOException("已取消读取游戏");
        if(percent==-1) return;
        if(percent==-3) expanding=name;
        String step=(name.equals(expanding)?"解压 NSZ · ":"缓存")+name;
        if(percent==-3 || percent==-2 || (percent>=0 && percent%25==0))
            RunReport.event(this,step+(percent>=0?" "+percent+"%":percent==-2?" · 长度未知":""));
        main.post(()->{
            if(!stopping && !finished)
                status.setText("正在"+step+(percent<0?"…":"   "+percent+"%"));
        });
    }

    private String directory(File dir) throws IOException {
        if(!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建游戏数据目录");
        return dir.getAbsolutePath();
    }

    private void stopSession(String message) {
        if(stopping || finished) return;
        if(!started) {
            report("已取消载入");
            return;
        }
        clearInput();
        stopping=true;
        main.removeCallbacks(firstFrameTimeout);
        stopMessage=message;
        RunReport.event(this,"请求停止 · "+message);
        overlay.setVisibility(View.INVISIBLE);
        warningLabel.setVisibility(View.GONE);
        launch.showAgain("正在退出游戏…");
        requestStop();
        main.postDelayed(()->report("核心未响应，已中断游戏"),loaded ? 30_000 : 10_000);
    }

    private void report(String message) { report(message,false); }

    private void report(String message,boolean cleanExit) {
        if(finished) return;
        finished=true;
        main.removeCallbacksAndMessages(null);
        if(isDestroyed()) {
            releaseProcess();
            return;
        }
        setResult(RESULT_OK,new Intent().putExtra("outcome",message).putExtra("frame",receivedFrame)
            .putExtra("cleanExit",cleanExit));
        finish();
        overridePendingTransition(android.R.anim.fade_in,android.R.anim.fade_out);
    }

    private boolean inGameProcess() {
        String expected=getPackageName()+":retail";
        if(Build.VERSION.SDK_INT>=28) return expected.equals(Application.getProcessName());
        List<ActivityManager.RunningAppProcessInfo> procs=
            getSystemService(ActivityManager.class).getRunningAppProcesses();
        if(procs!=null) for(ActivityManager.RunningAppProcessInfo p:procs)
            if(p.pid==android.os.Process.myPid()) return expected.equals(p.processName);
        return false;
    }

    @Override protected void onDestroy() {
        if(current==this) {
            getSystemService(InputManager.class).unregisterInputDeviceListener(this);
            // On recreation keep the watchdog alive until the worker returns.
            if(started && !finished) stopSession("游戏窗口已关闭");
            else releaseProcess();
        }
        super.onDestroy();
    }

    private void releaseProcess() {
        if(current!=this) return;
        current=null;
        // A fresh process avoids inheriting the core's graphics/driver globals.
        // Never end the application hosting the launcher.
        if(started && inGameProcess()) main.post(()->{
            if(current==null) android.os.Process.killProcess(android.os.Process.myPid());
        });
    }

    private void sendInput() {
        if(!started || stopping || finished) return;
        controls(keys|overlay.touch|axes,overlay.lx(hardwareLx),overlay.ly(hardwareLy),
                overlay.rx(hardwareRx),overlay.ry(hardwareRy));
    }
    private void clearInput() {
        keys=0;
        keyDevice=-1;
        resetAxes();
        if(overlay!=null) overlay.clearPad();
        sendInput();
    }
    private void resetAxes() {
        stickDevice=-1;
        axes=hardwareLx=hardwareLy=hardwareRx=hardwareRy=0;
    }
    @Override public void onInputDeviceAdded(int id) { }
    @Override public void onInputDeviceChanged(int id) {
        if(id!=keyDevice && id!=stickDevice) return;
        if(id==keyDevice) { keys=0; keyDevice=-1; }
        if(id==stickDevice) resetAxes();
        sendInput();
    }
    @Override public void onInputDeviceRemoved(int id) { onInputDeviceChanged(id); }

    private static int button(int code) {
        switch(code) {
            case KeyEvent.KEYCODE_DPAD_UP: return UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return RIGHT;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A: return A;
            case KeyEvent.KEYCODE_BUTTON_B: return B;
            case KeyEvent.KEYCODE_BUTTON_X: return X;
            case KeyEvent.KEYCODE_BUTTON_Y: return Y;
            case KeyEvent.KEYCODE_BUTTON_L1: return L;
            case KeyEvent.KEYCODE_BUTTON_R1: return R;
            case KeyEvent.KEYCODE_BUTTON_L2: return ZL;
            case KeyEvent.KEYCODE_BUTTON_R2: return ZR;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return LS;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return RS;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return MINUS;
            case KeyEvent.KEYCODE_BUTTON_START: return PLUS;
            default: return 0;
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int mask=button(e.getKeyCode());
        if(mask==0) return super.dispatchKeyEvent(e);
        if(e.getAction()==KeyEvent.ACTION_DOWN) {
            if(keyDevice!=e.getDeviceId()) keys=0;
            keyDevice=e.getDeviceId();
            keys|=mask;
        } else if(e.getAction()==KeyEvent.ACTION_UP && keyDevice==e.getDeviceId()) keys&=~mask;
        sendInput();
        return true;
    }
    private static boolean centered(InputDevice pad,int axis) {
        InputDevice.MotionRange range=pad.getMotionRange(axis,InputDevice.SOURCE_JOYSTICK);
        return range!=null && range.getMin()<0 && range.getMax()>0;
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if(!e.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(e);
        if(e.getActionMasked()==MotionEvent.ACTION_CANCEL && stickDevice==e.getDeviceId()) {
            resetAxes();
            sendInput();
            return true;
        }
        if(e.getActionMasked()!=MotionEvent.ACTION_MOVE) return super.dispatchGenericMotionEvent(e);
        stickDevice=e.getDeviceId();
        float horizontal=e.getAxisValue(MotionEvent.AXIS_HAT_X);
        float vertical=e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        axes=(horizontal<-.5f?LEFT:horizontal>.5f?RIGHT:0) | (vertical<-.5f?UP:vertical>.5f?DOWN:0);
        if(Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER),e.getAxisValue(MotionEvent.AXIS_BRAKE))>.5f) axes|=ZL;
        if(Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER),e.getAxisValue(MotionEvent.AXIS_GAS))>.5f) axes|=ZR;
        hardwareLx=analog(e.getAxisValue(MotionEvent.AXIS_X));
        hardwareLy=analog(e.getAxisValue(MotionEvent.AXIS_Y));
        InputDevice pad=e.getDevice();
        // Some controllers expose Z as a one-sided trigger and RX/RY as
        // the right stick. A Z axis alone does not identify a stick pair.
        boolean useRx=pad!=null && centered(pad,MotionEvent.AXIS_RX) && centered(pad,MotionEvent.AXIS_RY)
                && !(centered(pad,MotionEvent.AXIS_Z) && centered(pad,MotionEvent.AXIS_RZ));
        hardwareRx=analog(e.getAxisValue(useRx?MotionEvent.AXIS_RX:MotionEvent.AXIS_Z));
        hardwareRy=analog(e.getAxisValue(useRx?MotionEvent.AXIS_RY:MotionEvent.AXIS_RZ));
        sendInput();
        return true;
    }

    private TextView label(String text,float sp) {
        TextView v=new TextView(this);
        v.setText(text);
        v.setTextColor(Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setTextSize(sp);
        v.setShadowLayer(3,0,1,0xbe000000);
        return v;
    }

}
