// SPDX-License-Identifier: MIT
using System;
using System.IO;
using System.Diagnostics;
using Ryujinx.Graphics.Gpu.Shader;
using System.Linq;
using System.Threading;
using System.Runtime.InteropServices;
using Ryujinx.Common;
using Ryujinx.Common.Configuration;
using Ryujinx.Common.Configuration.Multiplayer;
using Ryujinx.Common.Logging;
using Ryujinx.Cpu;
using Ryujinx.Graphics.GAL;
using Ryujinx.Graphics.Gpu;
using Ryujinx.Graphics.Vulkan;
using Ryujinx.HLE;
using Ryujinx.HLE.FileSystem;
using Ryujinx.HLE.HOS;
using Ryujinx.HLE.HOS.Services.Account.Acc;
using Ryujinx.HLE.HOS.Services.Hid;
using Ryujinx.HLE.HOS.Services.Hid.Types.SharedMemory.TouchScreen;
using Ryujinx.HLE.HOS.SystemState;
using Ryujinx.HLE.UI;
using Ryujinx.HLE.HOS.Applets;
using Ryujinx.HLE.HOS.Services.Am.AppletOE.ApplicationProxyService.ApplicationProxy.Types;
using Ryujinx.Headless;
using LibHac.Tools.FsSystem;
using Silk.NET.Vulkan;
using Device = Ryujinx.HLE.Switch;

internal sealed class Mobile : IHostUIHandler
{
    const string Native = "libhnr_runtime.so";
    [DllImport(Native)] static extern ulong hnr_surface(nint instance);
    [DllImport(Native)] static extern int hnr_report(int type, long value, [MarshalAs(UnmanagedType.LPUTF8Str)]string text);
    [DllImport(Native)] static extern int hnr_input([Out] int[] state);
    [DllImport(Native)] static extern int hnr_paused();
    internal static void Log(string text) => hnr_report(0,0,text);
    static long frames;
    static bool visible;
    static string sampled;
    static long inputEvents;
    static int leftMoves, rightMoves, previousSticks;
    static int previousButtons;
    static readonly int[] pad = new int[6];
    static int lastTouch, touchCount;
    static bool touchEnded;
    static readonly GamepadInput[] input = new GamepadInput[1];
    static readonly ControllerKeys[] buttons = {
        ControllerKeys.B,ControllerKeys.Y,ControllerKeys.Minus,ControllerKeys.Plus,
        ControllerKeys.DpadUp,ControllerKeys.DpadDown,ControllerKeys.DpadLeft,ControllerKeys.DpadRight,
        ControllerKeys.A,ControllerKeys.X,ControllerKeys.L,ControllerKeys.R,
        ControllerKeys.Zl,ControllerKeys.Zr,ControllerKeys.LStick,ControllerKeys.RStick
    };

    public IHostUITheme HostUITheme { get; } = new HeadlessHostUiTheme();
    public IDynamicTextInputHandler CreateDynamicTextInputHandler() => new HeadlessDynamicTextInputHandler();
    [DllImport(Native)] static extern unsafe int hnr_dialog(
        [MarshalAs(UnmanagedType.LPUTF8Str)] string request, char* text, int capacity);

    static unsafe bool Ask(object prompt, out string text)
    {
        text=string.Empty;
        const int Max=500;
        char* answer=stackalloc char[Max];
        int size=hnr_dialog(System.Text.Json.JsonSerializer.Serialize(prompt),answer,Max);
        if (size==-1) return false;
        if (size<0 || size>Max) throw new InvalidOperationException("Android applet dialog failed");
        text=new string(answer,0,size);
        return true;
    }

