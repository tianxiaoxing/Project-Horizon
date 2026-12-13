// SPDX-License-Identifier: MIT
using System;
using System.Runtime.InteropServices;
using System.Threading;
using Ryujinx.Audio.Backends.Common;
using Ryujinx.Audio.Common;
using Ryujinx.Audio.Integration;
using Ryujinx.Memory;
using Direction=Ryujinx.Audio.Integration.IHardwareDeviceDriver.Direction;

// The HLE audio mixer converts surround/float buffers to interleaved PCM16.
// Writes are bounded so a disconnected output cannot stall shutdown.
internal sealed class PhoneAudio : IHardwareDeviceDriver
{
    readonly ManualResetEvent update = new(false);
    readonly ManualResetEvent pause = new(true);
    public static bool IsSupported => true;
    public float Volume { get; set; } = 1;
    public ManualResetEvent GetUpdateRequiredEvent() => update;
    public ManualResetEvent GetPauseEvent() => pause;
    public bool SupportsSampleRate(uint rate) => rate is 48000 or 44100;
    public bool SupportsSampleFormat(SampleFormat format) => format==SampleFormat.PcmInt16;
    public bool SupportsDirection(Direction direction) => direction==Direction.Output;
    public bool SupportsChannelCount(uint channels) => channels==2;
    public void Dispose() => pause.Dispose();
    public IHardwareDeviceSession OpenDeviceSession(Direction direction, IVirtualMemoryManager memory,
        SampleFormat format, uint rate, uint channels)
        => new Output(this,memory,format,rate,channels);

    sealed class Output : HardwareDeviceSessionOutputBase
    {
        const string Lib="libaaudio.so";
        [DllImport(Lib)] static extern int AAudio_createStreamBuilder(out nint builder);
        [DllImport(Lib)] static extern void AAudioStreamBuilder_setSampleRate(nint builder,int rate);
        [DllImport(Lib)] static extern void AAudioStreamBuilder_setChannelCount(nint builder,int channels);
        [DllImport(Lib)] static extern void AAudioStreamBuilder_setFormat(nint builder,int format);
        [DllImport(Lib)] static extern int AAudioStreamBuilder_openStream(nint builder,out nint stream);
        [DllImport(Lib)] static extern int AAudioStreamBuilder_delete(nint builder);
        [DllImport(Lib)] static extern int AAudioStream_requestStart(nint stream);
        [DllImport(Lib)] static extern int AAudioStream_requestStop(nint stream);
        [DllImport(Lib)] static extern int AAudioStream_close(nint stream);
        [DllImport(Lib)] static extern int AAudioStream_write(nint stream,byte[] pcm,int frames,long timeout);

        readonly PhoneAudio owner;
        nint stream;
        ulong played;
        float volume=1;
        bool running, hasSignal;
        long accepted, shortWrites;
        public Output(PhoneAudio device,IVirtualMemoryManager memory,SampleFormat format,uint rate,uint channels)
            :base(memory,format,rate,channels)
        {
            owner=device;
            int rc=AAudio_createStreamBuilder(out var builder);
            if(rc==0)
            {
                try
                {
                    AAudioStreamBuilder_setSampleRate(builder,(int)rate);
                    AAudioStreamBuilder_setChannelCount(builder,(int)channels);
                    AAudioStreamBuilder_setFormat(builder,1);
                    rc=AAudioStreamBuilder_openStream(builder,out stream);
                }
                finally { AAudioStreamBuilder_delete(builder); }
            }
            Mobile.Log(rc==0?$"AAudio · {rate} Hz · {channels} 声道":$"AAudio 打开失败 {rc} · 静音");
        }
        public override void QueueBuffer(AudioBuffer buffer)
        {
            ulong frames=GetSampleCount(buffer);
            lock(this)
            {
                if(stream!=0 && running && frames>0)
                {
                    float scale=Math.Clamp(volume*owner.Volume,0,1);
                    byte[] data=buffer.Data;
                    int length=checked((int)frames*(int)RequestedChannelCount*2);
                    if(data==null || length>data.Length) throw new ArgumentException("Audio buffer");
                    if(scale!=1)
                    {
                        data=data.AsSpan(0,length).ToArray();
                        foreach(ref short sample in MemoryMarshal.Cast<byte,short>(data))
                            sample=(short)(sample*scale);
                    }
                    int result=AAudioStream_write(stream,data,(int)frames,15000000);
                    if(result<0) Disconnect(result);
                    else
                    {
                        accepted+=result;
                        if(result<(int)frames) shortWrites++;
                        if(!hasSignal && data.AsSpan(0,result*(int)RequestedChannelCount*2).ContainsAnyExcept((byte)0))
                        {
                            hasSignal=true;
                            Mobile.Log("AAudio 已接收非静音样本");
                        }
                    }
                }
            }
            Interlocked.Add(ref played,frames);
            owner.update.Set();
        }
        void Disconnect(int result)
        {
            Mobile.Log($"AAudio 中断 {result} · 静音");
            AAudioStream_close(stream);
            stream=0;
        }
        public override void Start()
        {
            lock(this)
            {
                if(stream==0 || running) return;
                int rc=AAudioStream_requestStart(stream);
                if(rc<0) Disconnect(rc);
                else running=true;
            }
        }
        public override void Stop()
        {
            lock(this)
            {
                if(stream!=0 && running) AAudioStream_requestStop(stream);
                running=false;
            }
        }
        public override void PrepareToClose() => Stop();
        public override void Dispose()
        {
            lock(this)
            {
                if(accepted!=0) Mobile.Log($"AAudio 接收 {accepted} 个采样帧 · 部分写入 {shortWrites} 次");
                accepted=0;
                if(stream!=0) AAudioStream_close(stream);
                stream=0;
            }
        }
        public override bool WasBufferFullyConsumed(AudioBuffer buffer) => true;
        public override ulong GetPlayedSampleCount() => Interlocked.Read(ref played);
        public override void SetVolume(float value) => volume=value;
        public override float GetVolume() => volume;
    }
}
