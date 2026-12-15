// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.Dialog;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/** The practice screen and the game process use exactly the same touch controls. */
final class VirtualPad extends FrameLayout {
    // RETRO_DEVICE_ID_JOYPAD_* positions (X/Y analog axes point right/down).
    static final int B=1, Y=2, MINUS=4, PLUS=8, UP=16, DOWN=32, LEFT=64, RIGHT=128,
            A=256, X=512, L=1024, R=2048, ZL=4096, ZR=8192, LS=16384, RS=32768;

    static int analog(float value) {
        if(Math.abs(value)<.13f) return 0;
        return Math.round(32767*Math.max(-1f,Math.min(1f,value)));
    }


    private static final float[] SIZES={.86f,1,1.14f},OPACITY={.42f,.73f,1};
    private final Runnable changed,exit;
    private final boolean touchFeedback,preview;
    private boolean visible=true;
    private int size,opacity;
    private Stick left,right;
    private TextView readout;
    int touch;
    FrameMeter meter;

    VirtualPad(Context c,int size,int opacity,boolean haptic,Runnable changed,Runnable exit) {
        super(c);
        this.size=size;this.opacity=opacity;this.changed=changed;this.exit=exit;
        touchFeedback=haptic;preview=changed==null;
        setMotionEventSplittingEnabled(true);
        addOnLayoutChangeListener((v,l,t,r,b,pl,pt,pr,pb)->{
            // Child layout must run after the parent traversal has finished.
            if(r-l!=pr-pl || b-t!=pb-pt) post(this::arrange);
        });
    }
    int lx(int hardware) {return left!=null && left.held?left.x:hardware;}
    int ly(int hardware) {return left!=null && left.held?left.y:hardware;}
    int rx(int hardware) {return right!=null && right.held?right.x:hardware;}
    int ry(int hardware) {return right!=null && right.held?right.y:hardware;}

    static void practice(Context c,boolean dark) {
        Dialog d=new Dialog(c,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        SharedPreferences prefs=c.getSharedPreferences("desktop",0);
        VirtualPad pad=new VirtualPad(c,prefs.getInt("padSize",1),prefs.getInt("padOpacity",1),
                prefs.getBoolean("haptic",true),null,d::dismiss);
        pad.setBackgroundColor(dark?0xff1c252e:0xff345266);
        d.setContentView(pad);
        d.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        d.show();
    }
    void clearPad() {
        touch=0;
        if(left!=null) left.release();
        if(right!=null) right.release();
        for(int i=0;i<getChildCount();i++) {
            View v=getChildAt(i);
            if(v.getTag() instanceof Integer) {
                v.setAlpha(OPACITY[opacity]);
                ((GradientDrawable)v.getBackground()).setColor(0x69203341);
            }
        }
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(!focused && preview) {clearPad();sendInput();}
    }
    private TextView label(String caption,float px) {
        TextView v=new TextView(getContext());
        v.setText(caption);v.setGravity(Gravity.CENTER);
        v.setTextColor(Color.WHITE);v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px);
        v.setShadowLayer(3,0,1,0x99000000);return v;
    }
    private void showReadout(float w,float h,float u) {
        place(label("虚拟手柄",u*.48f),w/2,h*.29f,u*5,u*.7f);
        readout=label("",u*.31f);
        place(readout,w/2,h*.47f,Math.min(u*6,w-u*7.5f),u*1.8f);
        for(int i=0;i<2;i++) {
            boolean scale=i==0;
            String caption=scale?new String[]{"小","标准","大"}[size]:Math.round(OPACITY[opacity]*100)+"%";
            TextView choice=label((scale?"大小  ":"不透明度  ")+caption,u*.29f);
            GradientDrawable pill=new GradientDrawable();
            pill.setCornerRadius(u*.45f);pill.setColor(0x33000000);pill.setStroke(2,0x75ffffff);
            choice.setBackground(pill);
            choice.setOnClickListener(v->{
                if(scale) size=(size+1)%SIZES.length;
                else opacity=(opacity+1)%OPACITY.length;
                getContext().getSharedPreferences("desktop",0).edit().putInt("padSize",size)
                        .putInt("padOpacity",opacity).apply();
                arrange();
            });
            place(choice,w/2,h*(scale?.655f:.785f),u*3.4f,u*.78f);
        }
        sendInput();
    }
    private void sendInput() {
        if(!preview) {changed.run();return;}
        if(readout==null) return;
        StringBuilder held=new StringBuilder();
        for(int i=0;i<getChildCount();i++) {
            View v=getChildAt(i);
            if(v.getTag() instanceof Integer && (touch & (Integer)v.getTag())!=0)
                held.append(((TextView)v).getText()).append("  ");
        }
        if(held.length()==0) held.append("按键或拖动摇杆");
        readout.setText(held+"\n左  "+lx(0)*100/32767+" , "+ly(0)*100/32767+
                "     右  "+rx(0)*100/32767+" , "+ry(0)*100/32767);
    }

    private void place(View control,float x,float y,float w,float h) {
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(Math.round(w),Math.round(h));
        p.gravity=Gravity.LEFT|Gravity.TOP;
        p.leftMargin=Math.round(x-w/2);
        p.topMargin=Math.round(y-h/2);
        addView(control,p);
    }

