// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.view.*;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicReference;

/** Exercise the same split-touch dispatch and controller state read by the game process. */
public final class VirtualPadCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) {super.onCreate(args);start();}
    private static View child(VirtualPad pad,String key) {
        for(int i=0;i<pad.getChildCount();i++) {
            View v=pad.getChildAt(i);
            if(key.equals(v.getContentDescription()) || (v instanceof TextView &&
                    key.contentEquals(((TextView)v).getText()))) return v;
        }
        throw new AssertionError("missing "+key);
    }
    private static void check(boolean pass,String detail) {
        if(!pass) throw new AssertionError(detail);
    }
    private static void point(VirtualPad pad,long down,int action,String... buttons) {
        int n=buttons.length;
        MotionEvent.PointerCoords[] pos=new MotionEvent.PointerCoords[n];
        MotionEvent.PointerProperties[] props=new MotionEvent.PointerProperties[n];
        for(int i=0;i<n;i++) {
            props[i]=new MotionEvent.PointerProperties();props[i].id=i;
            props[i].toolType=MotionEvent.TOOL_TYPE_FINGER;
            View v=child(pad,buttons[i]);
            pos[i]=new MotionEvent.PointerCoords();
            pos[i].x=v.getX()+v.getWidth()*(buttons[i].equals("左摇杆")?.9f:.5f);
            pos[i].y=v.getY()+v.getHeight()*(buttons[i].equals("右摇杆")?.1f:.5f);
            pos[i].pressure=1;pos[i].size=1;
        }
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,n,props,pos,
                0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
        try {check(pad.dispatchTouchEvent(e),"unhandled input "+action);}
        finally {e.recycle();}
    }
    @Override public void onStart() {
        Bundle output=new Bundle();
        try {
            Activity a=startActivitySync(new Intent(getTargetContext(),MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            AtomicReference<VirtualPad> ref=new AtomicReference<>();
            int[] events={0};
            runOnMainSync(()->{
                VirtualPad pad=new VirtualPad(a,1,1,false,()->events[0]++,a::finish);
                ref.set(pad);
                a.addContentView(pad,new ViewGroup.LayoutParams(-1,-1));
            });
            SystemClock.sleep(900);
            waitForIdleSync();
            AtomicReference<Throwable> fault=new AtomicReference<>();
            runOnMainSync(()->{
                try {
                    VirtualPad pad=ref.get();
                    check(pad.getChildCount()==20,"pad layout");
                    for(int i=0;i<pad.getChildCount();i++) {
                        View v=pad.getChildAt(i);
                        check(v.getWidth()>0 && v.getLeft()>=0 && v.getTop()>=0 &&
                                v.getRight()<=pad.getWidth() && v.getBottom()<=pad.getHeight(),"clipped button "+i+" "+v.getWidth()+"x"+v.getHeight()+" at "+v.getX()+","+v.getY());
                    }
                    long t=SystemClock.uptimeMillis();
                    point(pad,t,MotionEvent.ACTION_DOWN,"左摇杆");
                    point(pad,t,MotionEvent.ACTION_POINTER_DOWN|(1<<8),"左摇杆","右摇杆");
                    point(pad,t,MotionEvent.ACTION_POINTER_DOWN|(2<<8),"左摇杆","右摇杆","A");
                    point(pad,t,MotionEvent.ACTION_POINTER_DOWN|(3<<8),"左摇杆","右摇杆","A","ZR");
                    check(pad.lx(0)>32000 && pad.ry(0)<-32000,"stick directions");
                    check(pad.touch==(VirtualPad.A|VirtualPad.ZR),"combination");
                    point(pad,t,MotionEvent.ACTION_POINTER_UP|(3<<8),"左摇杆","右摇杆","A","ZR");
                    check(pad.touch==VirtualPad.A,"release ZR only");
                    point(pad,t,MotionEvent.ACTION_CANCEL,"左摇杆","右摇杆","A");
                    check(pad.touch==0 && pad.lx(550)==550 && pad.ry(880)==880,"cancel and hardware fallback");
                    point(pad,t,MotionEvent.ACTION_DOWN,"+");
                    child(pad,"隐藏").performClick();
                    check(pad.getChildCount()==2 && pad.touch==0,"hidden input reset");
                    child(pad,"手柄").performClick();
                    check(pad.getChildCount()==20 && events[0]>=8,"restored pad");
                } catch(Throwable error){fault.set(error);}
            });
            if(fault.get()!=null) throw fault.get();
            output.putString("stream","PASS game pad: both sticks + A + ZR, independent release, cancel, hardware fallback, hide/show");
            finish(Activity.RESULT_OK,output);
        } catch(Throwable error) {
            output.putString("stream",android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED,output);
        }
    }
}
