// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import java.io.*;
import java.nio.file.Files;

/** Numeric save slots never depend on user-editable display names. Slot 0 keeps all legacy paths. */
final class Players {
    private static SharedPreferences prefs(Context c) {return c.getSharedPreferences("players",0);}
    static int current(Context c) {return prefs(c).getInt("active",0);}
    static int count(Context c) {return prefs(c).getInt("count",1);}
    static String name(Context c,int id) {return prefs(c).getString("name."+id,"HNR");}
    static int portrait(Context c,int id) {return prefs(c).getInt("avatar."+id,0);}
    static boolean choose(Context c,int id) {
        return id>=0 && id<count(c) && prefs(c).edit().putInt("active",id).commit();
    }
    static boolean edit(Context c,int id,String name,int avatar) {
        int count=count(c);
        if(id<0 || id>count || name.trim().isEmpty() || avatar<0 || avatar>=8) return false;
        return prefs(c).edit().putString("name."+id,name.trim()).putInt("avatar."+id,avatar)
                .putInt("count",Math.max(count,id+1)).putInt("active",id).commit();
    }
    static File home(Context c,int id) {
        return id==0?c.getFilesDir():new File(c.getFilesDir(),"players/"+id);
    }
    static File system(Context c,int id) throws IOException {
        if(id==0) return RetailContent.system(c);
        File base=new File(home(c,id),"switch/system");
        // Share only installation resources. Keep NAND user data and the core's save root private.
        for(String part:new String[]{"suyu/keys","suyu/nand/system/Contents"}) {
            File common=new File(RetailContent.system(c),part);
            File view=new File(base,part);
            Files.createDirectories(common.toPath());
            Files.createDirectories(view.getParentFile().toPath());
            if(!Files.isSymbolicLink(view.toPath()))
                Files.createSymbolicLink(view.toPath(),common.toPath());
            if(!Files.isSameFile(view.toPath(),common.toPath())) throw new IOException("用户系统目录异常");
        }
        return base;
    }

    static Bitmap avatar(int i) {
        if(i==0) {
            Bitmap photo=HomeArt.profile();
            int size=photo.getWidth();
            Bitmap icon=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
            Paint mask=new Paint(Paint.ANTI_ALIAS_FLAG);
            mask.setShader(new BitmapShader(photo,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP));
            new Canvas(icon).drawCircle(size/2f,size/2f,size/2f,mask);
            return icon;
        }
        int[] colors={0,0xffff8266,0xff84cafa,0xff584da8,0xff29b69a,0xfff6b23a,0xff5279c3,0xffee7599};
        Bitmap icon=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(icon);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(colors[i]);c.drawCircle(96,96,96,p);
        p.setColor(0x25ffffff);c.drawCircle(72,47,56,p);
        if(i==3 || i==6) {
            c.rotate(-26,96,96);
            p.setColor(0xffffda91);c.drawCircle(96,96,49,p);
            p.setColor(0xffffa46e);c.drawArc(47,47,145,145,0,180,true,p);
            p.setColor(0xffffffff);p.setStrokeWidth(9);p.setStyle(Paint.Style.STROKE);
            c.drawArc(20,79,172,113,-31,242,false,p);
            p.setStyle(Paint.Style.FILL);c.drawCircle(52,37,5,p);c.drawCircle(145,53,4,p);
        } else if(i==4 || i==5) {
            p.setColor(0xffffffff);c.drawRoundRect(39,56,153,151,33,33,p);
            p.setStrokeWidth(7);c.drawLine(96,34,96,64,p);c.drawCircle(96,33,9,p);
            p.setColor(0xff25394b);c.drawRoundRect(51,73,141,120,22,22,p);
            p.setColor(0xff55fbd7);c.drawCircle(76,96,8,p);c.drawCircle(116,96,8,p);
            p.setColor(colors[i]);c.drawRoundRect(82,131,110,137,3,3,p);
        } else {
            p.setColor(i==2?0xff34405d:0xfffff2d9);
            Path ears=new Path();
            ears.moveTo(38,100);ears.lineTo(41,37);ears.lineTo(88,72);ears.lineTo(104,72);
            ears.lineTo(151,37);ears.lineTo(154,100);ears.close();c.drawPath(ears,p);
            c.drawOval(35,59,157,155,p);
            p.setColor(i==2?Color.WHITE:0xff26333c);
            c.drawOval(65,90,76,108,p);c.drawOval(116,90,127,108,p);
            c.drawRoundRect(89,110,103,118,5,5,p);
            p.setColor(0xfffb9689);c.drawOval(48,110,69,120,p);c.drawOval(123,110,144,120,p);
        }
        return icon;
    }
}
