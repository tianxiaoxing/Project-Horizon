# Horizon Native Runtime research baseline

Independent Windows-hosted research slice, **not an Android APK, NCE, Switch emulator or general homebrew runner**.

Run `pwsh -NoProfile -File tests/Run.ps1` from this repository. PowerShell 7 compiles `src/Core.cs` through its bundled C# compiler; no package restore or SDK download. Outputs contain reproducible JSON evidence and our MIT-licensed synthetic NRO-shaped sample. The sample uses a deliberate custom entry at 0x80; no general NRO startup ABI is claimed.

Implemented: strict canonical NRO subset parser; immutable program images; bounded MOVZ/SVC interpreter; ExitProcess interception; explicit faults; lifecycle events; cooperative stop; digest-scoped in-memory saves; deterministic malformed-input corpus. Unsupported instructions (including system registers), SVCs, MOD0 and metadata fail closed. Guest words are never called as host instructions. This does not prove arbitrary NRO safety or compatibility.

See `docs/API-v1.md`, `outputs/RESEARCH-REPORT.md` and `outputs/test-results.json`. No Android device operations are part of these scripts.
