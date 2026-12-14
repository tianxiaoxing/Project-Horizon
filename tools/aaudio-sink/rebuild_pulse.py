"""Rebuild the original ARM64 PulseAudio 13 stack with 16 KiB LOAD alignment.

Windows, Python 3.12, Android SDK with NDK r27d and CMake 3.22.1.
Run from a scratch directory containing the four original files listed below.
Pass the Android SDK directory as the argument. Only writes to the scratch directory.
Copy stage/lib*.so except libprotocol-native.so into jniLibs/arm64-v8a.
Replace the matching five modules in pulseaudio.tzst, then run the normal audio recipe.
"""
import hashlib
import json
import re
import shutil
import subprocess as sp
import sys
import tarfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sdk = Path(sys.argv[1]).resolve()
w = Path.cwd()
toolchain = sdk / 'ndk/27.3.13750724'
cm = sdk / 'cmake/3.22.1/bin'
# https://freedesktop.org/software/pulseaudio/releases/
# https://ftp.gnu.org/gnu/libtool/
# https://github.com/libsndfile/libsndfile/releases/download/1.0.31/
# https://github.com/The412Banner/Bannerlator/blob/db85f8e0a386ed84f172e47746f1e023ee7389fe/native/pulseaudio-android/module-aaudio-sink.c
for name, sha in {
    'pulseaudio-13.0.tar.xz': '961b23ca1acfd28f2bc87414c27bb40e12436efcf2158d29721b1e89f3f28057',
    'libtool-2.4.6.tar.gz': 'e3bd4d5d3d025a36c21dd6af7ea818a2afcd4dfc1ea5a17b39d7854bcd0c06e3',
    'libsndfile-1.0.31.tar.bz2': 'a8cfb1c09ea6e90eff4ca87322d4168cdbe5035cb48717b40bf77e751cc02163',
    'module-aaudio-sink.c': '362945d72b9e1e7f5baddb426e1ce5c0c781db3b2495ab71ecec6560aa85cedf',
}.items():
    if hashlib.sha256(Path(name).read_bytes()).hexdigest() != sha:
        raise ValueError('Unexpected source content in ' + name)
    if '.tar.' in name:
        with tarfile.open(name) as archive:
            archive.extractall(members=(m for m in archive if m.isfile()), filter='data')

align = '-Wl,-z,max-page-size=16384,-z,common-page-size=16384'
sp.run([cm/'cmake.exe', '-DPYTHON_EXECUTABLE='+sys.executable, '-S', 'libsndfile-1.0.31', '-B', 'snd',
        '-G', 'Ninja', '-DCMAKE_MAKE_PROGRAM='+str(cm/'ninja.exe'),
        '-DCMAKE_TOOLCHAIN_FILE='+str(toolchain/'build/cmake/android.toolchain.cmake'),
        '-DANDROID_ABI=arm64-v8a', '-DANDROID_PLATFORM=android-26',
        '-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON', '-DCMAKE_BUILD_TYPE=Release',
        '-DBUILD_SHARED_LIBS=ON', '-DBUILD_PROGRAMS=OFF', '-DBUILD_EXAMPLES=OFF',
        '-DENABLE_EXTERNAL_LIBS=OFF', '-DBUILD_TESTING=OFF', '-DENABLE_CPACK=OFF',
        '-DCMAKE_SHARED_LINKER_FLAGS='+align], check=True)
sp.run([cm/'cmake.exe', '--build', 'snd', '-j', '8', '--target', 'sndfile'], check=True)

pa = w / 'pulseaudio-13.0'
src = pa / 'src'
lt = w / 'libtool-2.4.6/libltdl'
ndk = toolchain / 'toolchains/llvm/prebuilt/windows-x86_64/bin'
obj = w / 'obj'
out = w / 'stage'
inc = w / 'generated'
for d in (inc/'pulse', inc/'lt', obj, out):
    d.mkdir(parents=True, exist_ok=True)

