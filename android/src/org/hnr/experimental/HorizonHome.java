// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Android desktop. All NRO tiles delegate selection to the running hbmenu. */
final class HorizonHome extends LinearLayout {
    interface Actions {
        void open(int index);
        void document();
        void forget(GameTitle game);
        void tools();
        void report();
    }
    private final Actions actions;
    private final LinearLayout row;
    private final HorizontalScrollView rail;
    private final TextView title,detail,battery;
    private final List<ImageView> tiles=new ArrayList<>();
    private final List<String> names=new ArrayList<>();
    private final List<Integer> ids=new ArrayList<>();
    private final int gap,side;
    private int current;
    private List<GameTitle> games;
    private final int ink=0xff263645, aqua=0xff00847c, neutral=0xff607182;
    private int dp(int value) { return Math.round(value*getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int color,int radius) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    private LinearLayout line() {
        LinearLayout view=new LinearLayout(getContext());
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    private TextView label(String value,int size,int color,boolean bold) {
        TextView text=new TextView(getContext());
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setSingleLine(true);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if(bold) text.setTypeface(Typeface.DEFAULT_BOLD);
        return text;
    }
    private void action(LinearLayout bar,String caption,int color,int fill,Runnable run) {
        TextView v=label(caption,15,color,true);
        v.setGravity(Gravity.CENTER);
        v.setFocusable(true);
        v.setOnClickListener(button -> run.run());
        v.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x4445e5dc),shape(fill,24),null));
        v.setOnFocusChangeListener((view,focus)-> {
            view.setScaleX(focus?1.05f:1);
            view.setScaleY(focus?1.05f:1);
            view.setElevation(focus?dp(6):0);
        });
        int available=getResources().getConfiguration().screenWidthDp;
        LayoutParams lp=new LayoutParams(dp(Math.min(caption.length()>4?114:88,available/4-14)),dp(42));
        lp.setMargins(dp(6),0,dp(6),0);
        bar.addView(v,lp);
    }
    HorizonHome(Context c,Actions callbacks) {
        super(c);
        actions=callbacks;
        int w=getResources().getConfiguration().screenWidthDp;
        int h=getResources().getConfiguration().screenHeightDp;
        gap=dp(Math.max(12,Math.min(48,w/22)));
        side=dp(Math.max(104,Math.min(232,Math.min((int)(w/4.75f),(int)(h*.39f)))));
        setOrientation(VERTICAL);
        setBackgroundColor(0xfff5f7f9);
        setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout head=line();
        head.setPadding(gap,0,gap,0);
        TextView badge=label("H",21,Color.WHITE,true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(shape(aqua,24));
        head.addView(badge,new LayoutParams(dp(38),dp(38)));
        TextView brand=label("Horizon",21,ink,true);
        brand.setPadding(dp(12),0,0,0);
        head.addView(brand,new LayoutParams(0,-2,1));
        TextClock time=new TextClock(c);
        time.setFormat12Hour("HH:mm");
        time.setFormat24Hour("HH:mm");
        time.setTextColor(ink);
        time.setTextSize(18);
        time.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(time);
        battery=label("",15,neutral,false);
        battery.setPadding(dp(16),0,0,0);
        head.addView(battery);
        addView(head,new LayoutParams(-1,dp(h<430?52:74)));
        addView(new View(c),new LayoutParams(-1,0,1));
        title=label("程序库",h<430?19:24,aqua,true);
        title.setPadding(gap+dp(5),0,gap,0);
        addView(title);
        rail=new HorizontalScrollView(c);
        rail.setHorizontalScrollBarEnabled(false);
        rail.setOverScrollMode(OVER_SCROLL_NEVER);
        rail.setFocusable(true);
        rail.setFocusableInTouchMode(true);
        rail.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        row=line();
        row.setPadding(gap,0,gap,0);
        rail.addView(row,new FrameLayout.LayoutParams(-2,-1));
        addView(rail,new LayoutParams(-1,side+dp(30)));
        LinearLayout buttons=line();
        buttons.setGravity(Gravity.CENTER);
        action(buttons,"＋  导入",aqua,0xffdff3ef,actions::document);
        action(buttons,"工具",ink,0xffe6ebef,actions::tools);
        action(buttons,"报告",ink,0xffe6ebef,actions::report);
        action(buttons,"启动",Color.WHITE,aqua,()->{ if(!ids.isEmpty()) actions.open(ids.get(current)); });
        addView(buttons,new LayoutParams(-1,dp(h<430?50:80)));
        addView(new View(c),new LayoutParams(-1,0,1));
        View rule=new View(c);
        rule.setBackgroundColor(0xffd4dce1);
        LayoutParams margins=new LayoutParams(-1,dp(1));
        margins.setMargins(gap,0,gap,0);
        addView(rule,margins);
        LinearLayout foot=line();
        foot.setPadding(gap,0,gap,0);
        detail=label("正在读取程序库…",14,neutral,false);
        foot.addView(detail,new LayoutParams(0,-2,1));
        if(w>=600) foot.addView(label("◀  ▶   选择       A   启动",14,ink,true));
        addView(foot,new LayoutParams(-1,dp(h<430?36:59)));
        rail.setOnKeyListener((v,key,event)->{
            if (tiles.isEmpty()) return false;
            boolean move=key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_RIGHT;
            boolean accept=key==KeyEvent.KEYCODE_BUTTON_A || key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_DPAD_CENTER;
            if(event.getAction()==KeyEvent.ACTION_DOWN) {
                if(move) select(current+(key==KeyEvent.KEYCODE_DPAD_LEFT?-1:1));
                if(accept && event.getRepeatCount()==0) actions.open(ids.get(current));
            }
            return move || accept;
        });
    }

    void populate(List<CatalogProgram> programs,ArrayAdapter<String> labels,Set<String> bundled,List<GameTitle> games) {
        row.removeAllViews();
        names.clear(); ids.clear(); tiles.clear();
        this.games=games;
        for (int i=0;i<games.size();i++) {
            GameTitle game=games.get(i);
            addTile(-2-i,game.title,game.cover(getContext()));
        }
        addTile(-1,"Homebrew Menu",HbMenuView.icon("hbmenu"));
        for(boolean priority:new boolean[]{true,false}) for(int i=0;i<programs.size();i++) {
            CatalogProgram program=programs.get(i);
            if(priority!=HbMenuView.EDIZON.equals(program.id)) continue;
            String title=labels.getItem(i);
            addTile(i,title,HbMenuView.homeIcon(program,title,bundled.contains(program.id)));
        }
        int charge=((BatteryManager)getContext().getSystemService(Context.BATTERY_SERVICE))
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        battery.setText(charge>=0 && charge<=100?charge+"%":"");
        select(current);
        rail.requestFocus();
    }

    private void addTile(int index,String name,Bitmap icon) {
        int i=tiles.size();
        ImageView v=new ImageView(getContext());
        v.setImageBitmap(icon);
        v.setContentDescription(name);
        v.setPadding(dp(6),dp(6),dp(6),dp(6));
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        v.setClipToOutline(true);
        v.setOnClickListener(btn->{
            if(current==i) actions.open(index);
            else select(i);
        });
        if(index<=-2 && games.get(-2-index).source!=null) {
            GameTitle title=games.get(-2-index);
            v.setOnLongClickListener(btn->{ actions.forget(title); return true; });
        }
        LayoutParams lp=new LayoutParams(side,side);
        lp.setMarginEnd(dp(6));
        row.addView(v,lp);
        ids.add(index); names.add(name); tiles.add(v);
    }

    void select(int index) {
        if(tiles.isEmpty())return;
        current=Math.max(0,Math.min(tiles.size()-1,index));
        title.setText(names.get(current));
        int id=ids.get(current);
        if (id<=-2) {
            GameTitle game=games.get(-2-id);
            detail.setText(game.format+(game.source!=null?"   /   原文件   ·   长按更新或移除":game.builtIn?"   /   内置自制游戏":"   /   本机自制程序"));
        } else detail.setText(id==-1?"hbl.nsp   /   hbmenu 3.6.1":"由原版 hbmenu 启动");
        for(int i=0;i<tiles.size();i++) {
            ImageView v=tiles.get(i);
            boolean focus=i==current;
            GradientDrawable bg=shape(0xfff5f7f9,11);
            if(focus) bg.setStroke(dp(3),0xff00b9ad);
            v.setBackground(bg);
            v.setSelected(focus);
            v.setElevation(focus?dp(4):0);
        }
        rail.post(() -> {
            ImageView active=tiles.get(current);
            int left=active.getLeft()-gap, right=active.getRight()+gap-rail.getWidth();
            rail.smoothScrollTo(Math.min(left,Math.max(rail.getScrollX(),right)),0);
        });
    }
    void step(int delta) { select(current+delta); }
    void notice(String text) { detail.setText(text); }
}
