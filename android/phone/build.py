# SPDX-License-Identifier: MIT
"""Build the in-process Android guest. Only Android CoreCLR ships, never a desktop host."""
from pathlib import Path
import os, re, sys, subprocess, shutil, hashlib, zipfile, importlib.util

here = Path(__file__).resolve().parent
repo = here.parents[1]
base = repo/'work/035'
out = base/'managed'
spec = importlib.util.spec_from_file_location('kenji', repo/'probes/kenji/build.py')
kenji = importlib.util.module_from_spec(spec)
spec.loader.exec_module(kenji)
kenji.out = out
dot = kenji.dotnet
sdk = dot/'dotnet.exe'
config = out/'nuget.config'
version = '9.0.23'

def runtime_inputs():
    # Microsoft.NETCore.App.Runtime.{rid} 10.0.16 from NuGet.
    for rid,expected in {
        'android-arm64':'fe9995d0f9ee2a3b8a82d92154bca63099955edd710110a30595daa774fb297a',
        'android-x64':'2c235313de2083d138dd58702f3d02dbc7403625e283d843c13b0252227e83c2',
    }.items():
        package=base/(rid+'.zip')
        if hashlib.sha256(package.read_bytes()).hexdigest()!=expected:
            raise ValueError(f'{rid}: expected .NET Android runtime 10.0.16')
        with zipfile.ZipFile(package) as source:
            source.extractall(base/rid)

def apply_patch(folder, name):
    subprocess.run(['git','apply','--directory='+folder.relative_to(repo).as_posix(),str(here/(name+'.patch'))],
                   cwd=repo,check=True)

def prepare():
    out.mkdir(exist_ok=True, parents=True)
    kenji.libraries()
    kenji.source()
    apply_patch(out/'cpu/src', 'jit')
    apply_patch(out/'guest/src', 'guest')
    # Register-allocation metadata is only valid during a single translation.
    # Kenji 2.0.5 leaves both 64 KiB scratch arenas live across ResetAll.
    allocator=out/'cpu/src/Allocators.cs'
    s=allocator.read_text(encoding='utf-8')
    reset='            References.Reset();'
    if s.count(reset)!=1: raise ValueError("JIT scratch arena layout changed")
    allocator.write_text(s.replace(reset,reset+"""
            _liveRanges?.Reset();
            _liveIntervals?.Reset();"""),encoding='utf-8')
    gpu=out/'guest/HnrGpu.csproj'
    gpu.write_text(gpu.read_text().replace(';AndroidCheck.cs',''))
    with kenji.checked_zip('ken-source.zip','19f353f4afcc284ace056e71591dd64f7a155fc7aa885300a3366f4d88ddf77f') as archive:
        prefix='kenji-nx/src/Ryujinx.Memory/'
        for name in archive.namelist():
            if name.startswith(prefix) and name.endswith('.cs'):
                target=out/'memory/src'/name[len(prefix):]
                target.parent.mkdir(exist_ok=True,parents=True)
                target.write_bytes(archive.read(name))
    apply_patch(out/'memory/src', 'memory')
    proj=(repo/'probes/kenji/HnrCpu.csproj').read_text().replace("ARMeilleure","Ryujinx.Memory")
    (out/'memory/HnrMemory.csproj').write_text(proj)
    for path in [*(out/'memory/src').glob('Memory*.cs'),out/'cpu/src/CodeGen/Arm64/HardwareCapabilities.cs']:
        source=path.read_text(encoding='utf-8-sig')
        source=source.replace('OperatingSystem.IsLinux()', '(OperatingSystem.IsAndroid() || OperatingSystem.IsLinux())')
        source=source.replace('"/dev/shm/Ryujinx-XXXXXX"u8.ToArray()',r'System.Text.Encoding.UTF8.GetBytes(System.IO.Path.Combine(System.IO.Path.GetTempPath(), "hnr-XXXXXX\0"))')
        path.write_text(source,encoding='utf-8')
    config.write_text('<configuration><packageSources><clear/></packageSources></configuration>')
    p = out/'guest/src/Engine/GPFifo/GPFifoDevice.cs'
    src = p.read_text(encoding='utf-8')
    target = 'entry.Processor.Process(entry.EntryAddress, words);'
    if src.count(target)!=1:
        raise ValueError('GPFIFO dispatch site changed')
    p.write_text(src.replace(target,'HnrGraphics.Commands(words.Length);\n                '+target),encoding='utf-8')
    (out/'phone').mkdir(exist_ok=True)
    for name in ('HeadlessDynamicTextInputHandler','HeadlessHostUiTheme'):
        shutil.copy(out/'host/Headless'/(name+'.cs'),out/'phone')

