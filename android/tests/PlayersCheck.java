// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class PlayersCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) {super.onCreate(args);start();}
    private static void require(boolean condition) {
        if(!condition) throw new AssertionError("wrong user path");
    }
    @Override public void onStart() {
        Context c=getTargetContext();
        Bundle out=new Bundle();
        try {
            require("x86_64".equals(Build.SUPPORTED_ABIS[0]));
            require(Players.home(c,0).equals(c.getFilesDir()));
            require(Players.system(c,0).equals(RetailContent.system(c)));
            File other=Players.system(c,1);
            for(String part:new String[]{"suyu/keys","suyu/nand/system/Contents"})
                require(Files.isSameFile(new File(other,part).toPath(),new File(Players.system(c,0),part).toPath()));
            String test=UUID.randomUUID().toString();
            for(String part:new String[]{"switch/save","switch/system/suyu/nand/user/save","native-volumes","saves"}) {
                Path a=new File(Players.home(c,0),part+"/"+test).toPath();
                Path b=new File(Players.home(c,1),part+"/"+test).toPath();
                Files.createDirectories(a.getParent());Files.createDirectories(b.getParent());
                try {
                    Files.write(a,new byte[]{3,4},StandardOpenOption.CREATE_NEW);
                    require(!Files.exists(b));
                    Files.write(b,new byte[]{7,8},StandardOpenOption.CREATE_NEW);
                    require(!Files.isSameFile(a,b) && Files.readAllBytes(a)[0]==3 && Files.readAllBytes(b)[0]==7);
                } finally {Files.deleteIfExists(a);Files.deleteIfExists(b);}
            }
            out.putString("stream","PASS legacy user, separate save, NAND user, native volumes, fixture slots, shared installation");
            finish(Activity.RESULT_OK,out);
        } catch(Throwable e){
            out.putString("stream",android.util.Log.getStackTraceString(e));finish(Activity.RESULT_CANCELED,out);
        }
    }
}
