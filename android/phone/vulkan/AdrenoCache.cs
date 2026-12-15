// SPDX-License-Identifier: MIT
using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Security.Cryptography;
using System.Threading;
using Silk.NET.Vulkan;

namespace Ryujinx.Graphics.Vulkan
{
    // Scoped by user and program. Vulkan driver data is validated separately
    // from SPIRV-Tools output. Guest shader state stays in the core title cache.
    public sealed class AdrenoCache : IDisposable
    {
        private const int Limit = 96 << 20;
        private const int ModuleLimit = 4 << 20;
        private const int Header = 4 + 32 + 32;
        private readonly Dictionary<string, long> _index = new();
        private readonly Action<string> _log;
        private FileStream _file;
        private readonly Dictionary<string, Lazy<byte[]>> _pending = new();
        // Short-pass output is only used in the current session. On the
        // next boot, guest program replay produces full-quality disk entries.
        private readonly Dictionary<string, byte[]> _live = new();
        private int _liveBytes, _compiled, _reused;
        private volatile bool _playing;
        public void BeginPlay() => _playing = true;
        public int LiveCompiled => Volatile.Read(ref _compiled);
        public int LiveReused => Volatile.Read(ref _reused);
        private int _hits, _added, _joined;
        public int Joined => Volatile.Read(ref _joined);
        public int Hits => Volatile.Read(ref _hits);
        public int Added => Volatile.Read(ref _added);

        private long _optimizeTicks, _pipelineTicks;
        private int _pipelines;
        public int Pipelines => Volatile.Read(ref _pipelines);
        public long OptimizeMs => (long)(Interlocked.Read(ref _optimizeTicks) * (1000d / Stopwatch.Frequency));
        public long PipelineMs => (long)(Interlocked.Read(ref _pipelineTicks) * (1000d / Stopwatch.Frequency));

        internal void PipelineCreated(long start)
        {
            Interlocked.Add(ref _pipelineTicks, Stopwatch.GetTimestamp() - start);
            Interlocked.Increment(ref _pipelines);
        }

        private const int MaxPipelineBytes = 48 << 20;
        private readonly string _directory;
        private string _path;
        private uint _driver;
        private byte[] _header;
        private byte[] _lastDigest;

        private bool Compatible(ReadOnlySpan<byte> data) =>
            data.Length > 32 && data.Length <= MaxPipelineBytes && data[..32].SequenceEqual(_header);

        private byte[] LoadPipeline()
        {
            if (!File.Exists(_path)) return null;
            try
            {
                using var file = File.OpenRead(_path);
                if (file.Length > 68 && file.Length <= MaxPipelineBytes + 36)
                {
                    using var reader = new BinaryReader(file);
                    uint driver = reader.ReadUInt32();
                    byte[] digest = reader.ReadBytes(32);
                    byte[] data = reader.ReadBytes((int)file.Length-36);
                    if (driver==_driver && Compatible(data) && digest.AsSpan().SequenceEqual(SHA256.HashData(data)))
                    {
                        _lastDigest=digest;
                        return data;
                    }
                }
                _log("Vulkan 管线缓存 · 驱动不匹配或校验失败，重新生成");
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                _log("管线缓存读取失败 · " + e.GetType().Name);
            }
            return null;
        }

        internal unsafe void Restore(Vk vk, Device device, PipelineCache destination)
        {
            byte[] existing = LoadPipeline();
            if (existing == null) return;
            PipelineCache source = default;
            Result result;
            fixed (byte* p = existing)
            {
                PipelineCacheCreateInfo info = new()
                {
                    SType = StructureType.PipelineCacheCreateInfo,
                    InitialDataSize = (nuint)existing.Length,
                    PInitialData = p
                };
                result = vk.CreatePipelineCache(device, in info, null, out source);
            }
            if (result == Result.Success)
            {
                try
                {
                    result = vk.MergePipelineCaches(device, destination, 1, &source);
                }
                finally
                {
                    vk.DestroyPipelineCache(device, source, null);
                }
                if (result == Result.Success)
                {
                    _log($"Vulkan 管线缓存 · 已合并 {existing.Length >> 10} KiB");
                    return;
                }
            }
            _log("Vulkan 管线缓存不可用，重新生成 · " + result);
            _lastDigest = null;
        }

        internal unsafe void Save(Vk vk, Device device, PipelineCache cache)
        {
            nuint size=0;
            Result result=vk.GetPipelineCacheData(device,cache,&size,null);
            if (result==Result.Success && size<=32) return; // No pipeline payload.
            if (result!=Result.Success || size>MaxPipelineBytes)
            {
                _log($"跳过管线缓存写回 · {result} · {size} 字节");
                return;
            }
            byte[] data=new byte[(int)size];
            fixed (byte* p=data)
                result=vk.GetPipelineCacheData(device,cache,&size,p);
            if (result!=Result.Success || (nuint)data.Length!=size || !Compatible(data))
            {
                _log($"管线缓存提取失败 · {result} · {size} 字节");
                return;
            }
            byte[] digest=SHA256.HashData(data);
            if (digest.AsSpan().SequenceEqual(_lastDigest))
            {
                _log("Vulkan 管线缓存 · 内容未变");
                return;
            }
            try
            {
                using (var file=new BinaryWriter(File.Create(_path+".tmp")))
                {
                    file.Write(_driver);
                    file.Write(digest);
                    file.Write(data);
                }
                File.Move(_path+".tmp",_path,true);
                _log($"Vulkan 管线缓存 · 已保存 {data.Length >> 10} KiB");
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                _log("管线缓存写回失败 · "+e.GetType().Name);
            }
        }

