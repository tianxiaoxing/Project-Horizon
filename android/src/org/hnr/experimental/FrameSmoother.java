// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Surface;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static android.opengl.EGL14.*;
import static android.opengl.GLES30.*;
import static android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES;

/** GPU-only presentation for the optional 720p mode. The guest, pad and
 * frame watchdog always operate at the real game rate. */
final class FrameSmoother implements AutoCloseable, Choreographer.FrameCallback {
    private static final int W=1280,H=720;
    private final FramePacing pacing=new FramePacing();
    private final HandlerThread worker=new HandlerThread("HNR-Display",Process.THREAD_PRIORITY_DISPLAY);
    private final Handler handler;
    private final Runnable stop;
    private volatile boolean failed,closed;
    private EGLDisplay display=EGL_NO_DISPLAY;
    private EGLSurface window=EGL_NO_SURFACE;
    private EGLContext gl=EGL_NO_CONTEXT;
    private SurfaceTexture producer;
    private Surface input;
    private Choreographer vsync;
    private final int[] tex=new int[4], fbo=new int[3];
    private final float[] transform=new float[16];
    private int current,copy,motion,compose,transformLocation,phaseLocation;
    private boolean pending,scheduled;
    private long lastInput,reportAt;
    private int steps,remaining;
    private boolean direct;
    private int bypass;
    private int sources,generated,originals;
    private volatile int sourceSteps=1,submitted;
    private int lastSubmitted;

    // The presenting thread knows the true submission cadence. Callback
    // arrivals can be coalesced by Android when the consumer is interpolating.
    void submittedFrame() {
        pacing.source(System.nanoTime());
        sourceSteps=pacing.direct()?0:pacing.steps();
        submitted++;
    }
    private long delaySum;

    private FrameSmoother(Runnable stop) {
        this.stop=stop;
        worker.start();
        handler=new Handler(worker.getLooper());
    }

