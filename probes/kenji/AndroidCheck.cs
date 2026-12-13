// SPDX-License-Identifier: MIT
using System;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;

namespace Ryujinx.Graphics.Gpu;

// Integration test only. Return the Android result to the actual game draw.
// No offline shader/texture capture, no network service and no silent fallback.
internal sealed class AndroidCheck : IDisposable
{
    private readonly Process adb;
    private int shaders, textures;
    private readonly TimeSpan timeout = TimeSpan.FromSeconds(15);

    internal AndroidCheck(string executable)
    {
        const string dir = "/data/local/tmp/hnr034";
        var start = new ProcessStartInfo(executable) {
            UseShellExecute = false, RedirectStandardInput = true,
            RedirectStandardOutput = true, CreateNoWindow = true,
            ArgumentList = { "-P", "15039", "-s", "emulator-5676", "shell", "-T",
                             $"LD_LIBRARY_PATH={dir} {dir}/guest-resources" }
        };
        adb = Process.Start(start);
        if (Read() != "HNR resources v1") throw new IOException("APK resource worker not ready");
        Console.WriteLine("HNR Android resource worker ready");
    }

    private string Read() => adb.StandardOutput.ReadLineAsync().WaitAsync(timeout)
        .GetAwaiter().GetResult() ?? throw new EndOfStreamException("Android resource worker closed");

    internal int Execute(int[] header, ReadOnlySpan<byte> data, ReadOnlySpan<byte> slots, Span<byte> dst)
    {
        lock (adb)
        {
            string request = Convert.ToHexString(MemoryMarshal.AsBytes(header.AsSpan())) +
                             Convert.ToHexString(data) + Convert.ToHexString(slots);
            adb.StandardInput.WriteAsync(request).WaitAsync(timeout).GetAwaiter().GetResult();
            adb.StandardInput.Flush();
            var reply = Read().Split(' ', 2);
            if (reply.Length != 2 || reply[1].Length != dst.Length * 2)
                throw new InvalidDataException("Android resource length");
            Convert.FromHexString(reply[1]).CopyTo(dst);
            if (header[0] == 1) shaders++;
            else textures++;
            return int.Parse(reply[0]);
        }
    }

    public void Dispose()
    {
        adb.StandardInput.Close();
        if (!adb.WaitForExit(10000) || adb.ExitCode != 0)
            throw new IOException("Android resource worker did not exit cleanly");
        adb.Dispose();
        Console.WriteLine($"HNR Android returned programs={shaders} texturePlanes={textures}");
    }
}
