// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.BatteryManager;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Android entry and recovery screen. NRO selection still uses the original hbmenu. */
final class HorizonHome extends LinearLayout {
    interface Actions {
        void open(int index);
        void document();
        void folder();
        void cloud();
        void forget(GameTitle game);
        void update(GameTitle game);
        void systemMenu();
        void tools();
        void report();
    }
    private final Actions actions;
    private final HomeFeedback feedback;
    private final MenuResources resources;
    private boolean deciding;
    void cue(int type) { feedback.play(type); }
    void close() { feedback.close(); }
    private LinearLayout row;
    private HorizontalScrollView rail;
    private TextView title,detail,battery;
    private ImageView chargeIcon;
    private View update;
    private final List<ImageView> tiles=new ArrayList<>();
    private final List<String> names=new ArrayList<>();
    private final List<Integer> ids=new ArrayList<>();
    private final List<Bitmap> art=new ArrayList<>();
    private int gap,side,current,unit;
    private List<GameTitle> games;
    private boolean dark;
    private int ink,aqua,neutral,paper,button;
    private int dp(int value) { return Math.round(value*getResources().getDisplayMetrics().density); }
    // Use the short side as the design scale so phone and tablet layouts share the same proportions.
    private int u(int value) { return Math.round(unit*value/720f); }