    static FrameSmoother open(Context context, Surface target, Runnable stop) throws IOException {
        FrameSmoother pipe=new FrameSmoother(stop);
        CountDownLatch ready=new CountDownLatch(1);
        pipe.handler.post(()->{
            try {
                pipe.init(context,target);
            } catch (IOException | RuntimeException e) {
                pipe.failed=true;
                RetailActivity.coreStep("插帧初始化失败 · "+e.getClass().getSimpleName());
            } finally { ready.countDown(); }
        });
        try {
            if (ready.await(6,TimeUnit.SECONDS) && !pipe.failed) return pipe;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        pipe.close();
        throw new IOException("无法启动插帧，请在系统设置中关闭运动插帧");
    }

    boolean failed() { return failed; }
    Surface input() { return input; }

    private static void require(boolean ok,String stage) {
        if (!ok) throw new IllegalStateException(stage);
    }

    private void init(Context context,Surface target) throws IOException {
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        int[] version=new int[2],count=new int[1];
        require(display!=EGL_NO_DISPLAY && eglInitialize(display,version,0,version,1),"EGL");
        EGLConfig[] choices=new EGLConfig[1];
        int[] attrs={EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,
            EGL_RENDERABLE_TYPE,0x40,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_NONE};
        require(eglChooseConfig(display,attrs,0,choices,0,1,count,0)&&count[0]>0,"ES3 config");
        gl=eglCreateContext(display,choices[0],EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE},0);
        window=eglCreateWindowSurface(display,choices[0],target,new int[]{EGL_NONE},0);
        require(gl!=EGL_NO_CONTEXT && window!=EGL_NO_SURFACE && eglMakeCurrent(display,window,window,gl),"ES3");
        eglSwapInterval(display,1);
        copy=program("#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n"+
            "precision highp float; in vec2 uv; out vec4 color; uniform mat4 transform;"+
            "uniform samplerExternalOES frame; void main(){color=vec4(texture(frame,(transform*vec4(uv,0.,1.)).xy).rgb,1.);}");
        transformLocation=glGetUniformLocation(copy,"transform");
        motion=program(shader(context,"motion.frag"));
        compose=program(shader(context,"interpolate.frag"));
        phaseLocation=glGetUniformLocation(compose,"phase");

        glGenTextures(4,tex,0);
        glGenFramebuffers(3,fbo,0);
        for(int i=0;i<3;i++) {
            boolean flow=i==2;
            glBindTexture(GL_TEXTURE_2D,tex[i]);
            parameters(GL_TEXTURE_2D,flow?GL_LINEAR:GL_LINEAR_MIPMAP_NEAREST);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAX_LEVEL,flow?0:3);
            glTexStorage2D(GL_TEXTURE_2D,flow?1:4,GL_RGBA8,flow?W/16:W,flow?H/16:H);
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[i]);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[i],0);
            require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"FBO");
        }
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES,tex[3]);
        parameters(GL_TEXTURE_EXTERNAL_OES,GL_LINEAR);
        producer=new SurfaceTexture(tex[3]);
        producer.setDefaultBufferSize(W,H);
        input=new Surface(producer);
        vsync=Choreographer.getInstance();
        producer.setOnFrameAvailableListener(frame->{
            if (failed || closed) return;
            pending=true;
            // At source rate, let the producer and EGL pace the swap. Waiting
            // an extra vsync here can merge consecutive 60 Hz submissions.
            if (sourceSteps==0 && remaining==0) present(System.nanoTime());
            else schedule();
        },handler);
        require(glGetError()==GL_NO_ERROR,"texture");
        RetailActivity.coreStep("运动插帧 · 1280×720 · "+glGetString(GL_RENDERER)+" · 目标 60 Hz");
    }

    private static void parameters(int target,int filter) {
        glTexParameteri(target,GL_TEXTURE_MIN_FILTER,filter);
        glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    }
    private static String shader(Context context,String asset) throws IOException {
        try (BufferedReader r=new BufferedReader(new InputStreamReader(context.getAssets().open(asset),StandardCharsets.UTF_8))) {
            StringBuilder s=new StringBuilder();
            for (String line;(line=r.readLine())!=null;) s.append(line).append('\n');
            return s.toString();
        }
    }
    private static int compile(int type,String code) {
        int id=glCreateShader(type);
        glShaderSource(id,code);
        glCompileShader(id);
        int[] ok=new int[1];
        glGetShaderiv(id,GL_COMPILE_STATUS,ok,0);
        if(ok[0]==0) {
            android.util.Log.e("HNR.Display",glGetShaderInfoLog(id));
            throw new IllegalStateException("shader");
        }
        return id;
    }
    private static int program(String fragment) {
        int v=compile(GL_VERTEX_SHADER,"#version 300 es\nout vec2 uv; void main(){"+
            "uv=vec2((gl_VertexID<<1)&2,gl_VertexID&2);gl_Position=vec4(uv*2.-1.,0.,1.);}");
        int f=compile(GL_FRAGMENT_SHADER,fragment);
        int p=glCreateProgram();
        glAttachShader(p,v);glAttachShader(p,f);glLinkProgram(p);
        glDeleteShader(v);glDeleteShader(f);
        int[] ok=new int[1];
        glGetProgramiv(p,GL_LINK_STATUS,ok,0);
        require(ok[0]!=0,"link");
        glUseProgram(p);
        glUniform1i(glGetUniformLocation(p,"previousFrame"),0);
        glUniform1i(glGetUniformLocation(p,"currentFrame"),1);
        glUniform1i(glGetUniformLocation(p,"flow"),2);
        return p;
    }

    private void schedule() {
        if (!scheduled) {
            scheduled=true;
            vsync.postFrameCallback(this);
        }
    }

    private void draw(int target,int width,int height,int program) {
        glBindFramebuffer(GL_FRAMEBUFFER,target);
        glViewport(0,0,width,height);
        glUseProgram(program);
        glDrawArrays(GL_TRIANGLES,0,3);
    }

    // Consume at most one newest buffer per tick, without a CPU-side pixel copy.
    private void latch(long now) {
        pending=false;
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES,tex[3]);
        producer.updateTexImage();
        producer.getTransformMatrix(transform);
        glUseProgram(copy);
        glUniformMatrix4fv(transformLocation,1,false,transform,0);
        boolean history=lastInput!=0 && now-lastInput<=110_000_000L && !direct;
        int plan=sourceSteps;
        direct=plan==0;
        steps=history && !direct ? plan : 1;
        if (direct) {
            // High-rate sources can go straight to the window. No history,
            // mipmaps, motion search or intermediate frame wait is needed.
            draw(0,W,H,copy);
            bypass++;
        } else {
            current^=1;
            draw(fbo[current],W,H,copy);
            glBindFramebuffer(GL_FRAMEBUFFER,0);
            glBindTexture(GL_TEXTURE_2D,tex[current^1]);
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D,tex[current]);
            glGenerateMipmap(GL_TEXTURE_2D);
            if (steps>1) draw(fbo[2],W/16,H/16,motion);
            glActiveTexture(GL_TEXTURE2);
            glBindTexture(GL_TEXTURE_2D,tex[2]);
        }
        lastInput=now;
        remaining=steps;
        sources++;
    }

    @Override public void doFrame(long now) {
        scheduled=false;
        if (closed || failed) return;
        if (!pending && remaining==0) return;
        if (sourceSteps!=0 && !pacing.due(now)) { schedule();return; }
        present(now);
    }

    private void present(long now) {
        try {
            if (pending && remaining==0) latch(now);
            if (remaining==0) return;
            // If the next real frame is early, retire the previous one now.
            // Never queue multiple delayed intermediate frames behind it.
            if (pending) remaining=1;
            boolean real=--remaining==0;
            if (!direct) {
                glUseProgram(compose);
                glUniform1f(phaseLocation,real?1f:1f-remaining/(float)steps);
                draw(0,W,H,compose);
            }
            require(glGetError()==GL_NO_ERROR && eglSwapBuffers(display,window),"present");
            RetailActivity.sampleFrame(true);
            if(real) {
                originals++;
                delaySum+=System.nanoTime()-lastInput;
            } else generated++;
            report(false);
            if (remaining>0 || pending) schedule();
        } catch (RuntimeException error) {
            if (!closed) {
                failed=true;
                android.util.Log.e("HNR.Display","display interrupted",error);
                stop.run();
            }
        }
    }

    void resetStats() {
        handler.post(()->{
            reportAt=SystemClock.elapsedRealtime();
            lastSubmitted=submitted;
            sources=originals=generated=bypass=0;
            delaySum=0;
        });
    }

    private void report(boolean end) {
        long now=SystemClock.elapsedRealtime();
        if (reportAt==0) {reportAt=now;return;}
        long elapsed=now-reportAt;
        if (elapsed<=0 || (!end && elapsed<10000)) return;
        int total=submitted;
        String event=String.format(Locale.ROOT,
            "运动插帧 · %d ms · 游戏提交 %d · 收到 %d · 原帧 %d · 补间 %d · 输出 %.1f 帧/秒 · 原帧合成等待 %.1f ms · 高帧直出 %d",
            elapsed,total-lastSubmitted,sources,originals,generated,(originals+generated)*1000d/elapsed,
            originals==0?0:delaySum/(1e6*originals),bypass);
        RetailActivity.coreStep(event);
        reportAt=now;
        lastSubmitted=total;
        sources=originals=generated=bypass=0;
        delaySum=0;
    }

    @Override public void close() {
        closed=true;
        handler.post(()->{
            report(true);
            if (vsync!=null) vsync.removeFrameCallback(this);
            if(input!=null) input.release();
            if (producer!=null) producer.release();
            if (display!=EGL_NO_DISPLAY) {
                eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
                if (window!=EGL_NO_SURFACE) eglDestroySurface(display,window);
                if (gl!=EGL_NO_CONTEXT) eglDestroyContext(display,gl);
                eglReleaseThread();
                eglTerminate(display);
            }
            worker.quit();
        });
        try {worker.join(1600);}
        catch(InterruptedException e) {Thread.currentThread().interrupt();}
        if (worker.isAlive()) {
            failed=true;
            RetailActivity.coreStep("插帧输出线程未及时退出");
        }
    }
}