    private static int editorSequence;
    public bool DisplayInputDialog(SoftwareKeyboardUIArgs args, out string text)
    {
        int min=Math.Max(0,args.StringLengthMin);
        int max=args.StringLengthMax>0?Math.Min(args.StringLengthMax,500):100;
        if (min>max) { Log("游戏输入长度超出支持范围"); text=""; return false; }
        int editor=args.Cancellation.CanBeCanceled ? Interlocked.Increment(ref editorSequence) : 0;
        using var registration=args.Cancellation.Register(()=>hnr_report(6,editor,null));
        if (args.Cancellation.IsCancellationRequested) { text=""; return false; }
        return Ask(new { kind="input", editor, title=args.HeaderText, message=args.SubtitleText,
            initial=args.InitialText, guide=args.GuideText, ok=args.SubmitText, min, max,
            mode=(int)args.KeyboardMode, password=args.Password, lines=args.Multiline,
            invalid=args.InvalidCharacters }, out text);
    }
    public bool DisplayMessageDialog(string title,string message) =>
        Ask(new { kind="question", title, message },out _);
    public bool DisplayMessageDialog(ControllerAppletUIArgs args)
    {
        // The applet repeats validation as long as the host reports a change.
        // A single virtual controller cannot satisfy a multiplayer request.
        Log($"手柄要求未满足 · {args.PlayerCountMin}–{args.PlayerCountMax} 人 · 类型 0x{(int)args.SupportedStyles:X}");
        string message=args.PlayerCountMin>1 ? $"此模式需要至少 {args.PlayerCountMin} 个手柄，目前只连接了一个。请在游戏中选择单人模式。" :
            "游戏要求的手柄类型暂不可用。当前支持单人标准手柄、双手柄和掌机模式。";
        Ask(new { kind="notice", title="手柄连接", message },out _);
        return false;
    }
    public bool DisplayCabinetDialog(out string text) { text=""; return false; }
    public void DisplayCabinetMessageDialog() => Log("不支持 NFC");
    volatile bool leaveProgram;
    public void ExecuteProgram(Device device, ProgramSpecifyKind kind, ulong value)
    {
        var channel=device.Configuration.UserChannelPersistence;
        channel.ExecuteProgram(kind,value);
        Log($"游戏请求切换程序 · {kind} · {channel.PreviousIndex} → {channel.Index}");
        leaveProgram=true;
    }
    public bool DisplayErrorAppletDialog(string title, string msg, string[] labels)
    {
        Log("游戏调用错误小程序");
        return Ask(new { kind="error", title, message=msg, details=labels?.Length>1 },out _);
    }

    static void Sample(object sender, ScreenCaptureImageInfo image)
    {
        byte[] data = image.Data;
        if (visible || data.Length < 4) return;
        int changed = 0;
        for (int i = 4; i < data.Length; i += 16)
        {
            if (data[i]!=data[0] || data[i+1]!=data[1] || data[i+2]!=data[2]) changed++;
        }
        if (changed > 0)
        {
            sampled=$"{image.Width}×{image.Height} · RGB 采样差异 {changed}";
        }
    }

    // The tablet has at most one built-in vibration output. Preserve a
    // short impulse even if its stop arrives in the same frame. Never send
    // unbounded vibration to Android if the game stalls or disconnects.
    sealed class Motor
    {
        readonly System.Collections.Concurrent.ConcurrentQueue<(VibrationValue,VibrationValue)>[] queues;
        readonly int[] level=new int[2];
        long next, lastSignal, lastPulse;
        int previous;
        public int Signals {get;private set;}

        public Motor(NpadDevices pads)
        {
            queues=[pads.GetRumbleQueue(PlayerIndex.Player1),pads.GetRumbleQueue(PlayerIndex.Handheld)];
        }

        static int Strength(VibrationValue v)
        {
            float strength=Math.Max(v.AmplitudeLow,v.AmplitudeHigh);
            return float.IsFinite(strength)?(int)Math.Round(Math.Clamp(strength,0f,1f)*255):0;
        }
        public void Poll()
        {
            long now=Environment.TickCount64;
            if (now<next) return;
            next=now+16;
            int peak=0;
            for (int i=0;i<queues.Length;i++)
            {
                while (queues[i].TryDequeue(out var pair))
                {
                    level[i]=Math.Max(Strength(pair.Item1),Strength(pair.Item2));
                    peak=Math.Max(peak,level[i]);
                    lastSignal=now;
                    Signals++;
                }
            }
            if (now-lastSignal>=1000) level[0]=level[1]=0;
            peak=Math.Max(peak,Math.Max(level[0],level[1]));
            if (peak==previous && (peak==0 || now-lastPulse<75)) return;
            hnr_report(8,peak,null);
            previous=peak;
            lastPulse=now;
        }
    }
    Motor motor;

