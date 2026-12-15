// SPDX-License-Identifier: MIT
using System.Reflection;
using System.Security.Cryptography;
using Silk.NET.Vulkan;
using Ryujinx.Graphics.Vulkan;
using File = System.IO.File;
[assembly: System.Runtime.Versioning.SupportedOSPlatform("windows")]
var dir=Path.Combine(AppContext.BaseDirectory, Guid.NewGuid().ToString("N"));
var f=Path.Combine(dir,"spirv-v2.bin");
var p=Path.Combine(dir,"pipeline-v1.bin");
var props=new PhysicalDeviceProperties { DriverVersion=41, DeviceID=750, VendorID=42 };
AdrenoCache Open() {
    var cache=new AdrenoCache(dir,Console.WriteLine);
    cache.Open(props);
    return cache;
}
void check(bool pass,string label) {
    if(!pass) throw new Exception(label);
    Console.WriteLine("PASS "+label);
}
int calls=0;
byte[] opt(byte[] data){++calls;return data;}
byte[] src=new byte[20];BitConverter.GetBytes(0x07230203).CopyTo(src,0);
using(var a=Open()){
    a.Get(src,opt);a.Get(src,opt);
    check(calls==1&&a.Hits==1&&a.Added==1,"cold and repeated");
}
using(var tail=File.Open(f,FileMode.Append))tail.Write(new byte[17]);
using(var a=Open()){
    a.Get(src,opt);check(a.Hits==1&&calls==1&&new FileInfo(f).Length==88,"partial tail discarded, module intact");
}
var body=File.ReadAllBytes(f);body[79]^=0xff;File.WriteAllBytes(f,body);
using(var a=Open()){
    a.Get(src,opt);check(calls==2&&a.Added==1,"corrupt payload recompiled");
}
using(var a=Open()){
    Parallel.For(0,2000,i=>a.Get(src,opt));check(calls==2&&a.Hits==2000,"parallel indexed reads");
    var flags=BindingFlags.Instance|BindingFlags.NonPublic;
    var data=new byte[32];
    BitConverter.GetBytes(32).CopyTo(data,0);
    BitConverter.GetBytes(1).CopyTo(data,4);
    BitConverter.GetBytes(props.VendorID).CopyTo(data,8);
    BitConverter.GetBytes(props.DeviceID).CopyTo(data,12);
    Array.Resize(ref data,48);
    var load=typeof(AdrenoCache).GetMethod("LoadPipeline",flags);
    byte[] ReadPipeline()=>(byte[])load.Invoke(a,null);
    void WritePipeline(uint driver) {
        using var stream=new BinaryWriter(File.Create(p));
        stream.Write(driver);stream.Write(SHA256.HashData(data));stream.Write(data);
    }
    WritePipeline(41);
    check(ReadPipeline().SequenceEqual(data),"pipeline intact");
    WritePipeline(42);
    check(ReadPipeline()==null,"pipeline driver mismatch");
    data[21]^=1;WritePipeline(41);
    check(ReadPipeline()==null,"pipeline UUID mismatch");
    data[21]^=1;WritePipeline(41);
    byte[] tmp=File.ReadAllBytes(p);tmp[70]^=1;File.WriteAllBytes(p,tmp);
    check(ReadPipeline()==null,"pipeline payload corruption");
}

using(var a=Open()) {
    var source=(byte[])src.Clone();
    source[19]=0x32;
    int completed=0;
    byte[] run(byte[] data){Interlocked.Increment(ref completed);if (!SpinWait.SpinUntil(()=>a.Joined>0,5000)) throw new Exception("cold requests did not join");return data;}
    using var start=new ManualResetEventSlim(false);
    var jobs=Enumerable.Range(0,8).Select(i=>Task.Factory.StartNew(()=>{start.Wait();return a.Get(source,run);},TaskCreationOptions.LongRunning)).ToArray();
    start.Set();
    Task.WaitAll(jobs);
    check(completed==1&&a.Added==1&&a.Hits+a.Joined==7&&a.Joined>=1&&jobs.All(x=>x.Result.SequenceEqual(source)),"same cold shader coalesced");
    source[19]=0x33;
    bool propagated=false;
    try { a.Get(source,data=>throw new InvalidOperationException("compile error")); }
    catch(InvalidOperationException e) when(e.Message=="compile error") { propagated=true; }
    check(propagated,"failed compile propagated");
    check(a.Get(source,run).SequenceEqual(source)&&completed==2,"failed compile retry");
}
var fresh=(byte[])src.Clone();
fresh[19]=0x64;
byte[] quick=(byte[])fresh.Clone();
quick[18]=1;
using(var a=Open()) {
    a.BeginPlay();
    check(a.Get(src,opt,_=>quick).SequenceEqual(src),"warm disk wins during play");
    check(a.Get(fresh,opt,_=>quick).SequenceEqual(quick) &&
          a.Get(fresh,opt,_=>throw new Exception()).SequenceEqual(quick) &&
          a.LiveCompiled==1 && a.LiveReused==1 && a.Added==0,"live miss reused in memory only");
}
using(var a=Open()) {
    check(a.Get(fresh,opt,_=>throw new Exception()).SequenceEqual(fresh) && a.Added==1,"full rebuild next boot");
}
File.Delete(f);
File.Delete(p);
Directory.Delete(dir);