def build(project,lab=False):
    os.environ.update(APPDATA=str(out/"cli"),LOCALAPPDATA=str(out/"cli"),DOTNET_ROOT=str(dot), DOTNET_CLI_HOME=str(out/'cli'),DOTNET_NOLOGO='1',
                      DOTNET_CLI_TELEMETRY_OPTOUT='1')
    defines='HNR_MOBILE%3BHNR_LAB' if lab else 'HNR_MOBILE'
    subprocess.run([sdk,'build',out/(project+'.csproj'),'-c','Release','-v:q',
        '-p:UseAppHost=false','-p:UseSharedCompilation=false','-p:HnrRuntime='+version,
        '-p:DefineConstants='+defines, '-p:RestoreConfigFile='+str(config)],check=True)

def vulkan():
    folder=out/'vulkan/src'
    with kenji.checked_zip('ken-source.zip','19f353f4afcc284ace056e71591dd64f7a155fc7aa885300a3366f4d88ddf77f') as archive:
        prefix='kenji-nx/src/Ryujinx.Graphics.Vulkan/'
        for name in archive.namelist():
            if name.startswith(prefix) and name.endswith(('.cs','.bin','.spv')):
                target=folder/name[len(prefix):]
                target.parent.mkdir(exist_ok=True,parents=True)
                data=archive.read(name)
                if name.endswith('.cs'): data=data.decode('utf-8-sig').replace('\r','').encode()
                target.write_bytes(data)
    apply_patch(folder, 'vulkan')
    shutil.copy(here/'vulkan/AdrenoCache.cs',folder)
    proj=(repo/'probes/kenji/HnrCpu.csproj').read_text().replace('ARMeilleure','Ryujinx.Graphics.Vulkan')
    proj=proj.replace('Exclude="','Exclude="../kenlibs/Ryujinx.Graphics.Device.dll;../kenlibs/Ryujinx.Graphics.Gpu.dll;../kenlibs/Ryujinx.HLE.dll;')
    proj=proj.replace('<AssemblyName>', '<RootNamespace>Ryujinx.Graphics.Vulkan</RootNamespace><AssemblyName>')
    proj=proj.replace('</ItemGroup>', """  <Analyzer Include="$(DOTNET_ROOT)/packs/Microsoft.NETCore.App.Ref/$(HnrRuntime)/analyzers/dotnet/cs/System.Text.RegularExpressions.Generator.dll"/>
    <EmbeddedResource Include="src/**/*.spv;src/**/*.bin" Link="%(RecursiveDir)%(Filename)%(Extension)" />
  </ItemGroup>""")
    (out/'vulkan/MobileVulkan.csproj').write_text(proj)
    build('vulkan/MobileVulkan')
    shutil.copy(out/'vulkan/bin/Release/net9.0/Ryujinx.Graphics.Vulkan.dll',out/'kenlibs')