def header(path, flags, values):
    text = '#pragma once\n' + ''.join(f'#define {k} 1\n' for k in flags.split())
    for key, value in values.items():
        text += f'#define {key} {json.dumps(value)}\n'
    path.write_text(text, encoding='utf8')

header(inc/'lt/config.h', """
HAVE_CLOSEDIR HAVE_DIRENT_H HAVE_DLERROR HAVE_DLFCN_H HAVE_INTTYPES_H HAVE_LIBDL
HAVE_LIBDLLOADER HAVE_MEMORY_H HAVE_OPENDIR HAVE_PRELOADED_SYMBOLS HAVE_READDIR HAVE_STDINT_H
HAVE_STDLIB_H HAVE_STRINGS_H HAVE_STRING_H HAVE_STRLCAT HAVE_STRLCPY HAVE_SYS_STAT_H
HAVE_SYS_TYPES_H HAVE_UNISTD_H LTDL_DLOPEN_DEPLIBS STDC_HEADERS
""", dict(LT_DLSEARCH_PATH='/system/lib64', LT_LIBEXT='a', LT_LIBPREFIX='lib',
          LT_MODULE_EXT='.so', LT_MODULE_PATH_VAR='LD_LIBRARY_PATH', LT_OBJDIR='.libs/',
          LT_SHARED_EXT='.so', PACKAGE='libltdl', VERSION='2.4.6'))