    static void Controls(Device device)
    {
        if ((pad[0] & ~previousButtons)!=0) ++inputEvents;
        previousButtons=pad[0];
        // Count stick gestures once, with a dead zone for physical controllers.
        int sticks=(Math.Max(Math.Abs(pad[1]),Math.Abs(pad[2]))>8192 ? 1 : 0)
                 | (Math.Max(Math.Abs(pad[3]),Math.Abs(pad[4]))>8192 ? 2 : 0);
        int moved=sticks & ~previousSticks;
        if ((moved & 1)!=0) ++leftMoves;
        if ((moved & 2)!=0) ++rightMoves;
        previousSticks=sticks;
        ControllerKeys active = 0;
        for (int i=0;i<buttons.Length;i++)
            if ((pad[0] & 1<<i)!=0) active |= buttons[i];
        var left = new JoystickPosition { Dx = pad[1], Dy = -pad[2] };
        var right = new JoystickPosition { Dx = pad[3], Dy = -pad[4] };
        input[0] = new GamepadInput { PlayerId = PlayerIndex.Player1, Buttons = active |
            device.Hid.UpdateStickButtons(left, right), LStick = left, RStick = right };
        device.Hid.Npads.Update(input);
        if (device.Hid.Touchscreen.Active)
        {
            int point=pad[5];
            if (point!=0 || lastTouch!=0)
            {
                int pos=(point==0?lastTouch:point)-1;
                TouchAttribute attr=lastTouch==0 ? TouchAttribute.Start :
                    point==0 ? TouchAttribute.End : TouchAttribute.None;
                if (attr==TouchAttribute.Start) touchCount++;
                device.Hid.Touchscreen.Update(new TouchPoint {
                    X=(uint)(pos%1280), Y=(uint)(pos/1280), Attribute=attr,
                    DiameterX=10, DiameterY=10
                });
                touchEnded=point==0;
                lastTouch=point;
            }
            else if (touchEnded)
            {
                device.Hid.Touchscreen.Update();
                touchEnded=false;
            }
        }
    }