    private void padButton(String text,int mask,float x,float y,float width,float height) {
        TextView button=label(text,height*(mask==0?.39f:.42f));
        GradientDrawable background=new GradientDrawable();
        background.setCornerRadius(height/2);
        background.setColor(mask==0?0xbc192730:0x69203341);
        background.setStroke(2,0x75ffffff);
        button.setBackground(background);
        if(!visible) button.setAlpha(.76f);
        if(mask!=0) {
            button.setTag(mask);
            button.setAlpha(OPACITY[opacity]);
            button.setOnTouchListener((v,event)->{
                int action=event.getActionMasked();
                if(action==MotionEvent.ACTION_DOWN) {
                    if(touchFeedback) v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    touch|=mask;
                    button.setAlpha(1f);
                    background.setColor(0xce00847c);
                } else if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
                    touch&=~mask;
                    button.setAlpha(OPACITY[opacity]);
                    background.setColor(0x69203341);
                } else return true;
                sendInput();
                return true;
            });
        } else if("退出".equals(text) || "返回".equals(text) || "暂停".equals(text)) {
            button.setOnClickListener(v->exit.run());
        } else {
            button.setOnClickListener(v->{visible=!visible; arrange();});
            if(meter!=null) {
                button.setContentDescription(text+"，长按开关原帧监视器");
                button.setOnLongClickListener(v->{meter.toggle();return true;});
            }
        }
        place(button,x,y,width,height);
    }

    private void arrange() {
        clearPad();
        left=right=null;
        sendInput();
        removeAllViews();
        float w=getWidth(),h=getHeight();
        float unit=Math.min(Math.min(w/12.8f,h/7.3f),
                Math.min(getResources().getDisplayMetrics().density*62,h/8.2f)*SIZES[size]);
        if(unit<=0) return;
        padButton(visible?"隐藏":"手柄",0,w/2-.72f*unit,.58f*unit,1.33f*unit,.79f*unit);
        padButton(preview?"返回":meter!=null?"暂停":"退出",0,w/2+.72f*unit,.58f*unit,1.33f*unit,.79f*unit);
        if(preview) showReadout(w,h,unit);
        boolean wide=w>=2f*h;
        if(meter!=null) {
            float space=w/2-6.4f*unit;
            if(space>=2.3f*unit) {
                float center=4.84f*unit+space/2;
                place(meter,wide?w-center:center,.64f*unit,Math.min(space,3.65f*unit),.99f*unit);
            }
            else place(meter,w/2,1.57f*unit,3.65f*unit,.96f*unit);
        }
        if(!visible) return;
        float x=2.12f*unit,top=h-4.65f*unit,bottom=h-1.96f*unit,d=.91f*unit;
        left=new Stick("左摇杆");
        right=new Stick("右摇杆");
        place(left,x,top,2.33f*unit,2.33f*unit);
        place(right,w-x,bottom,2.33f*unit,2.33f*unit);
        padButton("▲",UP,x,bottom-d,d,d);
        padButton("▼",DOWN,x,bottom+d,d,d);
        padButton("◀",LEFT,x-d,bottom,d,d);
        padButton("▶",RIGHT,x+d,bottom,d,d);
        padButton("X",X,w-x,top-d,d,d);
        padButton("B",B,w-x,top+d,d,d);
        padButton("Y",Y,w-x-d,top,d,d);
        padButton("A",A,w-x+d,top,d,d);
        // Leave the top HUD clear on wide phones. Keep the row above X even at large pad size.
        float shoulder=.73f*unit;
        if(wide) shoulder=Math.max(shoulder,Math.min(.16f*h,top-2.1f*d));
        padButton("ZL",ZL,x-.82f*unit,shoulder,1.54f*unit,d);
        padButton("L",L,x+.82f*unit,shoulder,1.54f*unit,d);
        padButton("ZR",ZR,w-x+.82f*unit,shoulder,1.54f*unit,d);
        padButton("R",R,w-x-.82f*unit,shoulder,1.54f*unit,d);
        padButton("−",MINUS,4.28f*unit,shoulder,d,d);
        padButton("+",PLUS,w-4.28f*unit,shoulder,d,d);
        padButton("L3",LS,4.36f*unit,h-.79f*unit,d,d);
        padButton("R3",RS,w-4.36f*unit,h-.79f*unit,d,d);
    }

    private final class Stick extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean held;
        int x,y;
        Stick(String name) {
            super(VirtualPad.this.getContext());
            setContentDescription(name);
            setAlpha(OPACITY[opacity]);
        }
        void release() {
            held=false;
            x=y=0;
            invalidate();
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) release();
            else if(action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_MOVE) {
                held=true;
                float dx=e.getX()-getWidth()/2f,dy=e.getY()-getHeight()/2f;
                float distance=Math.max(getWidth()*.31f,(float)Math.hypot(dx,dy));
                x=analog(dx/distance);
                y=analog(dy/distance);
                invalidate();
            }
            sendInput();
            return true;
        }
        @Override protected void onDraw(Canvas canvas) {
            float r=getWidth()/2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x821b2d39);
            canvas.drawCircle(r,r,r,paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(held?0xcc57eee0:0x80ffffff);
            paint.setStrokeWidth(Math.max(2,r*.025f));
            canvas.drawCircle(r,r,r*.976f,paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(held?0xff34d8c8:0xc9e9f2f5);
            canvas.drawCircle(r+x*r*.62f/32767,r+y*r*.62f/32767,r*.37f,paint);
        }
    }
}