        public AdrenoCache(string directory, Action<string> log)
        {
            _log = log;
            _directory=directory;
        }

        internal unsafe void Open(PhysicalDeviceProperties properties, bool optimizeAdreno = true)
        {
            string directory=_directory;
            _path=Path.Combine(directory,"pipeline-v1.bin");
            _driver=properties.DriverVersion;
            _header=new byte[32];
            BinaryPrimitives.WriteUInt32LittleEndian(_header,32);
            BinaryPrimitives.WriteUInt32LittleEndian(_header.AsSpan(4),1);
            BinaryPrimitives.WriteUInt32LittleEndian(_header.AsSpan(8),properties.VendorID);
            BinaryPrimitives.WriteUInt32LittleEndian(_header.AsSpan(12),properties.DeviceID);
            new ReadOnlySpan<byte>(properties.PipelineCacheUuid,16).CopyTo(_header.AsSpan(16));
            try
            {
                Directory.CreateDirectory(directory);
                if (!optimizeAdreno) return;
                // Bump the file version when changing the optimizer or its options.
                _file = new FileStream(Path.Combine(directory, "spirv-v2.bin"),
                    FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.Read);
                Span<byte> head = stackalloc byte[Header];
                long valid = 0;
                while (_file.Length <= Limit && valid + Header <= _file.Length)
                {
                    _file.ReadExactly(head);
                    int size = BinaryPrimitives.ReadInt32LittleEndian(head);
                    if (!ValidSize(size) || valid + Header + size > _file.Length) break;
                    _index[Convert.ToHexString(head[4..36])] = valid;
                    valid += Header + size;
                    _file.Position = valid;
                }
                if (valid != _file.Length)
                {
                    _log($"SPIR-V 缓存 · 丢弃无效尾部 {_file.Length-valid} 字节");
                    _file.SetLength(valid);
                }
                _log($"SPIR-V 缓存 · 已索引 {_index.Count} 个模块 · {valid >> 10} KiB");
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                Disable(e);
            }
        }

        private static bool ValidSize(int size) => size >= 20 && size <= ModuleLimit && (size & 3) == 0;

        // Serialise file operations only. Expensive cold optimizations run in parallel.
        internal byte[] Get(byte[] source, Func<byte[], byte[]> optimize, Func<byte[], byte[]> live = null)
        {
            byte[] key = SHA256.HashData(source);
            string name = Convert.ToHexString(key);
            Lazy<byte[]> request;
            bool owner;
            lock (_index)
            {
                if (_live.TryGetValue(name, out byte[] quick))
                {
                    _reused++;
                    return quick;
                }
                if (_file != null && _index.TryGetValue(name, out long offset))
                {
                    try
                    {
                        _file.Position = offset;
                        Span<byte> head = stackalloc byte[Header];
                        _file.ReadExactly(head);
                        int size = BinaryPrimitives.ReadInt32LittleEndian(head);
                        if (ValidSize(size) && head[4..36].SequenceEqual(key))
                        {
                            byte[] payload = new byte[size];
                            _file.ReadExactly(payload);
                            if (BinaryPrimitives.ReadUInt32LittleEndian(payload) == 0x07230203 &&
                                head[36..].SequenceEqual(SHA256.HashData(payload)))
                            {
                                _hits++;
                                return payload;
                            }
                        }
                        _index.Remove(name);
                        _log("SPIR-V 缓存 · 模块校验失败，重新优化");
                    }
                    catch (IOException e) { Disable(e); }
                }
                // A single shader often belongs to many programs. Only workers
                // requesting identical input wait for each other on a cold start.
                owner = !_pending.TryGetValue(name, out request);
                if (owner)
                {
                    bool fast = _playing && live != null;
                    request = new Lazy<byte[]>(() => OptimizeAndStore(source, key, name, fast ? live : optimize, fast));
                    _pending.Add(name, request);
                }
                else _joined++;
            }
            try { return request.Value; }
            finally
            {
                if (owner) lock (_index) _pending.Remove(name);
            }
        }

        private byte[] OptimizeAndStore(byte[] source, byte[] key, string name, Func<byte[], byte[]> optimize, bool fast)
        {
            long start=Stopwatch.GetTimestamp();
            byte[] result = optimize(source);
            Interlocked.Add(ref _optimizeTicks, Stopwatch.GetTimestamp() - start);
            lock (_index)
            {
                if (fast)
                {
                    _compiled++;
                    if (ValidSize(result.Length) && _liveBytes + result.Length <= 16 << 20)
                    {
                        _live.Add(name, result);
                        _liveBytes += result.Length;
                    }
                    return result;
                }
                if (_file != null && ValidSize(result.Length) && !_index.ContainsKey(name))
                {
                    try
                    {
                        long offset = _file.Length;
                        if (offset + Header + result.Length > Limit) return result;
                        _file.Position = offset;
                        Span<byte> head = stackalloc byte[Header];
                        BinaryPrimitives.WriteInt32LittleEndian(head, result.Length);
                        key.CopyTo(head[4..36]);
                        SHA256.HashData(result, head[36..]);
                        _file.Write(head);
                        _file.Write(result);
                        _index.Add(name, offset);
                        _added++;
                    }
                    catch (IOException e) { Disable(e); }
                }
            }
            return result;
        }

        private void Disable(Exception e)
        {
            _log("SPIR-V 缓存不可用 · " + e.GetType().Name + " · 本次使用实时优化");
            Dispose();
        }

        public void Dispose()
        {
            lock (_index)
            {
                try { _file?.Dispose(); }
                catch (IOException e) { _log("SPIR-V 缓存写回失败 · " + e.GetType().Name); }
                _file = null;
            }
        }
    }
}
