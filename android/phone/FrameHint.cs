// SPDX-License-Identifier: MIT
using System;
using System.Diagnostics;
using System.Runtime.InteropServices;

// A performance hint is local to this process. Android remains in charge of
// scheduling, frequency and thermal limits.
internal sealed unsafe class FrameHint : IDisposable
{
    [DllImport("libc.so")] internal static extern int gettid();
    [DllImport("libandroid.so")] static extern nint APerformanceHint_getManager();
    [DllImport("libandroid.so")] static extern nint APerformanceHint_createSession(
        nint manager, int* tids, nuint count, long target);
    [DllImport("libandroid.so")] static extern int APerformanceHint_reportActualWorkDuration(
        nint session, long nanos);
    [DllImport("libandroid.so")] static extern int APerformanceHint_updateTargetWorkDuration(
        nint session, long nanos);
    [DllImport("libandroid.so")] static extern void APerformanceHint_closeSession(nint session);

    nint session;
    long last, total;
    int samples;
    bool fast;

    public FrameHint(int renderTid)
    {
        if (!OperatingSystem.IsAndroidVersionAtLeast(33)) return;
        int* tids=stackalloc int[2] { renderTid, gettid() };
        nuint count=tids[0]==tids[1]?1u:2u;
        nint manager=APerformanceHint_getManager();
        if (manager!=0) session=APerformanceHint_createSession(manager,tids,count,33333333);
        Mobile.Log(session==0?"系统未提供性能提示":"Android 性能提示 · "+count+" 个渲染线程");
    }

    public void Frame()
    {
        if (session==0) return;
        long now=Stopwatch.GetTimestamp();
        if (last!=0 && now>last)
        {
            long nanos=(long)((now-last)*(1000000000d/Stopwatch.Frequency));
            if (nanos<=0 || nanos>150_000_000)
            {
                // Ignore gaps during scene transitions and loading screens.
                total=samples=0;
                last=now;
                return;
            }
            total+=nanos;
            int result=APerformanceHint_reportActualWorkDuration(session,nanos);
            if (++samples==30 && result==0)
            {
                bool next=total/samples<(fast ? 26_000_000 : 21_000_000);
                if (next!=fast)
                {
                    fast=next;
                    result=APerformanceHint_updateTargetWorkDuration(session,fast?16666667:33333333);
                    if (result==0) Mobile.Log($"Android 性能提示 · 原帧目标 {(fast?60:30)} Hz");
                }
                total=samples=0;
            }
            if (result!=0)
            {
                Mobile.Log("Android 性能提示已停止 · "+result);
                Dispose();
            }
        }
        last=now;
    }

    public void Dispose()
    {
        if (session!=0) APerformanceHint_closeSession(session);
        session=0;
    }
}