    private GradientDrawable shape(int color,int radius) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radius);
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
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX,Math.max(dp(11),u(size)));
        text.setTextColor(color);
        text.setSingleLine(true);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if(bold) text.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return text;
    }
    private ImageView picture(Bitmap image,String hint) {
        ImageView v=new ImageView(getContext());
        v.setContentDescription(hint);
        v.setImageBitmap(image);
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        return v;
    }
    private void tap(View v,Runnable run) {
        v.setFocusable(true);
        v.setSoundEffectsEnabled(false);
        v.setOnClickListener(btn->run.run());
        v.setOnFocusChangeListener((view,focus)->{
            view.animate().scaleX(focus?1.08f:1).scaleY(focus?1.08f:1).setDuration(110).start();
            view.setBackground(focus?shape(dark?0xff165652:0xffc3f3ed,u(16)):null);
        });
    }
    private View shortcut(LinearLayout dock,String caption,int type,int color,Runnable run) {
        LinearLayout group=line();
        group.setOrientation(VERTICAL);
        group.setGravity(Gravity.CENTER);
        group.setContentDescription(type==HomeArt.UPDATE?"带更新启动":caption);
        ImageView icon=picture(resources.available && type==HomeArt.UPDATE?
                resources.mask("IcoGameCardIn_64",color):HomeArt.glyph(type,color),null);
        int pad=u(18);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setPadding(pad,pad,pad,pad);
        icon.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4478e9de),shape(button,u(48)),null));
        icon.setElevation(Math.max(1,u(2)));
        group.addView(icon,new LayoutParams(u(78),u(78)));
        TextView text=label(caption,18,ink,false);
        text.setGravity(Gravity.CENTER);
        group.addView(text,new LayoutParams(-1,u(32)));
        tap(group,()->{
            cue(type==HomeArt.SETTINGS?HomeFeedback.SETTINGS:HomeFeedback.OK);
            if(resources.available && type==HomeArt.SETTINGS)
                group.startAnimation(resources.motion("RdtBtnSet_DecideTouch",false));
            run.run();
        });
        dock.addView(group,new LayoutParams(Math.min(u(127),getResources().getDisplayMetrics().widthPixels/8),u(126)));
        return group;
    }
    private View command(LinearLayout foot,String key,String caption,Runnable action) {
        LinearLayout box=line();
        box.setPadding(u(18),0,u(12),0);
        TextView k=label(key,20,paper,true);
        k.setBackground(shape(ink,u(20)));
        k.setGravity(Gravity.CENTER);
        if(resources.available && "+".equals(key))
            box.addView(picture(resources.mask("IcoBtnPlusRev_24",ink),null),new LayoutParams(u(29),u(29)));
        else box.addView(k,new LayoutParams(u(29),u(29)));
        TextView text=label(caption,22,ink,true);
        text.setPadding(u(11),0,0,0);
        box.addView(text);
        tap(box,action);
        foot.addView(box,new LayoutParams(-2,-1));
        return box;
    }
    HorizonHome(Context c,Actions callbacks) {
        super(c);
        actions=callbacks;
        resources=new MenuResources(c);
        feedback=new HomeFeedback(this,resources.available);
        setOrientation(VERTICAL);
        dark=c.getSharedPreferences("desktop",0).getBoolean("dark",false);
        int w=dp(c.getResources().getConfiguration().screenWidthDp);
        int h=dp(c.getResources().getConfiguration().screenHeightDp);
        unit=Math.min(h,Math.round(w*.68f));
        gap=Math.max(dp(16),Math.min(w/20,u(80)));
        side=u(264);
        build();
    }
    private void build() {
        removeAllViews();
        tiles.clear();
        ink=dark?0xfff1f4f7:0xff273038;
        aqua=dark?0xff41e6cf:0xff008d87;
        neutral=dark?0xffc5cbd2:0xff454e56;
        paper=dark?0xff25272b:0xfff2f3f5;
        button=dark?0xff3a3e44:Color.WHITE;
        setBackgroundColor(paper);
        LinearLayout head=line();
        head.setPadding(gap,0,gap,0);
        ImageView avatar=picture(HomeArt.profile(),"系统信息");
        avatar.setSoundEffectsEnabled(false);
        avatar.setBackground(shape(button,u(35)));
        avatar.setClipToOutline(true);
        avatar.setElevation(u(2));
        avatar.setOnClickListener(v->{cue(HomeFeedback.OK);settings();});
        head.addView(avatar,new LayoutParams(u(58),u(58)));
        TextView name=label("HNR",23,ink,true);
        name.setLetterSpacing(.055f);
        name.setPadding(u(15),0,0,0);
        head.addView(name,new LayoutParams(0,-2,1));
        TextClock time=new TextClock(getContext());
        time.setFormat12Hour("HH:mm");
        time.setFormat24Hour("HH:mm");
        time.setTextColor(ink);
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX,u(28));
        time.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        head.addView(time);
        battery=label("",21,ink,false);
        battery.setPadding(u(28),0,u(9),0);
        head.addView(battery);
        chargeIcon=new ImageView(getContext());
        head.addView(chargeIcon,new LayoutParams(u(42),u(22)));
        ImageView theme=picture(HomeArt.glyph(dark?HomeArt.SUN:HomeArt.MOON,ink),dark?"切换浅色":"切换深色");
        theme.setPadding(u(15),u(15),u(15),u(15));
        tap(theme,this::switchTheme);
        LayoutParams themeSize=new LayoutParams(u(60),u(60));
        themeSize.setMarginStart(u(15));
        head.addView(theme,themeSize);
        addView(head,new LayoutParams(-1,u(111)));
        addView(new View(getContext()),new LayoutParams(-1,0,1));
        title=label("",28,aqua,true);
        title.setPadding(0,0,0,0);
        title.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout heading=new FrameLayout(getContext());
        heading.setPadding(gap,0,gap,0);
        heading.addView(title,new FrameLayout.LayoutParams(-2,-1));
        addView(heading,new LayoutParams(-1,u(51)));
        rail=new HorizontalScrollView(getContext());
        rail.setHorizontalScrollBarEnabled(false);
        rail.setSoundEffectsEnabled(false);
        rail.setOnScrollChangeListener((v,x,y,oldX,oldY)->alignTitle());
        rail.setOverScrollMode(OVER_SCROLL_NEVER);
        rail.setFocusable(true);
        rail.setFocusableInTouchMode(true);
        rail.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        row=line();
        row.setPadding(gap,0,gap,0);
        rail.addView(row,new FrameLayout.LayoutParams(-2,-1));
        addView(rail,new LayoutParams(-1,side+u(16)));
        addView(new View(getContext()),new LayoutParams(-1,0,1));
        LinearLayout dock=line();
        dock.setGravity(Gravity.CENTER);
        shortcut(dock,"全部软件",HomeArt.GRID,0xffea5269,this::library);
        shortcut(dock,"导入",HomeArt.ADD,0xfff6a323,actions::document);
        shortcut(dock,"游戏目录",HomeArt.FOLDER,0xff0cb2a0,actions::folder);
        shortcut(dock,"网盘游戏",HomeArt.CLOUD,0xff3284ef,actions::cloud);
        shortcut(dock,"原生桌面",HomeArt.PAD,0xff189fdd,actions::systemMenu);
        update=shortcut(dock,"带更新",HomeArt.UPDATE,0xff1baf8d,()->{
            GameTitle g=original();
            if(g!=null) actions.update(g);
        });
        shortcut(dock,"报告",HomeArt.REPORT,0xff7975df,actions::report);
        shortcut(dock,"系统设置",HomeArt.SETTINGS,neutral,this::settings);
        addView(dock,new LayoutParams(-1,u(132)));
        addView(new View(getContext()),new LayoutParams(-1,0,.65f));
        View rule=new View(getContext());
        rule.setBackgroundColor(dark?0xff626468:0xffb4bac1);
        LayoutParams margins=new LayoutParams(-1,Math.max(1,u(1)));
        margins.setMargins(gap*2/3,0,gap*2/3,0);
        addView(rule,margins);
        LinearLayout foot=line();
        foot.setPadding(gap,0,gap,0);
        foot.addView(picture(HomeArt.glyph(HomeArt.PAD,ink),null),new LayoutParams(u(47),u(47)));
        detail=label("正在读取程序库…",19,neutral,false);
        detail.setPadding(u(17),0,u(8),0);
        detail.setOnClickListener(v->actions.report());
        foot.addView(detail,new LayoutParams(0,-2,1));
        command(foot,"+","选项",this::options);
        command(foot,"A","启动",this::launch);
        addView(foot,new LayoutParams(-1,u(80)));
        rail.setOnKeyListener((v,key,event)->{
            if(tiles.isEmpty()) return false;
            boolean move=key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_RIGHT;
            boolean accept=key==KeyEvent.KEYCODE_BUTTON_A || key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_DPAD_CENTER;
            boolean more=key==KeyEvent.KEYCODE_BUTTON_START || key==KeyEvent.KEYCODE_BUTTON_X;
            if(event.getAction()==KeyEvent.ACTION_DOWN) {
                if(move) step(key==KeyEvent.KEYCODE_DPAD_LEFT?-1:1);
                if(accept && event.getRepeatCount()==0) launch(true);
                if(more && event.getRepeatCount()==0) options();
            }
            return move || accept || more;
        });
        for(int i=0;i<art.size();i++) tile(i);
        refreshStatus();
        select(current);
        rail.requestFocus();
    }

    void refreshStatus() {
        int charge=getContext().getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        boolean valid=charge>=0 && charge<=100;
        battery.setText(valid?charge+"%":"");
        chargeIcon.setVisibility(valid?VISIBLE:GONE);
        if(!valid) return;
        Bitmap icon=Bitmap.createBitmap(84,44,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(icon);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(ink);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4);
        if(resources.available)
            canvas.drawBitmap(resources.mask("IcoBattM_64",ink),null,new Rect(0,0,84,44),null);
        else canvas.drawRoundRect(3,3,73,41,6,6,p);
        p.setStyle(Paint.Style.FILL);
        if(!resources.available) canvas.drawRoundRect(78,14,84,30,3,3,p);
        if(charge<=15)p.setColor(0xffee5252);
        canvas.drawRoundRect(9,9,9+58*charge/100f,35,2,2,p);
        chargeIcon.setImageBitmap(icon);
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(getContext(),dark?android.R.style.Theme_Material_Dialog_Alert:
                android.R.style.Theme_Material_Light_Dialog_Alert);
    }
    private void switchTheme() {
        dark=!dark;
        getContext().getSharedPreferences("desktop",0).edit().putBoolean("dark",dark).apply();
        build();
        cue(HomeFeedback.OK);
    }
    private static final String[] MODES={"标准 · 1×","兼容 · 1×"};
    private void graphics() {
        android.content.SharedPreferences prefs=getContext().getSharedPreferences("desktop",0);
        dialog().setTitle("游戏图形  ·  下次启动生效")
            .setSingleChoiceItems(MODES,prefs.getInt("graphics",0),(d,i)->{
                prefs.edit().putInt("graphics",i).apply();
                cue(HomeFeedback.OK);
                d.dismiss();
                notice(MODES[i]+"   ·   下次启动游戏生效");
            }).setNegativeButton("取消",null).show();
    }
    private void settings() {
        String config=RunReport.configuration(getContext());
        ScrollView scroll=new ScrollView(getContext());
        LinearLayout list=line();
        list.setOrientation(VERTICAL);
        list.setPadding(dp(19),dp(6),dp(19),dp(10));
        list.setBackgroundColor(paper);
        scroll.addView(list);
        TextView info=label(config+"\n当前桌面    HNR     ·     qlaunch 为试运行入口",20,neutral,false);
        info.setSingleLine(false);
        info.setMaxLines(4);
        info.setPadding(dp(8),dp(10),dp(8),dp(12));
        list.addView(info,new LayoutParams(-1,-2));
        AlertDialog panel=dialog().setTitle("系统设置    ·    HNR 0.30").setView(scroll)
                .setNegativeButton("关闭",(d,i)->cue(HomeFeedback.BACK)).create();
        String[] captions={"菜单音效","按键触感","游戏震动","试听菜单音效","游戏图形","外观","导入密钥或固件","运行报告","开发工具"};
        String[] keys={"sound","haptic","rumble"};
        for(int i=0;i<captions.length;i++) {
            final int choice=i;
            LinearLayout item=line();
            item.setPadding(dp(9),0,dp(9),0);
            item.addView(label(captions[i],22,ink,true),new LayoutParams(0,-2,1));
            TextView value=label(i<3?(feedback.enabled(keys[i])?"开启":"关闭"):i==5?(dark?"深色":"浅色"):
                    i==4?MODES[getContext().getSharedPreferences("desktop",0).getInt("graphics",0)]:
                    i==3?(resources.available?"qlaunch":"HNR"):"›",22,aqua,true);
            item.addView(value);
            tap(item,()->{
                if(choice<3) {
                    String key=keys[choice];
                    feedback.toggle(key);
                    value.setText(feedback.enabled(key)?"开启":"关闭");
                    return;
                }
                if(choice==3) {
                    Toast.makeText(getContext(),feedback.preview(),Toast.LENGTH_SHORT).show();
                    return;
                }
                panel.dismiss();
                cue(HomeFeedback.DIALOG);
                switch(choice) {
                    case 4:graphics();break;
                    case 5:switchTheme();break;
                    case 6:actions.document();break;
                    case 7:actions.report();break;
                    case 8:actions.tools();break;
                }
            });
            list.addView(item,new LayoutParams(-1,Math.max(dp(43),u(61))));
            View rule=new View(getContext());
            rule.setBackgroundColor(dark?0xff46484c:0xffd7dbdf);
            list.addView(rule,new LayoutParams(-1,1));
        }
        panel.show();
        panel.getWindow().setBackgroundDrawable(shape(paper,dp(14)));
    }
    private void library() {
        if(ids.isEmpty()) return;
        GridView grid=new GridView(getContext());
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(Math.max(dp(90),u(142)));
        int space=dp(12);
        grid.setPadding(space,space,space,space);
        grid.setHorizontalSpacing(space);
        grid.setVerticalSpacing(space);
        grid.setAdapter(new BaseAdapter() {
            public int getCount() {return art.size();}
            public Object getItem(int i){return names.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View old,ViewGroup parent) {
                LinearLayout cell=line();
                cell.setOrientation(VERTICAL);
                cell.setGravity(Gravity.CENTER);
                int s=Math.max(dp(84),u(130));
                cell.addView(picture(art.get(i),names.get(i)),new LayoutParams(s,s));
                cell.addView(label(names.get(i),17,ink,false));
                return cell;
            }
        });
        AlertDialog panel=dialog().setTitle("全部软件").setView(grid).setNegativeButton("返回",null).create();
        grid.setOnItemClickListener((p,v,i,id)->{panel.dismiss(); select(i); launch();});
        panel.show();
        panel.getWindow().setBackgroundDrawable(shape(paper,dp(14)));
        panel.getWindow().setLayout((int)(getWidth()*.86f),(int)(getHeight()*.92f));
    }

    void populate(List<CatalogProgram> programs,ArrayAdapter<String> labels,Set<String> bundled,List<GameTitle> games) {
        row.removeAllViews();
        names.clear(); ids.clear(); tiles.clear(); art.clear();
        this.games=games;
        for(int i=0;i<games.size();i++) {
            GameTitle game=games.get(i);
            addTile(-2-i,game.title,HomeArt.game(game,games.size()>48));
        }
        addTile(-1,"Homebrew Menu",HomeArt.menuCover());
        for(boolean priority:new boolean[]{true,false}) for(int i=0;i<programs.size();i++) {
            CatalogProgram program=programs.get(i);
            if(priority!=HbMenuView.EDIZON.equals(program.id)) continue;
            String title=labels.getItem(i);
            addTile(i,title,HbMenuView.homeIcon(program,title,bundled.contains(program.id)));
        }
        refreshStatus();
        select(current);
        rail.requestFocus();
    }
    private void addTile(int index,String name,Bitmap icon) {
        ids.add(index); names.add(name); art.add(icon);
        tile(ids.size()-1);
    }
    private void tile(int i) {
        ImageView v=picture(art.get(i),names.get(i));
        int border=u(8);
        v.setPadding(border,border,border,border);
        v.setSoundEffectsEnabled(false);
        v.setOnClickListener(btn->{ if(current==i) launch(); else move(i); });
        v.setOnLongClickListener(btn->{select(i);options();return true;});
        LayoutParams lp=new LayoutParams(side,side);
        lp.setMarginEnd(u(3));
        row.addView(v,lp);
        tiles.add(v);
    }
    private void launch() { launch(false); }
    private void launch(boolean key) {
        if(ids.isEmpty() || deciding) return;
        cue(HomeFeedback.LAUNCH);
        if(!resources.available) { actions.open(ids.get(current)); return; }
        deciding=true;
        View tile=tiles.get(current);
        android.view.animation.Animation motion=resources.motion("RdtBtnIconGame_Decide"+(key?"Key":"Touch"),false);
        tile.startAnimation(motion);
        postDelayed(()->{
            deciding=false;
            if(isShown() && hasWindowFocus() && current<tiles.size() && tiles.get(current)==tile)
                actions.open(ids.get(current));
        },motion.getDuration());
    }
    private void move(int index) {
        if(index<0 || index>=tiles.size() || index==current) return;
        select(index);
        cue(HomeFeedback.MOVE);
        ImageView active=tiles.get(current);
        active.setScaleX(.98f);
        active.setScaleY(.98f);
        active.animate().scaleX(1).scaleY(1).setDuration(140).start();
    }
    private void alignTitle() {
        if(tiles.isEmpty() || title.getWidth()==0) return;
        float center=tiles.get(current).getLeft()+side/2f-rail.getScrollX();
        float left=Math.max(gap,Math.min(center-title.getWidth()/2f,getWidth()-gap-title.getWidth()));
        title.setTranslationX(left-gap);
    }
    private GameTitle original() {
        if(ids.isEmpty() || ids.get(current)>-2) return null;
        GameTitle game=games.get(-2-ids.get(current));
        return game.source==null?null:game;
    }
    private void options() {
        cue(HomeFeedback.OK);
        GameTitle game=original();
        if(game!=null) actions.forget(game);
        else if(!ids.isEmpty()) dialog().setTitle(names.get(current))
                .setItems(new String[]{"启动","查看运行报告"},(d,i)->{if(i==0) launch();else actions.report();}).show();
    }
    void select(int index) {
        if(tiles.isEmpty()) return;
        current=Math.max(0,Math.min(tiles.size()-1,index));
        title.setText(names.get(current));
        title.post(this::alignTitle);
        int id=ids.get(current);
        if(id<=-2) {
            GameTitle game=games.get(-2-id);
            detail.setText(game.format+(GameFolder.scanned(game)?"   游戏目录":game.source!=null?"   原始文件":game.builtIn?"   内置游戏":"   本机自制程序"));
        } else detail.setText(id==-1?"hbmenu 3.6.1":"由原版 hbmenu 启动");
        update.setVisibility(original()==null?GONE:VISIBLE);
        for(int i=0;i<tiles.size();i++) {
            ImageView v=tiles.get(i);
            boolean focus=i==current;
            GradientDrawable bg=shape(paper,u(9));
            if(focus) bg.setStroke(Math.max(2,u(5)),dark?0xff35e5d3:0xff00bdb1);
            v.setBackground(bg);
            v.setSelected(focus);
            v.setElevation(focus?u(3):0);
        }
        rail.post(()->{
            if(tiles.isEmpty()) return;
            ImageView active=tiles.get(current);
            int left=active.getLeft()-gap, right=active.getRight()+gap-rail.getWidth();
            rail.smoothScrollTo(Math.min(left,Math.max(rail.getScrollX(),right)),0);
            alignTitle();
        });
    }
    void step(int delta) { move(current+delta); }
    void notice(String text) { detail.setText(text); }
}
