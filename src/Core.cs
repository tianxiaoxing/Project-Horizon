// SPDX-License-Identifier: MIT
using System;
using System.Collections.Generic;
using System.Security.Cryptography;
using System.Threading;
namespace Hnr {
public sealed class Fault : Exception { public string Code {get;} public Fault(string code):base(code){Code=code;} }
public sealed class Capabilities {
 public int ApiVersion=1;
 public string Backend="bounded-a64-interpreter-v1";
 public bool NativeExecution=false, GeneralNro=false, Graphics=false, Audio=false;
 public string[] Instructions={"MOVZ Xd,#imm16","SVC #7 (ExitProcess)"};
}
public interface IBackend { Capabilities Query(); Session Create(ProgramDescriptor program); }
public sealed class ProgramDescriptor {
 readonly byte[] bytes;
 public string Sha256 {get;}
 public uint TextOffset {get;} public uint TextSize {get;} public uint BssSize {get;}
 public byte[] Image {get {return (byte[])bytes.Clone();}}
 internal ProgramDescriptor(byte[] b,uint t,uint s,uint z){bytes=(byte[])b.Clone();TextOffset=t;TextSize=s;BssSize=z;Sha256=Convert.ToHexString(SHA256.HashData(b));}
}
public static class Nro {
 public const uint MaxImage=16*1024*1024;
 static uint U(byte[] b,int p){return (uint)(b[p]|b[p+1]<<8|b[p+2]<<16|b[p+3]<<24);}
 public static ProgramDescriptor Parse(byte[] input){
  if(input==null || input.Length<0x80 || input.Length>MaxImage)throw new Fault("SIZE");
  var b=(byte[])input.Clone();
  if(U(b,0x10)!=0x304f524e)throw new Fault("MAGIC");
  if(U(b,0x14)!=0 || U(b,0x1c)!=0)throw new Fault("VERSION_FLAGS");
  if(U(b,0x18)!=(uint)b.Length)throw new Fault("DECLARED_SIZE");
  // Deliberately narrow canonical subset: no MOD0, assets, dynamic linking or API metadata.
  if(U(b,4)!=0)throw new Fault("MOD0_UNSUPPORTED");
  for(int p=0x64;p<0x80;p+=4)if(U(b,p)!=0)throw new Fault("METADATA_UNSUPPORTED");
  ulong end=0; uint text=0,ts=0;
  for(int i=0;i<3;i++){
   uint off=U(b,0x20+8*i), size=U(b,0x24+8*i);
   if((off&0xfff)!=0 || (size&0xfff)!=0 || size==0 || (ulong)off+size>(ulong)b.Length || off<end)throw new Fault("SEGMENT");
   if(i==0){if(off!=0 || size<0x1000)throw new Fault("TEXT");text=off;ts=size;}
   end=(ulong)off+size;
  }
  if(end!=(ulong)b.Length || (ulong)b.Length+U(b,0x38)>MaxImage)throw new Fault("MEMORY_LIMIT");
  return new ProgramDescriptor(b,text,ts,U(b,0x38));
 }
}
public sealed class RuntimeEvent { public string SessionId {get;set;} public string Kind {get;set;} public string Detail {get;set;} }
public enum SessionState { Created, Running, Exited, Stopped, Faulted }
public sealed class Interpreter : IBackend {
 public Capabilities Query(){return new Capabilities();}
 public Session Create(ProgramDescriptor p){if(p==null)throw new ArgumentNullException(nameof(p));return new Session(p);}
}
public sealed class Session {
 readonly ProgramDescriptor program;
 readonly List<RuntimeEvent> events=new List<RuntimeEvent>();
 readonly object gate=new object();
 int stop;
 public string Id {get;}=Guid.NewGuid().ToString("N");
 public SessionState State {get;private set;}=SessionState.Created;
 public RuntimeEvent[] Events {get {lock(gate)return events.ToArray();}}
 internal Session(ProgramDescriptor p){program=p;Emit("created",p.Sha256);}
 void Emit(string k,string d){lock(gate)events.Add(new RuntimeEvent{SessionId=Id,Kind=k,Detail=d});}
 public void Stop(){Interlocked.Exchange(ref stop,1);}
 public ulong Run(int budget=1024){
  lock(gate){if(State!=SessionState.Created)throw new Fault("SESSION_STATE");State=SessionState.Running;}
  Emit("running","interpreted; no executable host memory");
  try {
   if(budget<1 || budget>100000)throw new Fault("BUDGET_RANGE");
   byte[] mem=program.Image; ulong[] x=new ulong[32];
   // Narrow fixture entry contract: +0x80, NOT a general NRO ABI entry.
   uint pc=0x80;
   for(int n=0;n<budget;n++,pc+=4){
    if(Volatile.Read(ref stop)!=0){State=SessionState.Stopped;Emit("stopped","requested");return 0;}
    if((ulong)pc+4>program.TextOffset+program.TextSize)throw new Fault("FETCH_BOUNDS");
    uint w=(uint)(mem[pc]|mem[pc+1]<<8|mem[pc+2]<<16|mem[pc+3]<<24);
    if((w&0xffe00000)==0xd2800000){int rd=(int)(w&31);if(rd!=31)x[rd]=(w>>5)&0xffff;continue;}
    if((w&0xffe0001f)==0xd4000001){uint svc=(w>>5)&0xffff; if(svc!=7)throw new Fault("SVC_UNSUPPORTED");State=SessionState.Exited;Emit("exited",x[0].ToString());return x[0];}
    throw new Fault("INSTRUCTION_UNSUPPORTED");
   }
   throw new Fault("BUDGET_EXHAUSTED");
  }catch(Fault f){State=SessionState.Faulted;Emit("fault",f.Code);throw;}
 }
}
// No host filesystem access: virtual keys only; dictionaries are scoped by program digest.
public sealed class SaveStore {
 readonly Dictionary<string,Dictionary<string,byte[]>> scopes=new Dictionary<string,Dictionary<string,byte[]>>();
 static void Key(string k){if(string.IsNullOrEmpty(k)||k.Length>128)throw new Fault("VFS_KEY");foreach(char c in k)if(!(char.IsAsciiLetterOrDigit(c)||c=='_'||c=='-'))throw new Fault("VFS_KEY");}
 static void Scope(string s){if(s==null||s.Length!=64)throw new Fault("VFS_SCOPE");foreach(char c in s)if(!Uri.IsHexDigit(c))throw new Fault("VFS_SCOPE");}
 public void Write(string scope,string key,byte[] value){Scope(scope);Key(key);if(value==null||value.Length>65536)throw new Fault("VFS_QUOTA");lock(scopes){if(!scopes.ContainsKey(scope))scopes[scope]=new Dictionary<string,byte[]>();if(!scopes[scope].ContainsKey(key)&&scopes[scope].Count>=16)throw new Fault("VFS_QUOTA");scopes[scope][key]=(byte[])value.Clone();}}
 public byte[] Read(string scope,string key){Scope(scope);Key(key);lock(scopes){if(!scopes.ContainsKey(scope)||!scopes[scope].ContainsKey(key))throw new Fault("VFS_NOT_FOUND");return (byte[])scopes[scope][key].Clone();}}
}
public static class Fixture {
 public static void Put(byte[] b,int p,uint v){for(int i=0;i<4;i++)b[p+i]=(byte)(v>>(i*8));}
 public static byte[] Make(ushort exitCode=42){var b=new byte[0x3000];Put(b,0x10,0x304f524e);Put(b,0x18,(uint)b.Length);for(int i=0;i<3;i++){Put(b,0x20+8*i,(uint)(i*0x1000));Put(b,0x24+8*i,0x1000);}Put(b,0x80,0xd2800000u|((uint)exitCode<<5));Put(b,0x84,0xd40000e1);return b;}
}
}
