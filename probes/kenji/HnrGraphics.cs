// SPDX-License-Identifier: MIT
using System;
using System.Collections.Generic;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using Ryujinx.Common.Memory;
using Ryujinx.Graphics.Texture;
using Ryujinx.Graphics.Shader;

namespace Ryujinx.Graphics.Gpu;

// This boundary runs after guest descriptor decoding and before Vulkan pipeline creation.
// The translator and the Vulkan backend must agree on both the module and the layout.
public static unsafe class HnrGraphics
{
    [StructLayout(LayoutKind.Sequential)]
    private readonly record struct Slot(int Set, int Local, int Binding);

#if HNR_MOBILE
    private const string Library = "libhnr_runtime.so";
    private static long lists, words, translationTicks;
    public static long TranslationMs => (long)(Interlocked.Read(ref translationTicks) * (1000d / System.Diagnostics.Stopwatch.Frequency));
    internal static void Commands(int length) { ++lists; words += length; }
#else
    private const string Library = "hnr_graphics";
#endif
    [DllImport(Library)]
    private static extern int hnr_link_spirv(byte* code, int size, Slot* slots, int count);

    [DllImport(Library)]
    private static extern int hnr_untile_slice(byte* src, int srcSize, byte* dst, int dstSize,
                                           int rowBytes, int rows, int gobHeight, int pitchGobs, int gobDepth, int z);

    [ThreadStatic] private static List<Slot> active;
    private static long planes, bytes, compressed, checkedPlanes, programs, bindings, otherLayouts;
    private static readonly bool Compare = Environment.GetEnvironmentVariable("HNR_COMPARE") == "1";

#if HNR_MOBILE
    public static string Stats() => $"GPFIFO {lists}/{words} · 纹理 {planes}（压缩 {compressed}）· SPIR-V {programs} · 重绑 {bindings} · CPU 转译累计 {TranslationMs} ms";
#else
    public static string Stats() => $"HNR graphics planes={planes} compressed={compressed} bytes={bytes} compared={checkedPlanes} otherLayouts={otherLayouts} spirv={programs} rebound={bindings}";

    private static readonly AndroidCheck Android =
        Environment.GetEnvironmentVariable("HNR_CHECK_ADB") is string adb ? new AndroidCheck(adb) : null;
    public static void FinishCheck() => Android?.Dispose();

#endif

    internal static SetBindingPair Resource(int set, int local, int host)
    {
        if (active == null || host == local) return new(set, host);
        active.Add(new(set, local, host));
        return new(set, local);
    }

    internal static ShaderProgram Translate(Func<ShaderProgram> translate)
    {
#if HNR_MOBILE
        long start = System.Diagnostics.Stopwatch.GetTimestamp();
#endif
        var previous = active;
        active = new();
        try
        {
            ShaderProgram program = translate();
            if (program.BinaryCode == null && active.Count == 0) return program;
            int result;
#if !HNR_MOBILE
            if (Android != null)
            {
                result = Android.Execute([1, program.BinaryCode.Length, active.Count], program.BinaryCode,
                    MemoryMarshal.AsBytes(CollectionsMarshal.AsSpan(active)), program.BinaryCode);
            }
            else
#endif
            {
                fixed (byte* code = program.BinaryCode)
                fixed (Slot* slots = CollectionsMarshal.AsSpan(active))
                    result = hnr_link_spirv(code, program.BinaryCode.Length, slots, active.Count);
            }
            if (result < 0) throw new InvalidOperationException($"SPIR-V linkage failed: {result}");
            Interlocked.Increment(ref programs);
            Interlocked.Add(ref bindings, result);
            if (active.Count == 0) return program;

            TextureDescriptor Link(TextureDescriptor d)
            {
                foreach (var slot in active)
                    if (slot.Set == d.Set && slot.Local == d.Binding)
                        return new(d.Set, slot.Binding, d.Type, d.Format, d.CbufSlot, d.HandleIndex,
                                   d.ArrayLength, d.Separate, d.Flags);
                return d;
            }

            var i = program.Info;
            var info = new ShaderProgramInfo(i.CBuffers.ToArray(), i.SBuffers.ToArray(),
                i.Textures.Select(Link).ToArray(), i.Images.Select(Link).ToArray(),
                i.Stage, i.GeometryVerticesPerPrimitive, i.GeometryMaxOutputVertices,
                i.ThreadsPerInputPrimitive, i.UsesFragCoord, i.UsesInstanceId, i.UsesDrawParameters,
                i.UsesRtLayer, i.ClipDistancesWritten, i.FragmentOutputMap);
            return new ShaderProgram(info, program.Language, program.BinaryCode);
        }
        finally
        {
            active = previous;
#if HNR_MOBILE
            Interlocked.Add(ref translationTicks, System.Diagnostics.Stopwatch.GetTimestamp() - start);
#endif
        }
    }