shutil.copyfile(lt/'libltdl/lt__argz_.h', inc/'lt/lt__argz.h')
# Equivalent of libtool -dlpreopen dlopen.la
loader = """
#include <ltdl.h>
extern void dlopen_LTX_get_vtable(void);
LT_DLSYM_CONST lt_dlsymlist lt_libltdl_LTX_preloaded_symbols[] = {
    {"libltdl", 0}, {"dlopen.a", 0}, {"dlopen_LTX_get_vtable", (void *)dlopen_LTX_get_vtable}, {0, 0}
};
"""
(inc/'preload.c').write_text(loader)
(inc/'program.c').write_text("""
#include <ltdl.h>
LT_DLSYM_CONST lt_dlsymlist lt__PROGRAM__LTX_preloaded_symbols[] = {
    {"@PROGRAM@", 0}, {0, 0}
};
""")
header(inc/'config.h', """
DISABLE_ORC HAVE_ACCEPT4 HAVE_ALLOCA HAVE_ALLOCA_H HAVE_ARPA_INET_H HAVE_ATOMIC_BUILTINS
HAVE_ATOMIC_BUILTINS_MEMORY_MODEL HAVE_BIND_NOW HAVE_BYTESWAP_H HAVE_CHMOD HAVE_CHOWN HAVE_CLOCK_GETTIME
HAVE_CTIME_R HAVE_DECL_ENVIRON HAVE_DLADDR HAVE_DLFCN_H HAVE_FAST_64BIT_OPERATIONS HAVE_FCHMOD
HAVE_FCHOWN HAVE_FORK HAVE_FSTAT HAVE_GETADDRINFO HAVE_GETGRGID_R HAVE_GETGRNAM_R HAVE_GETGROUPS
HAVE_GETOPT_LONG HAVE_GETPWNAM_R HAVE_GETPWUID_R HAVE_GETTIMEOFDAY HAVE_GRP_H HAVE_INTTYPES_H
HAVE_IPV6 HAVE_LANGINFO_H HAVE_LINUX_INPUT_H HAVE_LINUX_SOCKIOS_H HAVE_LOCALE_H HAVE_LRINTF
HAVE_LSTAT HAVE_MEMFD HAVE_MEMORY_H HAVE_MKFIFO HAVE_MLOCK HAVE_NANOSLEEP HAVE_NETDB_H
HAVE_NETINET_IN_H HAVE_NETINET_IN_SYSTM_H HAVE_NETINET_IP_H HAVE_NETINET_TCP_H HAVE_OPEN64
HAVE_PIPE HAVE_PIPE2 HAVE_POLL_H HAVE_POSIX_FADVISE HAVE_POSIX_MADVISE HAVE_POSIX_MEMALIGN HAVE_PPOLL HAVE_PTHREAD
HAVE_PTHREAD_GETNAME_NP HAVE_PTHREAD_SETNAME_NP HAVE_PWD_H HAVE_READLINK HAVE_REGEXEC HAVE_REGEX_H
HAVE_SCHED_H HAVE_SETEGID HAVE_SETEUID HAVE_SETPGID HAVE_SETREGID HAVE_SETRESGID HAVE_SETRESUID
HAVE_SETREUID HAVE_SETSID HAVE_SIGACTION HAVE_SIGXCPU HAVE_SIMPLEDB HAVE_SLEEP HAVE_SSIZE_T
HAVE_STDINT_H HAVE_STDLIB_H HAVE_STD_BOOL HAVE_STRERROR_R HAVE_STRINGS_H HAVE_STRING_H HAVE_STRSIGNAL
HAVE_STRTOD_L HAVE_STRTOF HAVE_SYMLINK HAVE_SYSCONF HAVE_SYSLOG_H HAVE_SYS_EVENTFD_H HAVE_SYS_IOCTL_H
HAVE_SYS_MMAN_H HAVE_SYS_PRCTL_H HAVE_SYS_RESOURCE_H HAVE_SYS_SELECT_H HAVE_SYS_SOCKET_H HAVE_SYS_STAT_H
HAVE_SYS_SYSCALL_H HAVE_SYS_TYPES_H HAVE_SYS_UIO_H HAVE_SYS_UN_H HAVE_SYS_WAIT_H HAVE_UNAME
HAVE_UNISTD_H HAVE_USLEEP HAVE_WORKING_FORK STDC_HEADERS SUPPORT_TLS___THREAD
""", dict(CANONICAL_HOST='aarch64-linux-android', PACKAGE='pulseaudio', PACKAGE_NAME='pulseaudio',
          PACKAGE_STRING='pulseaudio 13.0', PACKAGE_VERSION='13.0', VERSION='13.0', GETTEXT_PACKAGE='pulseaudio',
          PACTL_BINARY='pactl', PA_ACCESS_GROUP='pulse-access', PA_BINARY='libpulseaudio.so', PA_CFLAGS='-O2',
          PA_DEFAULT_CONFIG_DIR='etc/pulse', PA_DLSEARCHPATH='modules/arm64', PA_INCDIR='include', PA_LIBDIR='lib',
          PA_MACHINE_ID='/etc/machine-id', PA_MACHINE_ID_FALLBACK='/var/lib/dbus/machine-id', PA_SOEXT='.so',
          PA_SYSTEM_CONFIG_PATH='etc/pulse', PA_SYSTEM_GROUP='pulse', PA_SYSTEM_RUNTIME_PATH='run/pulse',
          PA_SYSTEM_STATE_PATH='var/lib/pulse', PA_SYSTEM_USER='pulse', SIZEOF_VOIDP=8))
version = (src/'pulse/version.h.in').read_text()
for label, v in dict(MAJOR=13, MINOR=0, API_VERSION=12, PROTOCOL_VERSION=33).items():
    version = version.replace('@PA_'+label+'@', str(v))
(inc/'pulse/version.h').write_text(version)

def sources(folder, target):
    base = src/folder
    body = re.search(target + r'_sources = \[(.*?)\]', (base/'meson.build').read_text(encoding='utf8'), re.S)[1]
    return [base/file for file in re.findall(r"'([^']+\.c)'", body)]

clang = [str(ndk/'clang.exe'), '--target=aarch64-linux-android26']
cflags = ['-O2', '-D_FORTIFY_SOURCE=2', '-ffile-prefix-map='+str(w)+'=.', '-std=gnu11', '-DHAVE_CONFIG_H', '-D_GNU_SOURCE', '-D_REENTRANT',
          '-D__BIONIC_NO_PAGE_SIZE_MACRO', '-fPIC', '-I'+str(lt)]
