// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/** Local emulator only. Exercise real error dialogs without using a game or device account. */
public final class ReportCheck extends Instrumentation {
    private MainActivity activity;
    private UiAutomation ui;
    @Override public void onCreate(Bundle args) {super.onCreate(args);start();}

    private void tap(String label) {
        long until=SystemClock.elapsedRealtime()+10000;
        while(SystemClock.elapsedRealtime()<until) {
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if(root!=null) for(AccessibilityNodeInfo v:root.findAccessibilityNodeInfosByText(label)) {
                if(label.contentEquals(v.getText()==null?"":v.getText()) && v.isEnabled() &&
                        v.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("Button unavailable: "+label);
    }

    private void checkCopy(String stage,String close) {
        tap("复制本次报告");
        ClipboardManager cb=activity.getSystemService(ClipboardManager.class);
        long until=SystemClock.elapsedRealtime()+10000;
        while(SystemClock.elapsedRealtime()<until) {
            SystemClock.sleep(100);
            ClipDescription d=cb.getPrimaryClipDescription();
            if(d==null || !"HNR 本次报告".contentEquals(d.getLabel())) continue;
            ClipData clip=cb.getPrimaryClip();
            if(clip==null) continue;
            String text=clip.getItemAt(0).getText().toString();
            if(!text.contains(stage)) continue;
            if(!text.contains("桌面启动 · HNR ") || text.contains("private-fixture"))
                throw new AssertionError("Unexpected report scope or private content");
            tap(close);  // copying must not dismiss the original dialog
            waitForIdleSync();
            return;
        }
        throw new AssertionError("Missing current stage: "+stage);
    }

    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            if(!"x86_64".equals(Build.SUPPORTED_ABIS[0])) throw new AssertionError("Emulator test only");
            String recent=RunReport.copyText("  桌面启动 · HNR old\nprivate-fixture\n  桌面启动 · HNR new\n"+
                    "content://test/private-fixture\nhttps://example.invalid/private-fixture\n"+
                    "/storage/emulated/0/private-fixture\nCookie: private-fixture\nheader_key = private-fixture\n"+
                    "0123456789abcdef0123456789abcdef\n本次错误");
            if(recent.contains("private-fixture") || recent.contains("0123456789abcdef") ||
                    !recent.contains("本次错误") || recent.contains("HNR old")) throw new AssertionError("Report redaction");
            activity=(MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            ui=getUiAutomation();
            waitForIdleSync();
            Uri unavailable=Uri.parse("content://org.hnr.invalid/private-fixture");
            runOnMainSync(()->activity.onActivityResult(3,Activity.RESULT_OK,new Intent().setData(unavailable)));
            checkCopy("导入失败 · 更新包错误","知道了");

            Method probe=MainActivity.class.getDeclaredMethod("checkNvn",GameTitle.class);
            probe.setAccessible(true);
            AtomicReference<Throwable> failed=new AtomicReference<>();
            runOnMainSync(()->{
                try {probe.invoke(activity,new GameTitle("fixture","private-fixture","XCI",unavailable));}
                catch(Exception e){failed.set(e);}
            });
            if(failed.get()!=null) throw failed.get();
            checkCopy("独立验证，非游戏首帧 · 无法读取本机游戏文件","返回桌面");

            runOnMainSync(()->activity.onActivityResult(2,Activity.RESULT_OK,
                    new Intent().putExtra("outcome","测试 · 显示窗口不可用").putExtra("frame",true)));
            checkCopy("■ 返回桌面 · 显示后异常停止","知道了");
            result.putString("stream","PASS import, NVN, abnormal return: copied latest stage, dialog stays open, filtered private data");
            finish(Activity.RESULT_OK,result);
        } catch(Throwable error) {
            result.putString("stream",android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
