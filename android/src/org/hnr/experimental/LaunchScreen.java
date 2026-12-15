// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** Covers the Surface while it has no visible content. The game owns the first-frame signal. */
final class LaunchScreen extends FrameLayout {
    final TextView status;
    private final float scale;
    private final LinearLayout body;
    private final ProgressBar progress;
    private final TextView back;
    private boolean fading;

    LaunchScreen(Context c,String title,Bitmap cover,boolean dark,Runnable exit) {
        super(c);
        scale=Math.min(c.getResources().getDisplayMetrics().heightPixels/380f,c.getResources().getDisplayMetrics().widthPixels/710f);
        int paper=dark?0xff20262e:0xfff3f5f7, ink=dark?0xfff7f8f9:0xff263240;
        int accent=dark?0xff40e2c8:0xff009b8d;
        GradientDrawable backdrop=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{dark?0xff183b40:0xffd7f5ef,paper,paper,dark?0xff1c3047:0xffe3ebfa});
        setBackground(backdrop);
        body=new LinearLayout(c);body.setOrientation(LinearLayout.VERTICAL);body.setGravity(Gravity.CENTER);
        ImageView icon=new ImageView(c);
        icon.setImageBitmap(cover==null?HomeArt.profile():cover);
        GradientDrawable clip=new GradientDrawable();
        clip.setColor(paper);clip.setCornerRadius(u(14));icon.setBackground(clip);icon.setClipToOutline(true);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);icon.setElevation(u(5));
        body.addView(icon,u(146),u(146));
        TextView caption=label(title,22,ink);
        caption.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        caption.setPadding(u(136),u(12),u(136),0);
        body.addView(caption,-1,u(55));
        status=label("正在读取游戏…",14,dark?0xffbdcbd6:0xff536572);
        body.addView(status,-1,u(32));
        progress=new ProgressBar(c,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));
        body.addView(progress,u(145),u(18));
        addView(body,new LayoutParams(-1,-2,Gravity.CENTER));
        back=label("返回",15,ink);
        GradientDrawable base=new GradientDrawable();base.setCornerRadius(u(18));
        base.setColor(dark?0x33ffffff:0xcfffffff);back.setBackground(base);back.setFocusable(true);
        back.setOnClickListener(v->exit.run());
        LayoutParams pos=new LayoutParams(u(78),u(36),Gravity.TOP|Gravity.END);
        pos.topMargin=u(15);pos.setMarginEnd(u(22));addView(back,pos);
        body.setTranslationY(u(12));body.setAlpha(.5f);
        body.animate().translationY(0).alpha(1).setDuration(220).start();
    }
    private TextView label(String value,int size,int color) {
        TextView t=new TextView(getContext());
        t.setSingleLine(true);t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);t.setTextColor(color);t.setText(value);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX,u(size));return t;
    }
    private int u(int v) {return Math.round(v*scale);}
    void showAgain(String message) {
        status.setText(message);
        if(!fading && getVisibility()==VISIBLE) return;
        animate().cancel();fading=false;setVisibility(VISIBLE);setAlpha(0f);
        animate().alpha(1).setDuration(170).start();
    }
    void progress(String message,int percent) {
        status.setText(message);
        progress.setIndeterminate(percent<0);
        if(percent>=0) progress.setProgress(percent);
    }
    void setPadExit(boolean active) { back.setVisibility(active?GONE:VISIBLE); }
    void reveal() {
        if(fading || getVisibility()!=VISIBLE) return;
        fading=true;animate().cancel();
        animate().alpha(0).setDuration(210).withEndAction(()->{
            if(fading) {setVisibility(GONE);fading=false;}
        }).start();
    }
}