    void Render(Device device, VulkanRenderer renderer, int width, int height)
    {

        renderer.Window.SetSize(width,height);
        renderer.ScreenCaptured += Sample;
        var info=renderer.GetHardwareInfo();
        Log("Vulkan · "+info.GpuVendor+" · "+info.GpuModel+" · "+info.GpuDriver);
        bool nativeJit=device.Configuration.LightningActive;
        string GraphicsStats() => HnrGraphics.Stats() +
            (renderer.OptimizeAdreno ? $" · Adreno 750 优化 {renderer.HnrOptimized} · 整屏清除 {renderer.HnrFullClears} · 区域清除 {renderer.HnrAreaClears}" : "") +
            $" · Vulkan 管线 {renderer.HnrCache.Pipelines} · SPIR-V 优化/驱动建管线累计 {renderer.HnrCache.OptimizeMs}/{renderer.HnrCache.PipelineMs} ms · SPIR-V 复用 {renderer.HnrCache.Hits} · 合并并发 {renderer.HnrCache.Joined} · 新存 {renderer.HnrCache.Added}" +
            $" · 实时优化/复用 {renderer.HnrCache.LiveCompiled}/{renderer.HnrCache.LiveReused}" +
            (nativeJit ? $" · {Ryujinx.Cpu.LightningJit.LightningJitEngine.HnrStats()}" : "");
        int renderTid=FrameHint.gettid();
        ((IRenderer)renderer).RunLoop(() => {
            device.Gpu.SetGpuThread();
            var shaders=renderer.HnrCache;
            long start=Environment.TickCount64, progressAt=0;
            int ready=0, expected=0;
            using var cancel=new CancellationTokenSource();
            void Progress(ShaderCacheState state, int current, int total)
            {
                // Once packaging starts the host cache is being replaced.
                // Finish that short write even if the player exits.
                if ((state is ShaderCacheState.Start or ShaderCacheState.Loading) && (leaveProgram || hnr_input(null)!=0))
                {
                    cancel.Cancel();
                    return;
                }
                if (state==ShaderCacheState.Start)
                {
                    expected=total;
                    Log($"启动预编译 · 本游戏已收集 {total} 个着色器程序 · 可用 CPU 线程 {Environment.ProcessorCount}");
                    hnr_report(5,total>0?0:-1,total>0?$"正在准备着色器   0 / {total}":"首次运行，正在准备图形资源…");
                }
                else if (state==ShaderCacheState.Loaded) ready=current;
                else if (total>0 && (Environment.TickCount64-progressAt>=65 || current==total))
                {
                    progressAt=Environment.TickCount64;
                    string task=state==ShaderCacheState.Packaging ? "正在更新缓存" : "正在准备着色器";
                    hnr_report(5,(long)current*100/total,$"{task}   {current} / {total}");
                }
            }
            device.Gpu.ShaderCacheStateChanged+=Progress;
            try { device.Gpu.InitializeShaderCache(cancel.Token); }
            finally { device.Gpu.ShaderCacheStateChanged-=Progress; }
            if (cancel.IsCancellationRequested || hnr_input(null)!=0)
            {
                Log($"已取消启动预编译 · 本次耗时 {Environment.TickCount64-start} ms");
                return;
            }
            Log($"启动预编译结束 · 已就绪 {ready}/{expected} · 耗时 {Environment.TickCount64-start} ms · {GraphicsStats()}");
            if (expected==0) hnr_report(5,-1,"正在加载游戏…");
            else hnr_report(5,-2,$"已准备着色器   {ready} / {expected}");
            shaders.BeginPlay();
            Log("GPU 指令队列就绪");
            using var hint=nativeJit ? new FrameHint(renderTid) : null;
            long waiting=0,processing=0,presenting=0;
            var gaps=new int[2048];
            int gapCount=0,over50=0;
            long lastPresent=0, lastReport=0, lastTranslate=0, lastOptimize=0, lastPipelines=0;
            int lastDraws=0;
            long previousGc=(long)GC.GetTotalPauseDuration().TotalMilliseconds;
            long heartbeat=Environment.TickCount64, report=heartbeat, reportedFrames=0;
            while (!leaveProgram && hnr_input(pad)==0)
            {
                if (hnr_paused()!=0)
                {
                    // Pause at a frame boundary, with no swapchain image held.
                    device.System.TogglePauseEmulation(true);
                    long since=Environment.TickCount64;
                    try
                    {
                        Log($"游戏已暂停 · 原帧 {frames}");
                        while (!leaveProgram && hnr_paused()!=0 && hnr_input(null)==0)
                            Thread.Sleep(32);
                    }
                    finally { device.System.TogglePauseEmulation(false); }
                    if (leaveProgram || hnr_input(pad)!=0) break;
                    report=heartbeat=Environment.TickCount64;
                    Log($"游戏已恢复 · 原帧 {frames} · 暂停 {report-since} ms");
                    lastPresent=waiting=processing=presenting=0;
                    hint?.Reset();
                    gapCount=over50=0;
                    reportedFrames=frames;
                    previousGc=(long)GC.GetTotalPauseDuration().TotalMilliseconds;
                }
                Controls(device);
                motor.Poll();
                long begin=Stopwatch.GetTimestamp();
                bool work=device.WaitFifo();
                long dispatch=Stopwatch.GetTimestamp();
                waiting+=dispatch-begin;
                if (work)
                {
                    device.Statistics.RecordFifoStart();
                    device.ProcessFrame();
                    device.Statistics.RecordFifoEnd();
                }
                long swap=Stopwatch.GetTimestamp();
                processing+=swap-dispatch;
                // Exclude time asleep waiting for the game to enqueue work.
                if (work) hint?.Work(swap-dispatch);
                while (device.ConsumeFrameAvailable())
                {
                    if (!visible && frames%10==0) renderer.Screenshot();
                    device.PresentFrame(static () => {});
                    long presented=renderer.HnrPresented;
                    if (presented==frames) continue;
                    frames=presented;
                    hnr_report(4,frames,null);
                    if (visible)
                    {
                        if (shaders!=null)
                        {
                            long tick=Environment.TickCount64;
                            if (lastPresent!=0)
                            {
                                int gap=(int)(tick-lastPresent);
                                gaps[gapCount++ % gaps.Length]=gap;
                                if (gap>50) over50++;
                            }
                            if(lastPresent!=0 && tick-lastPresent>=120 && tick-lastReport>=1000)
                            {
                                // Worker times can overlap. Never assign a stall to one cause from these alone.
                                Log($"原帧长间隔 {tick-lastPresent} ms · CPU 转译累计 +{HnrGraphics.TranslationMs-lastTranslate} ms · SPIR-V 优化累计 +{shaders.OptimizeMs-lastOptimize} ms · 驱动新建管线 {shaders.Pipelines-lastDraws} 条，累计 +{shaders.PipelineMs-lastPipelines} ms");
                                lastReport=tick;
                            }
                            lastPresent=tick;
                            lastTranslate=HnrGraphics.TranslationMs;
                            lastOptimize=shaders.OptimizeMs;
                            lastPipelines=shaders.PipelineMs;
                            lastDraws=shaders.Pipelines;
                        }
                    }
                    hint?.Frame();
                    if (!visible && sampled!=null)
                    {
                        visible=true;
                        hnr_report(2,frames,sampled);
                    }
                }
                presenting+=Stopwatch.GetTimestamp()-swap;
                long now=Environment.TickCount64;
                if (now-heartbeat>=500)
                {
                    heartbeat=now;
                    hnr_report(3,frames,null);
                }
                if (now-report>=10000)
                {
                    double rate=1000.0*(frames-reportedFrames)/(now-report);
                    double pct=100000d/(Stopwatch.Frequency*(now-report));
                    long pauses=(long)GC.GetTotalPauseDuration().TotalMilliseconds;
                    if (gapCount>0)
                    {
                        int n=Math.Min(gapCount,gaps.Length);
                        Array.Sort(gaps,0,n);
                        Log($"原帧间隔 · {n} 次 · P95 {gaps[(n*95-1)/100]} ms · 最长 {gaps[n-1]} ms · 超过 50 ms 共 {over50} 次");
                    }
                    gapCount=over50=0;
                    Log($"Vulkan 已提交 {frames} · 最近 {(now-report)/1000} 秒 {rate:F1} 帧/秒 · 等命令/处理/显示 {waiting*pct:F0}/{processing*pct:F0}/{presenting*pct:F0}% · 回收暂停 {pauses-previousGc} ms · {GraphicsStats()} · 按键 {inputEvents} · 左右摇杆 {leftMoves}/{rightMoves} · 屏幕触摸 {touchCount} · 震动变化 {motor.Signals} · 托管堆 {GC.GetTotalMemory(false)>>20} MiB");
                    previousGc=pauses;
                    waiting=processing=presenting=0;
                    report=now;
                    reportedFrames=frames;
                }
            }
            Log($"GPU 结束 · {frames} 帧 · Vulkan 入队 {renderer.HnrPresented} · {GraphicsStats()} · 按键 {inputEvents} · 左右摇杆 {leftMoves}/{rightMoves} · 屏幕触摸 {touchCount} · 震动变化 {motor.Signals} · 托管堆 {GC.GetTotalMemory(false)>>20} MiB");
        });
    }

