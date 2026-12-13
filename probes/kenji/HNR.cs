// SPDX-License-Identifier: MIT
using System;
using System.IO;
using Ryujinx.Graphics.GAL;
using Ryujinx.Headless;
using Ryujinx.HLE.HOS.Services.Hid;

internal static class HNR {
    internal static volatile int Count;
    private static readonly bool TestPad = Environment.GetEnvironmentVariable("HNR_PAD") == "1";
    private static readonly GamepadInput[] pad = new GamepadInput[1];
    private static readonly bool Resume = Environment.GetEnvironmentVariable("HNR_RESUME") == "1";
    private static int phase;
    internal static bool Drive(Ryujinx.HLE.Switch device) {
        int frame = Count;
        if (!TestPad) return false;
        if (Resume && frame >= 720 && frame < 1200) {
            // Continue, most recent checkpoint, confirmation. Only use the
            // disposable copy of the opening's own automatically created save.
            bool press = (frame - 720) % 110 < 8;
            pad[0] = new GamepadInput { PlayerId = PlayerIndex.Player1, Buttons = press ? ControllerKeys.A : 0 };
            device.Hid.Npads.Update(pad);
            int menu = press ? -1 : -2;
            if (phase != menu) Console.WriteLine($"HNR input frame={frame} confirm={press}");
            phase = menu;
            return true;
        }
        if (frame < 2520) return false;
        int next = frame < 2640 ? 1 : frame < 2685 ? 2 : frame < 2750 ? 3 : frame < 2840 ? 4 : 5;
        pad[0] = new GamepadInput {
            PlayerId = PlayerIndex.Player1,
            LStick = new JoystickPosition { Dy = next == 1 || next == 4 ? 31000 : 0 },
            RStick = new JoystickPosition { Dx = next == 3 ? 23800 : 0 }
        };
        device.Hid.Npads.Update(pad);
        if (phase != next) {
            phase = next;
            Console.WriteLine($"HNR input frame={frame} ly={pad[0].LStick.Dy} rx={pad[0].RStick.Dx}");
        }
        return true;
    }
    private static int n;
    internal static void Frame(object sender, ScreenCaptureImageInfo pixels) {
        int id=++n;
        if (Count % 150 == 0 || id == 1) Console.WriteLine(Ryujinx.Graphics.Gpu.HnrGraphics.Stats());
        int changed=0;
        byte[] data=pixels.Data;
        for(int i=0;i<data.Length;i+=16)
            if(data[i]>20||data[i+1]>20||data[i+2]>20) changed++;
        Console.WriteLine($"HNR readback frame={Count} size={pixels.Width}x{pixels.Height} lit={changed} BGRA={pixels.IsBgra} flip={pixels.FlipX},{pixels.FlipY}");
        if (changed<20 || id>220) return;
        string root=Environment.GetEnvironmentVariable("HNR_READBACK");
        File.WriteAllBytes(Path.Combine(root,$"capture-{Count:D5}-{pixels.Width}-{pixels.Height}-{(pixels.IsBgra?1:0)}-{(pixels.FlipX?1:0)}-{(pixels.FlipY?1:0)}.bin"),data);
    }
    public static void Main(string[] args) {
        System.Runtime.Loader.AssemblyLoadContext.Default.Resolving+=(ctx,id)=>{
            if(id.Name!="Microsoft.IO.RecyclableMemoryStream") return null;
            return ctx.LoadFromAssemblyPath(Path.Combine(AppContext.BaseDirectory,id.Name+".dll"));
        };
        Console.WriteLine("HNR desktop run - Kenji 2.0.5 renderer");
        try {
            HeadlessRyujinx.Entrypoint(args);
            Console.WriteLine(Ryujinx.Graphics.Gpu.HnrGraphics.Stats());
            Ryujinx.Graphics.Gpu.HnrGraphics.FinishCheck();
            Console.WriteLine($"HNR end reached after disposal frames={Count}");
            if (Count == 0) Environment.ExitCode = 3;
        }
        catch(Exception ex) { Console.Error.WriteLine(ex);Environment.ExitCode=2; }
    }
}
