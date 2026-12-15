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
    // Budget roughly half of each interval for dispatch. Guest work and display use the rest.
    const long NormalBudget=17_000_000, FastBudget=8_500_000;
    long last, total, active;
    int samples;
    bool fast;

    public FrameHint(int renderTid)
    {
        if (!OperatingSystem.IsAndroidVersionAtLeast(33)) return;
        int* tids=stackalloc int[2] { renderTid, gettid() };
        nuint count=tids[0]==tids[1]?1u:2u;
        nint manager=APerformanceHint_getManager();
        if (manager!=0) session=APerformanceHint_createSession(manager,tids,count,NormalBudget);
        Mobile.Log(session==0?"系统未提供性能提示":"Android 性能提示 · "+count+" 个渲染线程");
    }

    public void Work(long ticks) => active+=ticks;

    public void Reset() { last=total=active=samples=0; }

    public void Frame()
    {
        if (session==0) return;
        long now=Stopwatch.GetTimestamp();
        long work=(long)(active*(1000000000d/Stopwatch.Frequency));
        active=0;
        if (last!=0 && now>last)
        {
            long nanos=(long)((now-last)*(1000000000d/Stopwatch.Frequency));
            if (nanos<=0 || nanos>150_000_000 || work<=0)
            {
                // Ignore gaps during scene transitions and loading screens.
                total=samples=0;
                last=now;
                return;
            }
            total+=nanos;
            int result=APerformanceHint_reportActualWorkDuration(session,work);
            if (++samples==30 && result==0)
            {
                bool next=total/samples<(fast ? 26_000_000 : 21_000_000);
                if (next!=fast)
                {
                    fast=next;
                    result=APerformanceHint_updateTargetWorkDuration(session,fast?FastBudget:NormalBudget);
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
