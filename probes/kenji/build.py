# SPDX-License-Identifier: MIT
"""Build the headless Windows Vulkan harness from pinned Kenji-NX inputs, offline."""
import hashlib
import io
import os
from pathlib import Path
import shutil
import struct
import subprocess
import zipfile
import zlib

here = Path(__file__).resolve().parent
repo = here.parents[1]
base = repo / 'work/034'
out = base / 'reference'
dotnet = Path(os.environ.get('DOTNET_ROOT', base / 'dotnet'))
tools = repo / 'work/native-toolchain/android-ndk-r28c/toolchains/llvm/prebuilt/windows-x86_64/bin'


def checked_zip(name, sha):
    data = (base / name).read_bytes()
    if hashlib.sha256(data).hexdigest() != sha:
        raise ValueError(f'{name}: expected Kenji-NX 2.0.5 input')
    return zipfile.ZipFile(io.BytesIO(data))


def libraries():
    # Extract the managed libraries of the published .NET 9 single-file build.
    # Keep the original license files alongside local, unmodified dependencies.
    dest = out / 'kenlibs'
    dest.mkdir(exist_ok=True)
    with checked_zip('kenjinx.zip', 'a8c0c127019ba973d04db014998f5f459c7bf4614b985ecd0d0a94ee1f3f746b') as bundle:
        for name in bundle.namelist():
            if name.endswith('.dll') or name in ('LICENSE.txt', 'THIRDPARTY.md'):
                bundle.extract(name, dest)
        binary = bundle.read('Ryujinx.exe')
    tag = bytes.fromhex('8b1202b96a612038727b930214d7a03213f5b9e6efae3318ee3b2dce24b36aae')
    table = io.BytesIO(binary)
    table.seek(struct.unpack_from('<q', binary, binary.index(tag)-8)[0])

    def string():
        length = 0
        for shift in range(0, 35, 7):
            byte = table.read(1)[0]
            length |= (byte & 127) << shift
            if byte < 128:
                return table.read(length).decode('utf-8')
        raise ValueError('Bad bundle string')

    major, _, count = struct.unpack('<iii', table.read(12))
    if major != 6:
        raise ValueError('Unsupported .NET bundle format')
    string()
    table.read(40)
    for _ in range(count):
        pos, size, compressed, kind = struct.unpack('<qqqB', table.read(25))
        name = string()
        if kind != 1 or Path(name).name != name or not name.endswith('.dll'):
            continue
        data = binary[pos:pos+(compressed or size)]
        if compressed:
            data = zlib.decompress(data, -15)
        if len(data) != size:
            raise ValueError(name)
        (dest / name).write_bytes(data)


def source():
    with checked_zip('ken-source.zip', '19f353f4afcc284ace056e71591dd64f7a155fc7aa885300a3366f4d88ddf77f') as archive:
        for prefix, folder in [('Ryujinx/Headless/', 'host/Headless'), ('Ryujinx.Graphics.Gpu/', 'guest/src'),
                               ('ARMeilleure/', 'cpu/src')]:
            prefix = 'kenji-nx/src/' + prefix
            for name in archive.namelist():
                if name.startswith(prefix) and name.endswith('.cs'):
                    target = out / folder / name[len(prefix):]
                    target.parent.mkdir(exist_ok=True, parents=True)
                    lines = archive.read(name).decode('utf8').splitlines()
                    target.write_text('\n'.join(line.rstrip() for line in lines).rstrip()+'\n',
                                      encoding='utf8', newline='\n')
    subprocess.run(['git', 'apply', '--directory='+out.relative_to(repo).as_posix(), str(here / 'kenji.patch')],
                   check=True, cwd=repo)
    shutil.copy(here / 'HnrCpu.csproj', out / 'cpu')
    for name in ('HnrGpu.csproj', 'HnrGraphics.cs', 'AndroidCheck.cs', 'HnrHost.csproj', 'HNR.cs'):
        shutil.copy(here / name, out / ('guest' if name.startswith(('HnrGpu', 'HnrGraphics', 'AndroidCheck')) else 'host'))


def build():
    out.mkdir(exist_ok=True, parents=True)
    libraries()
    source()
    config = out / 'nuget.config'
    config.write_text('<configuration><packageSources><clear /></packageSources></configuration>')
    version = max((p.name for p in (dotnet / 'shared/Microsoft.NETCore.App').glob('9.0.*')),
                  key=lambda v: int(v.split('.')[2]))
    os.environ.update(DOTNET_ROOT=str(dotnet), DOTNET_CLI_HOME=str(out / 'cli'),
                      DOTNET_CLI_TELEMETRY_OPTOUT='1', DOTNET_NOLOGO='1')
    for name in ('cpu/HnrCpu', 'guest/HnrGpu', 'host/HnrHost'):
        subprocess.run([dotnet / 'dotnet.exe', 'build', out / (name+'.csproj'),
                        '-p:UseAppHost=false', '-p:UseSharedCompilation=false', '-c', 'Release',
                        '-p:HnrRuntime='+version, '-p:RestoreConfigFile='+str(config)], check=True)
    output = out / 'host/bin/Release/net9.0'
    (output / 'HnrHost.runtimeconfig.json').write_text(
        '{"runtimeOptions":{"tfm":"net9.0","framework":{"name":"Microsoft.NETCore.App",'
        '"version":"'+version+'"},"configProperties":{"System.GC.Server":false}}}')
    subprocess.run([tools / 'clang.exe', '-target', 'x86_64-pc-windows-msvc', '-ffreestanding',
                    '-fno-stack-protector', '-Wall', '-Wextra', '-Werror', '-O3', '-std=c++17',
                    '-c', repo / 'android/native/nvn_resources.cpp', '-o', out / 'resources.obj'], check=True)
    subprocess.run([tools / 'ld.lld.exe', '-flavor', 'link', '/nodefaultlib', '/noentry', '/dll',
                    '/out:'+str(output / 'hnr_graphics.dll'), out / 'resources.obj'], check=True)
    print(output / 'HnrHost.dll')


if __name__ == '__main__':
    build()