    sealed class VulkanLibrary : Silk.NET.Core.Contexts.INativeContext
    {
        readonly nint library=NativeLibrary.Load("libvulkan.so");
        public nint GetProcAddress(string name, int? slot = null) => NativeLibrary.GetExport(library,name);
        public bool TryGetProcAddress(string name, out nint address, int? slot = null)
            => NativeLibrary.TryGetExport(library,name,out address);
        public void Dispose() => NativeLibrary.Free(library);
    }

    static SurfaceKHR Surface(Instance instance, Vk vk)
    {
        ulong handle=hnr_surface(instance.Handle);
        if (handle==0) throw new InvalidOperationException("Android surface");
        return new SurfaceKHR(handle);
    }

    static int Run(string[] args)
    {
        string root=args[0], game=args[1], shared=args[2];
        int width=int.Parse(args[3]), height=int.Parse(args[4]);
        AppDataManager.Initialize(root);
        Log("正在打开本地系统");
        var fs=VirtualFileSystem.CreateInstance();
        string title=Path.Combine(shared,"keys/title.keys");
        LibHac.Common.Keys.ExternalKeyReader.ReadKeyFile(fs.KeySet,Path.Combine(shared,"keys/prod.keys"),
            File.Exists(title) ? title : null,null,null,null);
        var manager = new LibHacHorizonManager();
        manager.InitializeFsServer(fs);
        manager.InitializeArpServer();
        manager.InitializeBcatServer();
        manager.InitializeSystemClients();
        var content=new ContentManager(fs);
        var firmware=content.GetCurrentFirmwareVersion();
        if (firmware==null) { Log("系统固件不可用"); return 4; }
        Log("固件 "+firmware.VersionString);
        var account=new AccountManager(manager.RyujinxClient,null);
        var channel=new UserChannelPersistence();
        GraphicsConfig.EnableShaderCache=true;
        GraphicsConfig.ResScale=1f;
        // ExecuteProgram retains the guest user channel and its loaded
        // system, while replacing the game, renderer and per-program cache.
        while (hnr_input(null)==0)
        {
            channel.ShouldRestart=false;
            int result=PlayProgram();
            if (result!=0 || !channel.ShouldRestart || hnr_input(null)!=0) return result;
            hnr_report(7,channel.Index,"正在切换游戏程序…");
            frames=inputEvents=0;
            sampled=null;
            visible=touchEnded=false;
            lastTouch=touchCount=previousButtons=previousSticks=leftMoves=rightMoves=0;
        }
        return 0;

        int PlayProgram()
        {
            var ui=new Mobile();
            Log("创建安卓 Vulkan 实例");
            var renderer=new VulkanRenderer(new Vk(new VulkanLibrary()),Surface,() => ["VK_KHR_surface","VK_KHR_android_surface"],null);
            renderer.Initialize(GraphicsDebugLevel.None);
            // CPU translation depends on the host ABI and memory mappings.
            // GPU-specific shader workarounds stay in the Vulkan renderer.
            bool lightning=RuntimeInformation.ProcessArchitecture==Architecture.Arm64 &&
                OperatingSystem.IsAndroidVersionAtLeast(30) && Environment.SystemPageSize==4096;
            MemoryManagerMode memory=lightning ? MemoryManagerMode.HostMapped : MemoryManagerMode.SoftwarePageTable;
            string zone=args.Length>5 ? args[5] : "UTC";
            Log("请求游戏时区 · "+zone);
            var config=new HLEConfiguration(fs,manager,content,account,channel,renderer,
                new PhoneAudio(),
                MemoryConfiguration.MemoryConfiguration4GiB,ui,SystemLanguage.SimplifiedChinese,
                RegionCode.China,Ryujinx.Common.Configuration.VSyncMode.Switch,false,false,ITickSource.RealityTickScalar,false,
                IntegrityCheckLevel.ErrorOnInvalid,0,0,zone,memory,
                true,AspectRatio.Fixed16x9,1f,false,"",MultiplayerMode.Disabled,false,"","",false,0,false,0);
            config.GameUpdatePath=Environment.GetEnvironmentVariable("HNR_UPDATE_PATH");
            config.ApplicationExit=()=>{Log("游戏程序请求退出");ui.leaveProgram=true;};
            int integrityFailure=0;
            config.ReportIntegrityFailure=(offset,size)=>{
                if (Interlocked.Exchange(ref integrityFailure,1)!=0) return;
                ui.leaveProgram=true;
                Log($"游戏资源完整性校验失败 · 0x0023F802 · 存储区偏移 0x{offset:X} · 请求 {size} 字节");
            };
            config.ReportBreak=(reason,rc)=>Log($"游戏请求中断 · 原因 {reason}"+(rc is uint code
                ? $" · 0x{code:X8} · 模块 {code & 511} · 描述 {(code >> 9) & 8191}" : ""));
            Log("初始化 ARM 与 GPU 通道");
            Device device=null;
            AdrenoCache cache=null;
            try
            {
                device=new Device(config);
                ui.motor=new Motor(device.Hid.Npads);
                Log("载入游戏程序");
                bool ok;
                bool cardHandle=game.StartsWith("xci-fd:",StringComparison.Ordinal);
                if (cardHandle || game.StartsWith("nsp-fd:",StringComparison.Ordinal))
                {
                    // RetailContent owns this descriptor through device.Dispose().
                    var handle=new Microsoft.Win32.SafeHandles.SafeFileHandle((nint)int.Parse(game.AsSpan(7)),false);
                    var input=new FileStream(handle,FileAccess.Read);
                    input.Position=0;
                    ok=cardHandle ? device.Processes.LoadXciStream(input,"current.xci") :
                        device.Processes.LoadNspStream(input,"current.nsp");
                }
                else ok=game.EndsWith(".xci",StringComparison.OrdinalIgnoreCase) ? device.LoadXci(game) : device.LoadNsp(game);
                if (!ok) return 5;
                if (Environment.GetEnvironmentVariable("HNR_UPDATE_PATH")!=null)
                {
                    if (!config.GameUpdateMatched) return 6;
                    Log("已载入匹配的游戏更新程序");
                }
                var application=device.Processes.ActiveApplication;
                cache = new AdrenoCache(Path.Combine(AppDataManager.GamesDirPath,application.ProgramId.ToString("x16"),"cache","vulkan"),Log);
                renderer.UseProgramCache(cache);
                string version=new string((application.DisplayVersion??"").Where(c=>char.IsAsciiLetterOrDigit(c)||c=='.'||c=='-').Take(16).ToArray());
                string origin=config.EmbeddedUpdate?"包内更新":config.GameUpdateMatched?"关联更新":"本体";
                Log($"程序 {application.ProgramId:X16} · {origin} · 显示版本 {(version.Length==0?"未知":version)}");
                device.Hid.Npads.Configure(new ControllerConfig { Player=PlayerIndex.Player1,Type=ControllerType.ProController });
                Log($"CPU · {config.ActiveCpu} · {Environment.SystemPageSize} 字节页 · 1× · {(OperatingSystem.IsAndroidVersionAtLeast(30) && lightning ? "memfd" : "标准内存")}");
                hnr_report(1,0,"游戏进程已载入");

                ui.Render(device,renderer,width,height);
            }
            finally
            {
                hnr_report(8,0,null);
                Log("正在关闭游戏进程");
                using (cache)
                {
                    if (device!=null)
                    {
                        device.Dispose();
                        device.DisposeGpu();
                    }
                    else renderer.Dispose();
                }
                Log("游戏进程与 Vulkan 资源已关闭");
            }
            return Volatile.Read(ref integrityFailure)!=0 ? 7 : 0;
        }
    }

