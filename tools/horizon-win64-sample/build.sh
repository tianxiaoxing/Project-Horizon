#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
llvm="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK 27.3.13750724}/toolchains/llvm/prebuilt/linux-x86_64/bin"
output='../../app/src/main/assets/horizon/pc/HorizonWin64Sample.exe'
tmp=$(mktemp -d)
trap 'rm -f -- "$tmp/kernel32.def" "$tmp/kernel32.lib" "$tmp/user32.def" "$tmp/user32.lib" "$tmp/sample.obj" "$tmp/HorizonWin64Sample.exe"; rmdir -- "$tmp"' EXIT
cat >"$tmp/kernel32.def" <<'EOF'
LIBRARY kernel32.dll
EXPORTS
 ExitProcess
 GetModuleHandleA
 GetProcAddress
 LoadLibraryA
 Sleep
EOF
cat >"$tmp/user32.def" <<'EOF'
LIBRARY user32.dll
EXPORTS
 CreateWindowExA
 DefWindowProcA
 DestroyWindow
 DispatchMessageA
 LoadCursorA
 PeekMessageA
 PostQuitMessage
 RegisterClassExA
 SetFocus
 SetWindowTextA
 TranslateMessage
 wsprintfA
EOF
"$llvm/llvm-dlltool" -m i386:x86-64 -d "$tmp/kernel32.def" -l "$tmp/kernel32.lib"
"$llvm/llvm-dlltool" -m i386:x86-64 -d "$tmp/user32.def" -l "$tmp/user32.lib"
"$llvm/clang" --target=x86_64-pc-windows-msvc -ffreestanding -fno-stack-protector \
    -O2 -Wall -Wextra -Werror -c pc37-window.c -o "$tmp/sample.obj"
"$llvm/lld-link" /entry:horizon_pc37_entry /subsystem:windows /nodefaultlib /machine:x64 \
    /timestamp:0 "/out:$tmp/HorizonWin64Sample.exe" "$tmp/sample.obj" "$tmp/kernel32.lib" "$tmp/user32.lib"
cp "$tmp/HorizonWin64Sample.exe" "$output"
"$llvm/llvm-readobj" --file-headers --coff-imports "$output"
sha256sum "$output"
