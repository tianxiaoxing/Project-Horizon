$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$out=Join-Path $root 'outputs'
New-Item -ItemType Directory -Force $out | Out-Null
Add-Type -Path @((Join-Path $root 'src/Core.cs'), (Join-Path $root 'src/ProgramLibrary.cs'))
$results=[Collections.Generic.List[object]]::new()
function Check($name,[scriptblock]$body){try{& $body; $results.Add(@{name=$name;passed=$true})}catch{$results.Add(@{name=$name;passed=$false;error=$_.ToString()})}}
function Assert($v){if(!$v){throw 'assertion failed'}}
function Reject([byte[]]$b,$code){try{[Hnr.Nro]::Parse($b)|Out-Null;throw 'accepted malformed input'}catch{Assert ($_.Exception.InnerException.Code -eq $code)}}
Check 'fixture exits 42 without native execution' { $p=[Hnr.Nro]::Parse([Hnr.Fixture]::Make(42));$s=[Hnr.Interpreter]::new().Create($p);Assert ($s.Run() -eq 42);Assert ($s.State -eq 'Exited');$s.Events|ConvertTo-Json|Set-Content "$out/session.json" }
Check 'truncated header' {Reject ([byte[]]::new(127)) 'SIZE'}
Check 'magic' {$b=[Hnr.Fixture]::Make(0);$b[16]=0;Reject $b 'MAGIC'}
Check 'declared length' {$b=[Hnr.Fixture]::Make(0);[Hnr.Fixture]::Put($b,24,4294967295);Reject $b 'DECLARED_SIZE'}
Check 'segment overflow' {$b=[Hnr.Fixture]::Make(0);[Hnr.Fixture]::Put($b,0x30,4294963200);Reject $b 'SEGMENT'}
Check 'segment overlap' {$b=[Hnr.Fixture]::Make(0);[Hnr.Fixture]::Put($b,0x30,0x1000);Reject $b 'SEGMENT'}
Check 'misalignment' {$b=[Hnr.Fixture]::Make(0);[Hnr.Fixture]::Put($b,0x28,0x1001);Reject $b 'SEGMENT'}
Check 'BSS allocation cap' {$b=[Hnr.Fixture]::Make(0);[Hnr.Fixture]::Put($b,0x38,4294967295);Reject $b 'MEMORY_LIMIT'}
Check 'version rejects' {$b=[Hnr.Fixture]::Make(0);$b[20]=1;Reject $b 'VERSION_FLAGS'}
Check 'MOD0 rejects' {$b=[Hnr.Fixture]::Make(0);$b[4]=1;Reject $b 'MOD0_UNSUPPORTED'}
Check 'image defensive copy' {$b=[Hnr.Fixture]::Make(42);$p=[Hnr.Nro]::Parse($b);$b[128]=0;$copy=$p.Image;$copy[128]=0;Assert ([Hnr.Interpreter]::new().Create($p).Run() -eq 42)}
Check 'unknown instruction and recovery' {$b=[Hnr.Fixture]::Make(0);[Hnr.Fixture]::Put($b,128,0);$s=[Hnr.Interpreter]::new().Create([Hnr.Nro]::Parse($b));try{$s.Run();throw 'expected fault'}catch{Assert ($s.State -eq 'Faulted')};Assert ([Hnr.Interpreter]::new().Create([Hnr.Nro]::Parse([Hnr.Fixture]::Make(7))).Run() -eq 7)}
Check 'guest Linux SVC rejected' {$b=[Hnr.Fixture]::Make(0);[Hnr.Fixture]::Put($b,132,3556769793);$s=[Hnr.Interpreter]::new().Create([Hnr.Nro]::Parse($b));try{$s.Run();throw 'expected fault'}catch{Assert ($_.Exception.InnerException.Code -eq 'SVC_UNSUPPORTED')}}
Check 'budget bound' {$s=[Hnr.Interpreter]::new().Create([Hnr.Nro]::Parse([Hnr.Fixture]::Make(0)));try{$s.Run(1);throw 'expected fault'}catch{Assert ($_.Exception.InnerException.Code -eq 'BUDGET_EXHAUSTED')}}
Check 'stop before run' {$s=[Hnr.Interpreter]::new().Create([Hnr.Nro]::Parse([Hnr.Fixture]::Make(0)));$s.Stop();$null=$s.Run();Assert ($s.State -eq 'Stopped')}
Check 'session cannot rerun' {$s=[Hnr.Interpreter]::new().Create([Hnr.Nro]::Parse([Hnr.Fixture]::Make(0)));$null=$s.Run();try{$s.Run();throw 'expected fault'}catch{Assert ($_.Exception.InnerException.Code -eq 'SESSION_STATE')}}
Check 'save isolation and traversal' {$v=[Hnr.SaveStore]::new();$a=[Hnr.Nro]::Parse([Hnr.Fixture]::Make(1)).Sha256;$b=[Hnr.Nro]::Parse([Hnr.Fixture]::Make(2)).Sha256;$v.Write($a,'slot',[byte[]]@(1));$v.Write($b,'slot',[byte[]]@(2));Assert ($v.Read($a,'slot')[0] -eq 1);Assert ($v.Read($b,'slot')[0] -eq 2);foreach($k in @('../x','/x','C:x','a','.','')){try{$v.Write($a,$k,[byte[]]@(3));throw 'accepted path'}catch{Assert ($_.Exception.InnerException.Code -eq 'VFS_KEY')}}}
Check 'deterministic malformed corpus no unexpected exceptions' {$r=[Random]::new(20261123);for($i=0;$i -lt 1000;$i++){$b=[Hnr.Fixture]::Make(0);$index=$r.Next(0x10,0x80);$b[$index]=[byte]$r.Next(256);try{$null=[Hnr.Nro]::Parse($b)}catch{Assert ($_.Exception.InnerException -is [Hnr.Fault])}}}
function Import-Fixture($library,[byte[]]$bytes){
    $stream=[IO.MemoryStream]::new($bytes)
    try { return $library.Import($stream) } finally { $stream.Dispose() }
}
Check 'import duplicate and alternate isolated programs' {
    $library=[Hnr.ProgramLibrary]::new([Hnr.Interpreter]::new())
    $a=Import-Fixture $library ([Hnr.Fixture]::Make(42))
    $b=Import-Fixture $library ([Hnr.Fixture]::Make(7))
    $duplicate=Import-Fixture $library ([Hnr.Fixture]::Make(42))
    Assert ($duplicate.Id -eq $a.Id)
    Assert ($library.List().Length -eq 2)
    $a.WriteSave('slot',[byte[]]@(42))
    $b.WriteSave('slot',[byte[]]@(7))
    Assert ($duplicate.ReadSave('slot')[0] -eq 42)
    Assert ($b.ReadSave('slot')[0] -eq 7)
    Assert ($a.CreateSession().Run() -eq 42)
    Assert ($b.CreateSession().Run() -eq 7)
    Assert ($a.CreateSession().Run() -eq 42)
}
Check 'invalid and oversized imports leave library intact' {
    $library=[Hnr.ProgramLibrary]::new([Hnr.Interpreter]::new())
    $a=Import-Fixture $library ([Hnr.Fixture]::Make(42))
    foreach($size in @(127,([Hnr.Nro]::MaxImage+1))){
        try { Import-Fixture $library ([byte[]]::new($size)) | Out-Null; throw 'import accepted' }
        catch { Assert ($_.Exception.InnerException.Code -eq 'SIZE') }
        Assert ($library.List().Length -eq 1)
    }
    Assert ($a.CreateSession().Run() -eq 42)
}
Check 'full library still accepts a duplicate' {
    $library=[Hnr.ProgramLibrary]::new([Hnr.Interpreter]::new())
    for($i=0; $i -lt [Hnr.ProgramLibrary]::Capacity; $i++){
        $null=Import-Fixture $library ([Hnr.Fixture]::Make($i))
    }
    $null=Import-Fixture $library ([Hnr.Fixture]::Make(0))
    try { Import-Fixture $library ([Hnr.Fixture]::Make(100)) | Out-Null; throw 'quota ignored' }
    catch { Assert ($_.Exception.InnerException.Code -eq 'LIBRARY_FULL') }
    Assert ($library.List().Length -eq [Hnr.ProgramLibrary]::Capacity)
}
[IO.File]::WriteAllBytes("$out/hnr-exit42.nro",[Hnr.Fixture]::Make(42))
$report=@{utc=[DateTime]::UtcNow.ToString('o');host=[Runtime.InteropServices.RuntimeInformation]::OSDescription;architecture=[Runtime.InteropServices.RuntimeInformation]::ProcessArchitecture.ToString();powershell=$PSVersionTable.PSVersion.ToString();tests=$results;passed=@($results|Where-Object passed).Count;failed=@($results|Where-Object {!$_.passed}).Count;nativeExecutionTested=$false;androidTested=$false}
$report|ConvertTo-Json -Depth 8|Set-Content "$out/test-results.json"
$report|ConvertTo-Json -Depth 8
if($report.failed -ne 0){exit 1}
