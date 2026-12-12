// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.view.*;
import android.widget.*;

final class PlayerPanel {
    private final Context c;
    private final Runnable changed;
    private final boolean dark;
    private final int ink,accent,paper,soft;
    private final float scale;
    private int avatar;
    private final ImageView[] options=new ImageView[8];
    private final ImageView face;
    private final EditText name;
    private final AlertDialog dialog;

    PlayerPanel(Context context,boolean dark,Runnable changed) {
        c=context;this.changed=changed;this.dark=dark;
        ink=dark?Color.WHITE:0xff263341;accent=dark?0xff46dfca:0xff00847b;
        paper=dark?0xff25272b:0xfffafbfc;soft=dark?0xff353a42:0xffedf1f4;
        scale=Math.min(c.getResources().getDisplayMetrics().heightPixels/350f,c.getResources().getDisplayMetrics().widthPixels/675f);
        int current=Players.current(c);
        LinearLayout panel=column();
        panel.setPadding(u(24),u(12),u(24),u(12));
        LinearLayout bar=line();
        bar.addView(label("用户资料",21,ink),new LinearLayout.LayoutParams(0,-2,1));
        TextView close=action("返回",false);bar.addView(close,u(78),u(37));
        panel.addView(bar,-1,u(44));
        LinearLayout body=line();
        LinearLayout users=column();
        int count=Players.count(c);
        for(int i=0;i<count;i++) {
            int id=i;
            LinearLayout user=line();
            user.setPadding(u(7),0,u(7),0);
            ImageView img=new ImageView(c);
            img.setImageBitmap(Players.avatar(Players.portrait(c,id)));
            user.addView(img,u(31),u(31));
            TextView text=label("   "+Players.name(c,id),15,id==current?accent:ink);
            user.addView(text,new LinearLayout.LayoutParams(0,-2,1));
            if(id==current) { user.setBackground(shape(soft,11));user.addView(label("✓",16,accent)); }
            user.setFocusable(true);
            user.setOnClickListener(v->choose(id));
            users.addView(user,-1,u(45));
        }
        TextView add=action("＋  新增用户",false);
        users.addView(add,-1,u(40));
        ScrollView scroll=new ScrollView(c);scroll.addView(users);
        body.addView(scroll,u(164),-1);
        LinearLayout editor=column();
        editor.setPadding(u(26),0,0,0);
        LinearLayout row=line();
        face=new ImageView(c);face.setContentDescription("当前头像");
        row.addView(face,u(76),u(76));
        name=new EditText(c);name.setTextColor(ink);name.setHintTextColor(accent);
        name.setContentDescription("昵称");name.setBackground(shape(soft,12));name.setPadding(u(12),0,u(12),0);
        name.setHint("输入昵称");name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,u(19));
        name.setSingleLine(true);name.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(16)});
        LinearLayout.LayoutParams input=new LinearLayout.LayoutParams(0,u(54),1);
        input.setMarginStart(u(16));row.addView(name,input);
        editor.addView(row,-1,u(84));
        TextView caption=label("选择头像",14,accent);
        editor.addView(caption,-1,u(26));
        LinearLayout portraits=line();
        for(int i=0;i<8;i++) {
            final int icon=i;
            ImageView v=options[i]=new ImageView(c);
            v.setImageBitmap(Players.avatar(i));
            v.setContentDescription("头像 "+(i+1));v.setFocusable(true);
            v.setPadding(u(4),u(4),u(4),u(4));
            v.setOnClickListener(b->select(icon));
            portraits.addView(v,u(45),u(45));
        }
        editor.addView(portraits,-1,u(53));
        editor.addView(label("共享游戏库，每位用户单独保存游戏进度",13,ink),-1,u(36));
        TextView apply=action("保存资料",true);
        editor.addView(apply,-1,u(40));
        body.addView(editor,new LinearLayout.LayoutParams(0,-1,1));
        panel.addView(body,-1,u(247));
        ScrollView page=new ScrollView(c);page.addView(panel);
        dialog=new AlertDialog.Builder(c,dark?android.R.style.Theme_Material_Dialog_Alert:
                android.R.style.Theme_Material_Light_Dialog_Alert).setView(page).create();
        close.setOnClickListener(v->dialog.dismiss());
        panel.setFocusableInTouchMode(true);panel.requestFocus();
        name.setText(Players.name(c,current));select(Players.portrait(c,current));
        add.setOnClickListener(v->{
            name.setText("");name.requestFocus();select(count%8);
            apply.setText("创建并切换");add.setSelected(true);
        });
        apply.setOnClickListener(v->{
            String value=name.getText().toString().replaceAll("[\\p{Cntrl}\\p{Cf}]","").trim();
            if(value.isEmpty()) {name.setError("请填写昵称");return;}
            int id=add.isSelected()?count:current;
            for(int i=0;i<count;i++) if(i!=id && value.equalsIgnoreCase(Players.name(c,i))) {
                name.setError("已有同名用户");return;
            }
            if(Players.edit(c,id,value,avatar)) {dialog.dismiss();changed.run();}
            else Toast.makeText(c,"无法保存用户资料",Toast.LENGTH_SHORT).show();
        });
        dialog.show();
        Window w=dialog.getWindow();
        w.setBackgroundDrawable(shape(paper,16));w.setLayout(u(638),-2);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        panel.setAlpha(0);panel.setTranslationY(u(10));
        panel.animate().translationY(0).alpha(1f).setDuration(190).start();
    }
    private void choose(int id) {
        if(Players.choose(c,id)) {dialog.dismiss();changed.run();}
        else Toast.makeText(c,"无法切换用户",Toast.LENGTH_SHORT).show();
    }
    private int u(int v) {return Math.round(scale*v);}
    private GradientDrawable shape(int color,int r) {
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(u(r));return d;
    }
    private LinearLayout line(){LinearLayout l=new LinearLayout(c);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private LinearLayout column(){LinearLayout l=line();l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String value,int size,int color) {
        TextView v=new TextView(c);v.setText(value);v.setTextColor(color);v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);v.setGravity(Gravity.CENTER_VERTICAL);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,u(size));
        v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return v;
    }
    private TextView action(String value,boolean primary) {
        TextView v=label(value,15,primary?(dark?0xff15352f:Color.WHITE):accent);
        v.setBackground(shape(primary?accent:soft,18));v.setGravity(Gravity.CENTER);v.setFocusable(true);return v;
    }
    private void select(int value) {
        avatar=value;
        face.setImageBitmap(Players.avatar(avatar));
        face.setScaleX(.85f);face.setScaleY(.85f);face.animate().scaleX(1).scaleY(1).setDuration(160).start();
        for(int i=0;i<options.length;i++) {
            GradientDrawable d=shape(paper,28);
            if(i==value) d.setStroke(u(2),accent);
            options[i].setBackground(d);options[i].setSelected(i==value);
        }
    }
}