    static void Failure(Exception e)
    {
        // Persist the result and managed call sites before the runtime aborts.
        // Exception messages and arguments may include private document paths.
        var trace=e;
        while (e is not LibHac.Common.HorizonResultException && e.InnerException!=null)
        {
            e=e.InnerException;
            if (e.StackTrace!=null) trace=e;
        }
        string diagnostic=e.GetType().Name;
        if (e is LibHac.Common.HorizonResultException failure)
        {
            var result=failure.ResultValue;
            diagnostic+=$" · 0x{result.Value:X8} · 模块 {result.Module} · 描述 {result.Description}";
        }
        var sites=new System.Diagnostics.StackTrace(trace,false).GetFrames()
            .Select(f=>f.GetMethod()).Where(m=>m?.DeclaringType!=null)
            .Select(m=>m.DeclaringType.Name+"."+m.Name).Take(16);
        Log($"本地运行异常 · {diagnostic} · 已提交 {Interlocked.Read(ref frames)} 帧 · {HnrGraphics.Stats()}");
        Log("异常调用 · "+string.Join(" ← ",sites));
#if HNR_LAB
        Console.Error.WriteLine(e);
#endif
    }
    public static int Main(string[] args)
    {
        AppDomain.CurrentDomain.UnhandledException+=(_,ev)=> { if (ev.ExceptionObject is Exception e) Failure(e); };
        try
        {
            Logger.RemoveTarget("console");
            // Formatting a message for every IPC request costs multiple
            // megabytes per second. Keep service warnings and audio diagnostics.
            Logger.SetEnable(LogLevel.Trace,false);
            // Record only the audio ABI, never the guest's debug strings.
            Logger.Updated+=(_,ev)=>{
                if(ev.Level!=LogLevel.Warning && ev.Level!=LogLevel.Info) return;
                string msg=ev.Message;
                bool rejected=msg.Contains("Library Revision REV",StringComparison.Ordinal);
                if (!rejected && !msg.Contains("Initializing with REV",StringComparison.Ordinal)) return;
                int pos=msg.LastIndexOf("REV",StringComparison.Ordinal)+3;
                int end=pos;
                while(end<msg.Length && char.IsAsciiDigit(msg[end])) end++;
                if(int.TryParse(msg.AsSpan(pos,end-pos),out int number))
                    Log($"音频渲染 · REV{number} · "+(rejected?"接口版本不受支持":"开始初始化"));
            };
            Log("HNR Android · "+RuntimeInformation.ProcessArchitecture);
            return Run(args);
        }
        catch(InvalidDataException e) when(Environment.GetEnvironmentVariable("HNR_UPDATE_PATH")!=null)
        {
            Failure(e);
            return 6;
        }
        catch(Exception e) { Failure(e); return 2; }
    }
}