pcflags = ['-I'+str(x) for x in (inc, src, w/'snd/include')] + ['-DTLS=__thread', '-DGETGROUPS_T=gid_t', '-Wno-error=int-conversion']
server = ['-D__INCLUDED_FROM_PULSE_AUDIO']
targets = []
jobs = []
def target(name, files, deps, flags=(), extra=()):
    objects = []
    for i, f in enumerate(files):
        args = clang + cflags + ([] if name == 'libltdl' else pcflags) + list(flags)
        path = obj / (name + '-' + str(i) + '-' + f.stem + '.o')
        objects.append(str(path))
        jobs.append((args, f, path))
    targets.append((name, objects, deps.split(), extra))

target('libltdl', [lt/(f+'.c') for f in 'ltdl lt_dlloader lt_error lt__alloc slist lt__argz loaders/dlopen loaders/preopen'.split()] + [inc/'preload.c'], 'dl',
       ['-I'+str(inc/'lt'), '-DLTDLOPEN=libltdl', '-DLTDL=1', '-Derror_t=int', '-I'+str(lt/'libltdl')])
target('libpulsecommon-13.0', sources('', 'libpulsecommon'), 'sndfile m dl')
target('libpulse', sources('pulse', 'libpulse'), 'pulsecommon-13.0 m dl')
target('libpulsecore-13.0', sources('pulsecore', 'libpulsecore') + [src/'pulsecore'/f for f in ('database-simple.c','remap_mmx.c','remap_sse.c','sconv_sse.c')], 'ltdl sndfile pulsecommon-13.0 pulse m dl', server)
libs = 'pulsecore-13.0 pulsecommon-13.0 pulse '
target('libpulseaudio', sources('daemon', 'pulseaudio') + [inc/'program.c'], libs+'ltdl m dl', ['-fPIE'])
target('libprotocol-native', [src/'pulsecore/protocol-native.c'], libs+'m dl', server)
target('module-native-protocol-unix', [src/'modules/module-protocol-stub.c'], libs+'protocol-native m dl', server + ['-DPA_MODULE_NAME=module_native_protocol_unix','-DUSE_PROTOCOL_NATIVE','-DUSE_UNIX_SOCKETS'])
for name in ['module-pipe-sink','module-pipe-source']:
    target(name, [src/'modules'/(name+'.c')], libs+'m dl', server + ['-DPA_MODULE_NAME='+name.replace('-','_')])
target('module-aaudio-classic-sink', [w/'module-aaudio-sink.c'], libs+'aaudio dl', server)

def run(args, path):
    proc = sp.run(args, stdout=sp.PIPE, stderr=sp.STDOUT)
    path.with_suffix('.log').write_bytes(proc.stdout)
    if proc.returncode:
        print('failed:', path.name, flush=True)
        return False
    return True

def compile_source(job):
    args, source, dest = job
    return run(args+['-c',source.relative_to(w).as_posix(),'-o',str(dest)], dest)

with ThreadPoolExecutor(12) as pool:
    if not all(list(pool.map(compile_source, jobs))):
        sys.exit(1)

shutil.copyfile(w/'snd/libsndfile.so', out/'libsndfile.so')
for name, objects, deps, extra in targets:
    path = out/(name+'.so')
    flags = ['-pie', '-Wl,--export-dynamic'] if name == 'libpulseaudio' else ['-shared','-Wl,-soname,'+path.name]
    if not run(clang+flags+objects+['-L'+str(out), align,
                '-Wl,--build-id=sha1,--no-undefined,-z,now']+list(extra)+['-l'+lib for lib in deps]+['-o',str(path)],path):
        sys.exit(1)
sp.run([ndk/'llvm-strip.exe','--strip-unneeded',*out.glob('*.so')],check=True)
print('Rebuilt', len(targets)+1, 'audio binaries in', out)