def arm64():
    # Rebuild Ryujinx.Cpu with the Android LP64 signal ABI. LightningJIT
    # needs the host page tracking path even with checked guest addresses.
    folder=out/'arm64/src'
    with kenji.checked_zip('ken-source.zip','19f353f4afcc284ace056e71591dd64f7a155fc7aa885300a3366f4d88ddf77f') as archive:
        prefix='kenji-nx/src/Ryujinx.Cpu/'
        for name in archive.namelist():
            if name.startswith(prefix) and name.endswith('.cs'):
                target=folder/name[len(prefix):]
                target.parent.mkdir(exist_ok=True,parents=True)
                data=archive.read(name).decode('utf-8-sig').replace('\r','')
                if name.endswith('/TickSource.cs'):
                    data='\n'.join(row.rstrip() for row in data.splitlines())+'\n'
                target.write_bytes(data.encode())
    apply_patch(folder, 'arm64')
    # Quick JIT can box the enum on each HasFlag in the A64 decoder.
    # Some flags are composite, so require all specified bits.
    root=folder/'LightningJit/Arm64'
    for file in ['RegisterUtils.cs','Target/Arm64/InstEmitMemory.cs','Target/Arm64/Decoder.cs']:
        code=(root/file).read_text(encoding='utf-8')
        code=re.sub(r"flags\.HasFlag\((InstFlags\.\w+)\)", r"((flags & \1) == \1)", code)
        (root/file).write_text(code,encoding='utf-8')
    project=(repo/'probes/kenji/HnrCpu.csproj').read_text().replace('<AssemblyName>ARMeilleure','<AssemblyName>Ryujinx.Cpu')
    project=project.replace('Exclude="','Exclude="../kenlibs/Ryujinx.Cpu.dll;')
    project=project.replace('</ItemGroup>',"""  <Reference Include="../cpu/bin/Release/net9.0/ARMeilleure.dll"/>
  </ItemGroup>""")
    (out/'arm64/AndroidCpu.csproj').write_text(project)
    build('arm64/AndroidCpu')
    shutil.copy(out/'arm64/bin/Release/net9.0/Ryujinx.Cpu.dll',out/'kenlibs')

def audio():
    # Ryubing SDK20 / REV15 (LotP, GreemDev). Build only the audio library.
    # https://github.com/Leuconoe/Ryubing/commit/e2143d43bcb6762340d8a01f20e7b5fdf104f02f
    path=repo/'work/037/ryubing-source.zip'
    if hashlib.sha256(path.read_bytes()).hexdigest()!='38bec3c8d347154e24a7cc2a619a700785d7ccf98811c71653f6486ca02d1b15':
        raise ValueError('Expected Ryubing e2143d43bc sources')
    folder=out/'audio'
    folder.mkdir(parents=True,exist_ok=True)
    with zipfile.ZipFile(path) as ryubing, kenji.checked_zip('ken-source.zip','19f353f4afcc284ace056e71591dd64f7a155fc7aa885300a3366f4d88ddf77f') as ken:
        root='Ryubing-e2143d43bcb6762340d8a01f20e7b5fdf104f02f/'
        (folder/'LICENSE.txt').write_bytes(ryubing.read(root+'LICENSE.txt'))
        # Keep Kenji's device, session and IPC ABI. Use Ryubing only for
        # rendering, effects, mixing and the versioned command structures.
        for archive,sourceRoot in [(ken,'kenji-nx/'),(ryubing,root)]:
            prefix=sourceRoot+'src/Ryujinx.Audio/'
            for name in archive.namelist():
                if not name.startswith(prefix) or not name.endswith('.cs'): continue
                relative=name[len(prefix):]
                renderer=relative.startswith('Renderer/') and not relative.startswith('Renderer/Device/')
                if renderer != (archive is ryubing): continue
                target=folder/'src'/relative
                target.parent.mkdir(exist_ok=True,parents=True)
                source=archive.read(name).decode('utf-8-sig').replace('\r','')
                # Keep the name used by the existing Horizon audio IPC assembly.
                target.write_bytes(source.replace('BehaviourInfo','BehaviourContext').encode())
    apply_patch(folder/'src', 'audio')
    project=(repo/'probes/kenji/HnrCpu.csproj').read_text().replace('<AssemblyName>ARMeilleure','<AssemblyName>Ryujinx.Audio')
    project=project.replace('Exclude="','Exclude="../kenlibs/Ryujinx.Audio.dll;')
    project=project.replace('</ItemGroup>','  <Reference Include="../cpu/bin/Release/net9.0/ARMeilleure.dll"/>\n  </ItemGroup>')
    (folder/'MobileAudio.csproj').write_text(project)
    build('audio/MobileAudio')
    shutil.copy(folder/'bin/Release/net9.0/Ryujinx.Audio.dll',out/'kenlibs')

