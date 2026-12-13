// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.net.*;
import org.json.JSONException;

/** The foreground service owns the file even when Android destroys the activity. */
public final class DriveService extends Service {
    private static final String CHANNEL="drive-downloads";
    private static final int ID=303;
    static volatile DriveJob active;
    static volatile boolean running;
    private static String temporaryLink;
    private DriveJob job;
    private NotificationManager notices;
    private volatile boolean timedOut;
    private long lastNotice;

    static void begin(Activity activity,DriveJob transfer,String link) {
        if(running) return;
        active=transfer;
        transfer.rate=0;
        transfer.pause=false;
        transfer.status="正在准备下载";
        temporaryLink=link;
        running=true;
        try {
            activity.startForegroundService(new Intent(activity,DriveService.class));
        } catch(RuntimeException failed) {
            temporaryLink=null;
            transfer.status="系统未允许启动后台下载，请回到 HNR 前台重试";
            RunReport.event(activity,"网盘 · "+transfer.status);
            running=false;
        }
    }
    @Override public IBinder onBind(Intent intent) {return null;}
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if(job!=null) return START_NOT_STICKY;
        job=active;
        if(job==null) {stopSelf();return START_NOT_STICKY;}
        String link=temporaryLink;
        temporaryLink=null;
        try {
            notices=getSystemService(NotificationManager.class);
            notices.createNotificationChannel(new NotificationChannel(CHANNEL,"游戏下载",NotificationManager.IMPORTANCE_LOW));
            startForeground(ID,notice());
        } catch(RuntimeException blocked) {
            job.status="系统未允许启动下载服务，请检查 HNR 后台权限";
            RunReport.event(this,"网盘 · "+job.status);
            running=false;
            stopSelf();
            return START_NOT_STICKY;
        }
        new Thread(()->runDownload(link,id),"HNR download").start();
        return START_NOT_STICKY;
    }
    private Notification notice() {
        Intent open=getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent view=PendingIntent.getActivity(this,ID,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        int percent=(int)(100.0*job.position/Math.max(1,job.file.size));
        String detail=job.position==0?job.status:CloudLibrary.size(job.position)+" / "+CloudLibrary.size(job.file.size);
        Notification.Builder notice=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("HNR · "+job.drive.title+"   "+percent+"%")
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(view).setContentText(detail)
                .setProgress(1000,(int)(1000.0*job.position/Math.max(1,job.file.size)),false);
        if(Build.VERSION.SDK_INT>=31) notice.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return notice.build();
    }
    private void progress(long pos,long length) {
        long now=SystemClock.elapsedRealtime();
        if(now-lastNotice>2000 && !timedOut) {lastNotice=now;notices.notify(ID,notice());}
    }
    private void runDownload(String link,int id) {
        PowerManager.WakeLock wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"HNR:download");
        String label=job.drive.title;
        try {
            wake.acquire(6*60*60*1000L);
            job.remember();
            RunReport.event(this,label+" · 请求下载 · 大小 "+job.file.size+" · 断点 "+job.position);
            for(int attempt=0; !job.pause; attempt++) {
                try {
                    job.transfer(this,link,this::progress);
                    break;
                } catch(IOException e) {
                    boolean transientError=e instanceof EOFException || e instanceof SocketException ||
                            e instanceof SocketTimeoutException || e instanceof UnknownHostException;
                    boolean expired=link==null && attempt==0 && e instanceof NetDrive.Error && ((NetDrive.Error)e).renew;
                    if((!transientError && !expired) || attempt>=2 || job.pause) throw e;
                    job.status=expired?"正在重新请求网盘下载地址":"网络中断，准备续传 · "+(attempt+1)+"/2";
                    RunReport.event(this,label+" · "+job.status+" · "+job.position+" 字节");
                    for(int i=0;i<20*(attempt+1) && !job.pause;i++) SystemClock.sleep(100);
                }
            }
        } catch(NetDrive.Error | CloudLibrary.Problem reason) {
            job.status=reason.getMessage();
        } catch(JSONException changed) {
            job.status="网盘响应格式异常，未取得有效地址";
        } catch(IOException | RuntimeException error) {
            job.status="下载已中断，请检查网络、授权与存储空间后继续 · "+error.getClass().getSimpleName();
        } finally {
            if(wake.isHeld()) wake.release();
            if(!job.done && job.pause) job.status=timedOut?"系统已暂停后台任务，可继续下载":"已暂停";
            RunReport.event(this,label+" · "+job.status+" · "+job.position+" / "+job.file.size);
            new Handler(Looper.getMainLooper()).post(()->{
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf(id);
                job=null;
                running=false;
            });
        }
    }
    @Override public void onTimeout(int startId,int type) {
        timedOut=true;
        if(job!=null) job.pause=true;
        stopSelf(startId);
    }
    @Override public void onDestroy() {
        if(job!=null) job.pause=true;
        super.onDestroy();
    }
}