    internal static MemoryOwner<byte> Upload(int width, int height, int depth, int sliceDepth,
        int levels, int layers, int bw, int bh, int unit, int gy, int gz, int tileX,
        SizeInfo size, ReadOnlySpan<byte> data)
    {
        if (unit is not (1 or 2 or 4 or 8 or 16))
        {
            Interlocked.Increment(ref otherLayouts);
            return LayoutConverter.ConvertBlockLinearToLinear(width, height, depth, sliceDepth, levels,
                layers, bw, bh, unit, gy, gz, tileX, size, data);
        }
        int Row(int mip) => checked(((Math.Max(1, width >> mip) + bw - 1) / bw) * unit);
        int Rows(int mip) => (Math.Max(1, height >> mip) + bh - 1) / bh;
        int total = 0;
        for (int i = 0; i < levels; i++)
            total = checked(total + ((Row(i) + 3) & ~3) * Rows(i) * layers * Math.Max(1, sliceDepth >> i));
        var linear = MemoryOwner<byte>.Rent(total);
        try
        {
            int offset = 0, gob = gy, gobDepth = gz;
            using var reference = Compare ? LayoutConverter.ConvertBlockLinearToLinear(
                width, height, depth, sliceDepth, levels, layers, bw, bh, unit, gy, gz, tileX, size, data) : default;
            for (int mip = 0; mip < levels; mip++)
            {
                int widthBytes = Row(mip), rows = Rows(mip);
                int stride = (widthBytes + 3) & ~3;
                while (gob > 1 && rows <= gob * 4) gob >>= 1;
                int mipDepth = Math.Max(1, depth >> mip);
                if (mip > 0 && gobDepth > 1 && mipDepth <= gobDepth / 2) gobDepth >>= 1;
                int pitch = (widthBytes + 63) / 64;
                if (mipDepth >= gz && pitch > tileX && rows > gy * 8)
                    pitch = (pitch + tileX - 1) & -tileX;
                for (int layer = 0; layer < layers; layer++)
                for (int z = 0; z < Math.Max(1, sliceDepth >> mip); z++)
                {
                    int source = checked(layer * size.LayerSize + size.GetMipOffset(mip));
                    var input = data.Slice(source);
                    var output = linear.Span.Slice(offset, stride * rows);
#if !HNR_MOBILE
                    // Include complete GOB groups for this slice, never unrelated guest memory.
                    long footprint = (long)pitch * ((rows + 8*gob - 1)/(8*gob)) *
                                     (z/gobDepth + 1) * gobDepth * gob * 512;
                    if (Android != null && footprint <= 65536 && output.Length <= 65536 &&
                        Interlocked.Read(ref planes) % 19 == 0)
                    {
                        int length = Math.Min((int)footprint, input.Length);
                        Android.Execute([2, length, output.Length, widthBytes, rows, gob, pitch, gobDepth, z],
                            input[..length], default, output);
                    }
                    else
#endif
                    fixed (byte* src = input)
                    fixed (byte* dst = output)
                    {
                        int r = hnr_untile_slice(src, input.Length, dst, output.Length,
                                             widthBytes, rows, gob, pitch, gobDepth, z);
                        if (r != 0) throw new InvalidOperationException($"NVN texture size: {r} at {widthBytes}x{rows}");
                    }
                    if (Compare)
                    {
                        for (int y = 0; y < rows; ++y)
                            if (!output.Slice(y*stride, widthBytes).SequenceEqual(
                                reference.Span.Slice(offset + y*stride, widthBytes)))
                                throw new InvalidOperationException($"Texture mismatch: mip={mip} layer={layer} y={y}");
                        Interlocked.Increment(ref checkedPlanes);
                    }
                    Interlocked.Increment(ref planes);
                    if (bw > 1 || bh > 1) Interlocked.Increment(ref compressed);
                    offset += output.Length;
                }
            }
            Interlocked.Add(ref bytes, total);
            return linear;
        }
        catch { linear.Dispose(); throw; }
    }
}
