// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.*;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONException;
import org.json.JSONObject;

/** One guest applet request. Only the calling guest thread waits. */
final class GamePrompt {
    private final CountDownLatch finished=new CountDownLatch(1);
    private AlertDialog dialog;
    private String reply;
    int editor;

    String await(RetailActivity a) {
        try {
            while(!finished.await(500,TimeUnit.MILLISECONDS)) if(a.ending()) return null;
            return reply;
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            a.runOnUiThread(this::cancel);
            return null;
        }
    }

    void cancel() {
        if(dialog!=null) dialog.dismiss();
        else finished.countDown();
    }

    private static String value(JSONObject obj,String name,String fallback) {
        if(obj.isNull(name)) return fallback;
        String text=obj.optString(name,"");
        return text.trim().isEmpty()?fallback:text;
    }

    void show(RetailActivity a,String request,int cancelledEditor,Runnable release) {
        try {
            JSONObject obj=new JSONObject(request);
            String kind=obj.getString("kind");
            boolean input=kind.equals("input"), error=kind.equals("error");
            editor=input?obj.optInt("editor"):0;
            // Finalize may have crossed the asynchronous Calc call before the dialog was posted.
            if(editor>0 && editor<=cancelledEditor) {
                release.run();
                finished.countDown();
                return;
            }
            String title=value(obj,"title",input?"文字输入":"游戏消息");
            String message=value(obj,"message","");
            boolean dark=a.getIntent().getBooleanExtra("dark",false);
            AlertDialog.Builder panel=new AlertDialog.Builder(a,dark?
                    android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle((input?"游戏输入  ·  ":"游戏  ·  ")+title);
            if(!message.isEmpty()) panel.setMessage(message);
            EditText field=null;
            TextView hint=null;
            if(input) {
                field=editor(a,obj);
                LinearLayout body=new LinearLayout(a);
                int pad=Math.round(22*a.getResources().getDisplayMetrics().density);
                body.setPadding(pad,pad/3,pad,0);
                body.setOrientation(LinearLayout.VERTICAL);
                body.addView(field,-1,-2);
                hint=new TextView(a);
                hint.setTextSize(13);
                hint.setGravity(android.view.Gravity.END);
                hint.setTextColor(dark?0xffb8c6ca:0xff526168);
                body.addView(hint,-1,-2);
                panel.setView(body);
                String ok=value(obj,"ok","确定");
                panel.setPositiveButton("OK".equals(ok)?"确定":ok,null);
                panel.setNegativeButton("取消",null);
            } else if(kind.equals("question")) {
                panel.setPositiveButton("确定",(d,i)->reply="");
                panel.setNegativeButton("取消",null);
            } else {
                panel.setNegativeButton("关闭",null);
                if(error && obj.optBoolean("details")) panel.setPositiveButton("详情",(d,i)->reply="");
                if(error) panel.setNeutralButton("复制本次报告",null);
            }
            dialog=panel.create();
            dialog.setCanceledOnTouchOutside(false);
            dialog.setOnDismissListener(d->{ release.run(); finished.countDown(); });
            if(obj.optBoolean("password")) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            if(input) dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            dialog.show();
            if(error) dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v->RunReport.copyCurrent(a,v));
            if(field!=null) configureInput(field,hint,obj);
        } catch(JSONException | WindowManager.BadTokenException failure) {
            RunReport.event(a,"无法显示游戏提示 · "+failure.getClass().getSimpleName());
            release.run();
            finished.countDown();
        }
    }

    private EditText editor(RetailActivity a,JSONObject obj) throws JSONException {
        EditText field=new EditText(a);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setSaveEnabled(false);
        boolean multi=obj.optBoolean("lines") && !obj.optBoolean("password");
        int type=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        if(multi) type|=InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        if(obj.optBoolean("password")) type|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
        if(obj.optInt("mode")==1) type=InputType.TYPE_CLASS_NUMBER|(obj.optBoolean("password")?
                InputType.TYPE_NUMBER_VARIATION_PASSWORD:InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setInputType(type);
        field.setMaxLines(multi?4:1);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|
                (multi?EditorInfo.IME_ACTION_NONE:EditorInfo.IME_ACTION_DONE));
        field.setHint(value(obj,"guide","请输入文字"));
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(obj.getInt("max"))});
        if(!obj.isNull("initial")) field.setText(obj.optString("initial",""));
        field.setSelection(field.length());
        return field;
    }

    private void configureInput(EditText field,TextView hint,JSONObject obj) throws JSONException {
        Button submit=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        int min=obj.getInt("min"), flags=obj.optInt("invalid"), mode=obj.optInt("mode");
        int max=obj.getInt("max");
        Runnable validate=()->{
            boolean valid=allowed(field.getText(),mode,flags);
            int count=field.length();
            submit.setEnabled(valid && count>=min);
            hint.setText(!valid?"含有游戏不接受的字符":(count<min?"至少输入 "+min+" 个字符    ":"")+count+" / "+max);
        };
        field.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){ validate.run(); }
        });
        validate.run();
        submit.setOnClickListener(v->{reply=field.getText().toString();dialog.dismiss();});
        field.setOnEditorActionListener((v,action,event)->{
            if(action!=EditorInfo.IME_ACTION_DONE) return false;
            if(submit.isEnabled()) submit.performClick();
            return true;
        });
        field.requestFocus();
    }

    private static boolean allowed(CharSequence s,int mode,int flags) {
        for(int i=0;i<s.length();i++) {
            char c=s.charAt(i);
            boolean number=c>='0' && c<='9';
            if((mode==1 && !number && c!='.') || (mode==2 && c>127) || c==0) return false;
            if((mode==4 && (Character.UnicodeScript.of(c)==Character.UnicodeScript.HAN ||
                    Character.UnicodeScript.of(c)==Character.UnicodeScript.HANGUL ||
                    Character.UnicodeScript.of(c)==Character.UnicodeScript.HIRAGANA ||
                    Character.UnicodeScript.of(c)==Character.UnicodeScript.KATAKANA))) return false;
            if(((flags&2)!=0 && Character.isWhitespace(c)) || ((flags&4)!=0 && c=='@') ||
                    ((flags&8)!=0 && c=='%') || ((flags&16)!=0 && c=='/') ||
                    ((flags&32)!=0 && c=='\\') || ((flags&64)!=0 && number)) return false;
        }
        return true;
    }
}
