// SPDX-License-Identifier: MIT
using System;
using System.IO;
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
    internal static void Log(string text) => hnr_report(0,0,text);
    static long frames;
    static bool visible;
    static string sampled;
    static long inputEvents;
    static int leftMoves, rightMoves, previousSticks;
    static int previousButtons;
    static readonly int[] pad = new int[5];
    static readonly GamepadInput[] input = new GamepadInput[1];
    static readonly ControllerKeys[] buttons = {
        ControllerKeys.B,ControllerKeys.Y,ControllerKeys.Minus,ControllerKeys.Plus,
        ControllerKeys.DpadUp,ControllerKeys.DpadDown,ControllerKeys.DpadLeft,ControllerKeys.DpadRight,
        ControllerKeys.A,ControllerKeys.X,ControllerKeys.L,ControllerKeys.R,
        ControllerKeys.Zl,ControllerKeys.Zr,ControllerKeys.LStick,ControllerKeys.RStick
    };

    public IHostUITheme HostUITheme { get; } = new HeadlessHostUiTheme();
    public IDynamicTextInputHandler CreateDynamicTextInputHandler() => new HeadlessDynamicTextInputHandler();
    public bool DisplayInputDialog(SoftwareKeyboardUIArgs args, out string text) { text="HNR"; return true; }
    public bool DisplayMessageDialog(string title, string msg) { Log("系统消息 · 游戏请求确认"); return false; }
    public bool DisplayMessageDialog(ControllerAppletUIArgs args) => true;
    public bool DisplayCabinetDialog(out string text) { text=""; return false; }
    public void DisplayCabinetMessageDialog() => Log("不支持 NFC");
    public void ExecuteProgram(Device device, ProgramSpecifyKind kind, ulong value) => throw new NotSupportedException();
    public bool DisplayErrorAppletDialog(string title, string msg, string[] labels) { Log("游戏调用错误小程序"); return false; }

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
    }

    static void Render(Device device, VulkanRenderer renderer, int width, int height)
    {

        renderer.Window.SetSize(width,height);
        renderer.ScreenCaptured += Sample;
        var info=renderer.GetHardwareInfo();
        Log("Vulkan · "+info.GpuVendor+" · "+info.GpuModel+" · "+info.GpuDriver);
        string GraphicsStats() => HnrGraphics.Stats() +
            (renderer.OptimizeAdreno ? $" · Adreno 750 优化 {renderer.HnrOptimized}" : "");
        ((IRenderer)renderer).RunLoop(() => {
            device.Gpu.SetGpuThread();
            device.Gpu.InitializeShaderCache(CancellationToken.None);
            Log("GPU 指令队列就绪");
            long heartbeat=Environment.TickCount64, report=heartbeat, reportedFrames=0;
            while (hnr_input(pad)==0)
            {
                Controls(device);
                if (device.WaitFifo())
                {
                    device.Statistics.RecordFifoStart();
                    device.ProcessFrame();
                    device.Statistics.RecordFifoEnd();
                }
                while (device.ConsumeFrameAvailable())
                {
                    if (!visible && frames%10==0) renderer.Screenshot();
                    device.PresentFrame(static () => {});
                    ++frames;
                    if (!visible && sampled!=null)
                    {
                        visible=true;
                        hnr_report(2,frames,sampled);
                    }
                }
                long now=Environment.TickCount64;
                if (now-heartbeat>=500)
                {
                    heartbeat=now;
                    hnr_report(3,frames,"");
                }
                if (now-report>=10000)
                {
                    double rate=1000.0*(frames-reportedFrames)/(now-report);
                    Log($"Vulkan 已提交 {frames} · 最近 {(now-report)/1000} 秒 {rate:F1} 帧/秒 · {GraphicsStats()} · 按键 {inputEvents} · 左右摇杆 {leftMoves}/{rightMoves} · 托管堆 {GC.GetTotalMemory(false)>>20} MiB");
                    report=now;
                    reportedFrames=frames;
                }
            }
            Log($"GPU 结束 · {frames} 帧 · {GraphicsStats()} · 按键 {inputEvents} · 左右摇杆 {leftMoves}/{rightMoves} · 托管堆 {GC.GetTotalMemory(false)>>20} MiB");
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
        GraphicsConfig.EnableShaderCache=false;
        GraphicsConfig.ResScale=1f;
        Log("创建安卓 Vulkan 实例");
        var renderer=new VulkanRenderer(new Vk(new VulkanLibrary()),Surface,() => ["VK_KHR_surface","VK_KHR_android_surface"],null);
        string zone=args.Length>5 ? args[5] : "UTC";
        Log("请求游戏时区 · "+zone);
        var config=new HLEConfiguration(fs,manager,content,account,channel,renderer,
            new PhoneAudio(),
            MemoryConfiguration.MemoryConfiguration4GiB,new Mobile(),SystemLanguage.SimplifiedChinese,
            RegionCode.China,Ryujinx.Common.Configuration.VSyncMode.Switch,false,false,ITickSource.RealityTickScalar,false,
            IntegrityCheckLevel.ErrorOnInvalid,0,0,zone,MemoryManagerMode.SoftwarePageTable,
            true,AspectRatio.Fixed16x9,1f,false,"",MultiplayerMode.Disabled,false,"","",false,0,false,0);
        Log("初始化 ARM 与 GPU 通道");
        var device=new Device(config);
        bool initialized=false;
        try
        {
            renderer.Initialize(GraphicsDebugLevel.None);
            initialized=true;
            Log("载入游戏程序");
            bool ok;
            if (game.StartsWith("xci-fd:",StringComparison.Ordinal))
            {
                // RetailContent owns this descriptor through device.Dispose().
                var handle=new Microsoft.Win32.SafeHandles.SafeFileHandle((nint)int.Parse(game.AsSpan(7)),false);
                var input=new FileStream(handle,FileAccess.Read);
                input.Position=0;
                ok=device.Processes.LoadXciStream(input,"current.xci");
            }
            else ok=game.EndsWith(".xci",StringComparison.OrdinalIgnoreCase) ? device.LoadXci(game) : device.LoadNsp(game);
            if (!ok) return 5;
            device.Hid.Npads.Configure(new ControllerConfig { Player=PlayerIndex.Player1,Type=ControllerType.ProController });
            hnr_report(1,0,"游戏进程已载入");

            Render(device,renderer,width,height);
        }
        finally
        {
            Log("正在关闭游戏进程");
            device.Dispose();
            if (initialized) device.DisposeGpu();
            Log("游戏进程与 Vulkan 资源已关闭");
        }
        return 0;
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
            Log("HNR Android · "+RuntimeInformation.ProcessArchitecture);
            return Run(args);
        }
        catch(Exception e) { Failure(e); return 2; }
    }
}