def hle():
    # Build Kenji's filesystem and loader from the same pinned sources so that
    # SAF file handles can stay open for the title's lifetime.
    with kenji.checked_zip('ken-source.zip','19f353f4afcc284ace056e71591dd64f7a155fc7aa885300a3366f4d88ddf77f') as archive:
        for prefix, dest in [('Ryujinx.HLE','hle/src'),('Ryujinx.HLE.Generators','generators/hle'),
                             ('Ryujinx.Horizon.Kernel.Generators','generators/kernel')]:
            path='kenji-nx/src/'+prefix+'/'
            for name in archive.namelist():
                if name.startswith(path) and name.endswith(('.cs','.xml','.npdm','.png','.jpg')):
                    target=out/dest/name[len(path):]
                    target.parent.mkdir(exist_ok=True,parents=True)
                    data=archive.read(name)
                    if name.endswith('.cs'): data=data.decode('utf-8-sig').replace('\r','').encode()
                    target.write_bytes(data)
    apply_patch(out/'hle/src', 'hle')
    (out/'generators/SourceGen.csproj').write_text("""<Project Sdk="Microsoft.NET.Sdk">
    <PropertyGroup><TargetFramework>net9.0</TargetFramework><NuGetAudit>false</NuGetAudit></PropertyGroup>
    <ItemGroup><Reference Include="$(MSBuildToolsPath)/Roslyn/bincore/Microsoft.CodeAnalysis*.dll" Private="false"/></ItemGroup>
    </Project>""")
    build('generators/SourceGen')
    proj=(repo/'probes/kenji/HnrGpu.csproj').read_text().replace('<AssemblyName>Ryujinx.Graphics.Gpu', '<AssemblyName>Ryujinx.HLE')
    proj=proj.replace('<NoWarn>','<NoWarn>CA1416;')
    proj=proj.replace('Exclude="','Exclude="../kenlibs/Ryujinx.HLE.dll;')
    # Two public const strings are inlined and trimmed from Kenji's runtime
    # assemblies. Keep the original algorithm and claim without a newer SDK JWT.
    account=out/'hle/src/HOS/Services/Account/Acc/AccountService/ManagerServer.cs'
    source=account.read_text(encoding='utf-8')
    account.write_text(source.replace("SecurityAlgorithms.RsaSha256", '"RS256"')
                       .replace("JwtRegisteredClaimNames.Sub", '"sub"'),encoding='utf-8')
    proj=proj.replace('src/**/*.cs;HnrGraphics.cs;AndroidCheck.cs','src/**/*.cs')
    proj=proj.replace('</ItemGroup>', """  <Reference Include="../guest/bin/Release/net9.0/Ryujinx.Graphics.Gpu.dll"/>
    <Analyzer Include="../generators/bin/Release/net9.0/SourceGen.dll"/>
    <Analyzer Include="$(DOTNET_ROOT)/packs/Microsoft.NETCore.App.Ref/$(HnrRuntime)/analyzers/dotnet/cs/System.Text.Json.SourceGeneration.dll"/>
    <Analyzer Include="$(DOTNET_ROOT)/packs/Microsoft.NETCore.App.Ref/$(HnrRuntime)/analyzers/dotnet/cs/System.Text.RegularExpressions.Generator.dll"/>
    <EmbeddedResource Include="src/**/*.xml;src/**/*.npdm;src/**/*.png;src/**/*.jpg" Link="%(RecursiveDir)%(Filename)%(Extension)" />
  </ItemGroup>""")
    (out/'hle/MobileHle.csproj').write_text(proj)
    build('hle/MobileHle')
    shutil.copy(out/'hle/bin/Release/net9.0/Ryujinx.HLE.dll',out/'kenlibs')


