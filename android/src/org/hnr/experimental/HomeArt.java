// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.graphics.*;
import java.util.Random;

/** Artwork for the HNR desktop. Coordinates are in a 320-unit square. */
final class HomeArt {
    static final int ADD=0, GRID=1, UPDATE=2, REPORT=3, SETTINGS=4, PAD=5, MOON=6, SUN=7, FOLDER=8, CLOUD=9;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Bitmap bitmap;
    private final Canvas c;

    private HomeArt(int side) {
        bitmap=Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888);
        c=new Canvas(bitmap);
        c.scale(side/320f,side/320f);
    }
    private void fill(int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        p.setShader(null);
    }
    private void sky(int top,int bottom) {
        fill(Color.WHITE);
        p.setShader(new LinearGradient(100,0,220,320,top,bottom,Shader.TileMode.CLAMP));
        c.drawPaint(p);
        p.setShader(null);
    }
    private void disc(float x,float y,float radius,int color) {
        fill(color);
        c.drawCircle(x,y,radius,p);
    }
    private void poly(int color,float... xy) {
        fill(color);
        Path path=new Path();
        path.moveTo(xy[0],xy[1]);
        for(int i=2;i<xy.length;i+=2) path.lineTo(xy[i],xy[i+1]);
        path.close();
        c.drawPath(path,p);
    }
    private void text(String value,float x,float y,float size,int color) {
        fill(color);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-black",Typeface.NORMAL));
        p.setTextSize(size);
        c.drawText(value,x,y,p);
    }
    private void tile(float x,float y,int color,String n) {
        fill(0x300d0e31);
        c.drawRoundRect(x,y+7,x+83,y+90,12,12,p);
        fill(color);
        c.drawRoundRect(x,y,x+83,y+83,12,12,p);
        text(n,x+41.5f,y+55,n.length()==1?41:34,0xcaffffff);
    }
    private void numbers() {
        sky(0xffffdb71,0xffff754a);
        c.save();
        c.rotate(-13,160,160);
        int[] colors={0xffef6943,0xffffaf35,0xffe44954,0xffff9642,0xffed5442};
        for(int y=0;y<4;y++) for(int x=0;x<4;x++)
            tile(-25+x*96,-25+y*96,colors[(x+3*y)%5],""+(2<<((x*2+y)%6)));
        c.restore();
        c.save();
        c.rotate(-6,160,160);
        fill(0x550f102d);
        c.drawRoundRect(25,106,295,232,22,22,p);
        fill(0xfffffcf1);
        c.drawRoundRect(25,96,295,222,22,22,p);
        text("2048",160,190,95,0xff472634);
        c.restore();
    }
    private void orbit() {
        sky(0xff100f30,0xff4040ac);
        Random stars=new Random(45);
        for(int i=0;i<125;i++) disc(stars.nextInt(320),stars.nextInt(320),.4f+stars.nextFloat()*1.4f,0x99f7eeff);
        c.save();
        c.rotate(-22,207,99);
        fill(Color.WHITE);
        p.setShader(new LinearGradient(200,16,202,201,new int[]{0xffffe6a1,0xffff725b,0xffad3481,0x001c1852},null,Shader.TileMode.CLAMP));
        c.drawCircle(207,99,91,p);
        fill(0xff91f4dc); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(6);
        c.drawArc(56,69,358,133,354,190,false,p);
        p.setColor(0x8891f4dc);p.setStrokeWidth(2);
        c.drawArc(39,61,375,141,350,193,false,p);
        c.restore();
        disc(59,110,16,0xff8ff8df);
        disc(56,106,7,0xffedffff);
        p.setTextSkewX(-.15f);
        text("ORBIT",159,225,74,Color.WHITE);
        text("PONG",159,283,73,0xff79f4e5);
        p.setTextSkewX(0);
    }
    private void menu() {
        sky(0xff1244af,0xff19ccea);
        for(int i=0;i<4;i++) disc(306-i*65,369-i*8,157-i*11,0x181ae7ff);
        fill(Color.WHITE);
        for(int y:new int[]{66,134}) for(int x:new int[]{96,164})
            c.drawRoundRect(x,y,x+58,y+58,11,11,p);
        text("hbmenu",160,252,42,Color.WHITE);
    }
    private void landscape(int seed,String title) {
        int[][] palettes={
            {0xff4db7bb,0xfffcf6ca,0xff478f9b,0xff226b76,0xff104552,0xff092d38},
            {0xffeb7b70,0xffffe7af,0xffcc6b68,0xff7b476b,0xff472e55,0xff231c3c},
            {0xff647ae0,0xffb9fafa,0xff577ec0,0xff385490,0xff1b396e,0xff192044}
        };
        int[] a=palettes[seed%palettes.length];
        sky(a[0],a[1]);
        disc(210,92,71,0x23fff4cf);
        disc(210,92,54,0xfffff6d2);
        poly(0x66ffffff,0,59,70,55,95,62,170,67,0,71);
        poly(0x70ffffff,320,101,249,97,220,103,153,107,320,111);
        poly(a[2],0,188,58,141,99,161,189,85,222,132,246,146,275,177,320,155,320,320,0,320);
        poly(0xfff9f4d8,148,120,189,85,215,122,188,105,180,118,177,108);
        poly(0x49152f51,189,85,222,132,246,146,270,178,169,194,187,144,170,154);
        poly(a[3],0,119,54,147,121,197,218,151,240,164,320,125,320,320,0,320);
        poly(a[4],0,143,33,158,99,215,153,213,236,193,320,151,320,320,0,320);
        Random rng=new Random(seed);
        for(int x=0;x<335;x+=7) {
            int y=166+Math.min(86,Math.min(x,330-x)*2/3);
            int h=12+rng.nextInt(45);
            poly(a[4],x-7,y+6,x,y-h,x+8,y+6);
        }
        poly(a[5],0,193,94,234,170,249,320,200,320,320,0,320);
        for(int i=0;i<3;i++) {
            float x=56+i*23,y=i==1?68:85;
            poly(a[4],x-11,y-4,x,y,x+11,y-4,x,y+4);
        }
        if(title!=null) {
            String name=title.replaceFirst("\\s*\\[[0-9A-Fa-f]{16}\\].*$","").trim();
            if(name.isEmpty()) name=title;
            if(name.codePointCount(0,name.length())>20) name=name.substring(0,name.offsetByCodePoints(0,19))+"…";
            p.setTypeface(Typeface.create("sans-serif-black",Typeface.NORMAL));
            p.setTextSize(45);
            float size=Math.min(45,45*274/Math.max(1,p.measureText(name)));
            text(name,160,269+size*.31f,size,Color.WHITE);
        }
    }
    static Bitmap game(GameTitle game,boolean compact) {
        if(game.cover!=null) return game.cover;
        HomeArt art=new HomeArt(compact && GameFolder.scanned(game)?160:384);
        if(GameTitle.BUNDLED.equals(game.id)) art.numbers();
        else if(GameTitle.PONG.equals(game.id)) art.orbit();
        else art.landscape(Integer.parseInt(game.id.substring(0,4),16),game.title);
        return art.bitmap;
    }
    static Bitmap menuCover() {
        HomeArt art=new HomeArt(384);
        art.menu();
        return art.bitmap;
    }
    static Bitmap profile() {
        HomeArt art=new HomeArt(160);
        art.landscape(0,null);
        return art.bitmap;
    }

    static Bitmap glyph(int type,int color) {
        HomeArt art=new HomeArt(128);
        Canvas g=art.c;
        Paint pen=art.p;
        pen.setColor(color);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(23);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        switch(type) {
            case CLOUD:
                Path cloud=new Path();
                cloud.moveTo(106,240);cloud.lineTo(82,240);
                cloud.cubicTo(5,240,5,134,72,125);
                cloud.cubicTo(84,22,220,22,240,125);
                cloud.cubicTo(315,127,324,240,244,240);
                cloud.lineTo(214,240);
                g.drawPath(cloud,pen);
                g.drawLines(new float[]{160,144,160,269,122,231,160,269,160,269,198,231},pen);
                break;
            case FOLDER:
                Path folder=new Path();
                folder.moveTo(36,99);folder.lineTo(36,69);folder.quadTo(36,51,54,51);
                folder.lineTo(122,51);folder.lineTo(156,88);folder.lineTo(259,88);
                folder.quadTo(284,88,284,111);folder.lineTo(284,242);folder.quadTo(284,266,260,266);
                folder.lineTo(60,266);folder.quadTo(36,266,36,242);folder.close();
                g.drawPath(folder,pen);
                g.drawLine(36,134,284,134,pen);
                break;
            case ADD:
                g.drawRoundRect(37,45,283,275,43,43,pen);
                g.drawLines(new float[]{160,103,160,217,103,160,217,160},pen);
                break;
            case GRID:
                pen.setStyle(Paint.Style.FILL);
                for(int i=0;i<3;i++) for(int k=0;k<3;k++) {
                    int x=36+i*91,y=36+k*91;
                    g.drawRoundRect(x,y,x+66,y+66,11,11,pen);
                }
                break;
            case UPDATE:
                g.drawLines(new float[]{160,35,160,194,99,136,160,197,221,136,160,197},pen);
                Path tray=new Path();
                tray.moveTo(46,195);tray.lineTo(46,251);tray.lineTo(274,251);tray.lineTo(274,195);
                g.drawPath(tray,pen);
                break;
            case REPORT:
                g.drawRoundRect(53,31,267,289,28,28,pen);
                pen.setStrokeWidth(18);
                g.drawLines(new float[]{103,98,213,98,103,158,214,158,103,218,169,218},pen);
                break;
            case SETTINGS:
                g.drawCircle(160,160,96,pen);
                g.drawCircle(160,160,37,pen);
                pen.setStrokeWidth(36);
                for(int i=0;i<8;i++) {
                    g.drawLine(160,42,160,63,pen);
                    g.rotate(45,160,160);
                }
                break;
            case PAD:
                Path shell=new Path();
                shell.moveTo(80,73);shell.cubicTo(103,65,130,83,160,83);shell.cubicTo(190,83,217,65,240,73);
                shell.cubicTo(300,81,328,302,261,246);
                shell.lineTo(212,202);shell.lineTo(108,202);shell.lineTo(59,246);
                shell.cubicTo(-8,302,20,81,80,73);
                g.drawPath(shell,pen);
                g.drawLines(new float[]{76,142,130,142,103,115,103,169},pen);
                art.disc(200,158,14,color);art.disc(239,123,14,color);
                break;
            case MOON:
                Path m=new Path();
                m.moveTo(132,40);m.cubicTo(7,56,5,266,157,277);m.cubicTo(235,281,280,223,281,177);
                m.cubicTo(182,230,87,133,132,40);
                g.drawPath(m,pen);
                break;
            case SUN:
                g.drawCircle(160,160,60,pen);
                for(int i=0;i<8;i++) {
                    g.drawLine(160,26,160,53,pen);
                    g.rotate(45,160,160);
                }
                break;
        }
        return art.bitmap;
    }
}
