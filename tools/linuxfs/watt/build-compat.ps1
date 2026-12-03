param(
    [Parameter(Mandatory)] [string] $Clang,
    [Parameter(Mandatory)] [string] $Sysroot,
    [Parameter(Mandatory)] [string] $Output
)

$ErrorActionPreference = 'Stop'
$clangPath = (Resolve-Path -LiteralPath $Clang).Path
$sysrootPath = (Resolve-Path -LiteralPath $Sysroot).Path
$glibc = (Resolve-Path -LiteralPath (Join-Path $sysrootPath 'lib/libc.so.6')).Path
$source = Join-Path $PSScriptRoot 'watt-compat.c'
$outputPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Output)
$arguments = @(
    '--target=aarch64-linux-gnu', "--sysroot=$sysrootPath", '-fuse-ld=lld',
    '-shared', '-fPIC', '-O2', '-Wall', '-Wextra', '-Werror',
    '-nostdlib', '-Wl,-z,defs', '-Wl,-soname,watt-compat.so',
    '-o', $outputPath, $source, $glibc
)
& $clangPath @arguments
if ($LASTEXITCODE -ne 0) { throw "Watt compatibility helper compilation failed with exit code $LASTEXITCODE" }