def test_cache():
    folder=out/'cachetest'
    folder.mkdir(exist_ok=True)
    shutil.copy(here/'vulkan/AdrenoCache.cs',folder)
    for path in (here.parent/'tests').glob('AdrenoCacheTest.cs*'):
        shutil.copy(path,folder)
    build('cachetest/AdrenoCacheTest')
    runtime=next((dot/'sdk').glob('9.*/dotnet.runtimeconfig.json'))
    subprocess.run([sdk,'exec','--runtimeconfig',runtime,folder/'bin/Release/net9.0/AdrenoCacheTest.dll'],check=True)

def managed():
    if '--incremental' not in sys.argv:
        runtime_inputs()
        prepare()
        vulkan()
        test_cache()
        build('memory/HnrMemory')
        shutil.copy(out/'memory/bin/Release/net9.0/Ryujinx.Memory.dll',out/'kenlibs')
        build('cpu/HnrCpu')
        arm64()
        audio()
        build('guest/HnrGpu')
        hle()
    for p in here.glob('*.cs*'):
        shutil.copy(p,out/'phone')
    build('phone/Phone','--lab' in sys.argv)

def package(folder, lab=False):
    assets = folder/'assets'
    assets.mkdir(parents=True,exist_ok=True)
    guest = out/'phone/bin/Release/net9.0'
    for abi,rid in [('x86_64','android-x64'),('arm64-v8a','android-arm64')]:
        if lab and abi!='x86_64': continue
        runtime = base/rid/'runtimes'/rid
        libs = folder/'libs' if lab else folder/'lib'/abi
        libs.mkdir(exist_ok=True,parents=True)
        for p in (runtime/'native').glob('*.so'):
            if not p.name.startswith('libmscor'):
                shutil.copy(p,libs)
        modules=list((runtime/'lib/net10.0').glob('*.dll'))
        for p in guest.glob('*.dll'):
            if p.stem.startswith(('Avalonia','Svg.','OpenTK','Ryujinx.Audio.Backends.','Ryujinx.SDL2','Ryujinx.Input','Ryujinx.UI.','Ryujinx.Graphics.OpenGL','Discord','SDL2','Fluent','Shim','HarfBuzz','SPB','securifybv','MicroCom')) or p.stem=='Ryujinx':
                continue
            modules.append(p)
        if lab:
            (folder/'bundle').mkdir(exist_ok=True)
            for p in modules: shutil.copy(p,folder/'bundle')
            for p in (repo/'work/android-compat-build/lib/x86_64').glob('*.so'): shutil.copy(p,libs)
        else:
            with zipfile.ZipFile(assets/('phone-'+abi+'.zip'),'w',zipfile.ZIP_DEFLATED,compresslevel=3) as archive:
                for p in modules: archive.write(p,p.name)
        names={p.name.lower() for p in modules}
        required={'system.private.corelib.dll','phone.dll','ryujinx.audio.dll','ryujinx.graphics.vulkan.dll',
                  'ryujinx.graphics.gpu.dll','armeilleure.dll','libhac.dll','ryujinx.memory.dll'}
        if len(names)!=len(modules) or not required.issubset(names):
            raise ValueError('Duplicate or missing Android runtime modules')
    if not lab:
        shutil.copy(out/'audio/LICENSE.txt',assets/'phone-ryubing-audio-LICENSE.txt')
        for name in ['LICENSE.txt','THIRDPARTY.md']:
            shutil.copy(out/'kenlibs'/name,assets/('phone-kenji-'+name))
        for name in ['LICENSE.TXT','THIRD-PARTY-NOTICES.TXT']:
            shutil.copy(base/'android-arm64'/name,assets/('phone-dotnet-'+name))

if __name__=='__main__':
    managed()
    if '--lab' in sys.argv: package(base/'stage',True)
    if '--apk' in sys.argv: package(Path(sys.argv[sys.argv.index('--apk')+1]))
