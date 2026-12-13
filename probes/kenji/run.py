# SPDX-License-Identifier: MIT
"""Run the v0 opening with a fresh save root. Does not import games or patch originals."""
from pathlib import Path
import os
import shutil
import subprocess
import sys
import tempfile
from build import base, dotnet, out

if len(sys.argv) != 4:
    raise SystemExit('run.py <base.xci> <local configuration> <firmware.zip>')
game, config, fw = (Path(arg).resolve(strict=True) for arg in sys.argv[1:])
host = out / 'host/bin/Release/net9.0/HnrHost.dll'
if not host.is_file():
    raise SystemExit('Run build.py first')
session = Path(tempfile.mkdtemp(prefix='session-', dir=base))
source = os.environ.get("HNR_OPENING_SAVE")
if source:
    prior = Path(source).resolve(strict=True)
    if prior.parent != base.resolve() or not (prior / 'bis/user/save').is_dir():
        raise SystemExit('Use a prior local test session')
    shutil.copytree(prior / 'bis', session / 'bis')
frames = session / 'frames'
frames.mkdir()
env = dict(os.environ, DOTNET_ROOT=str(dotnet), DOTNET_CLI_TELEMETRY_OPTOUT='1',
           APPDATA=str(session), LOCALAPPDATA=str(session), USERPROFILE=str(session),
           HNR_TEST_CONFIG=str(config), HNR_TEST_FW=str(fw), HNR_READBACK=str(frames),
           SDL_AUDIODRIVER='dummy', HNR_PAD='1', HNR_COMPARE='1', HNR_RESUME='1' if source else '0')
cmd = [dotnet / 'dotnet.exe', host, '--root-data-dir', session, '--graphics-backend', 'Vulkan',
       '--backend-threading', 'Off', '--disable-docked-mode', '--ignore-controller-applet',
       '--audio-volume', '0', '--memory-manager-mode', 'SoftwarePageTable', '--disable-ptc',
       '--system-language', 'AmericanEnglish', '--disable-shader-cache', game]
print('Local session', session, flush=True)
with (session / 'play.log').open('wb') as log:
    result = subprocess.run(cmd, env=env, cwd=session, stdout=log, stderr=subprocess.STDOUT)
lines = (session / 'play.log').read_text(encoding='utf-8', errors='replace').splitlines()
stats = [line for line in lines if line.startswith('HNR graphics')]
for line in lines:
    if line.startswith(('HNR input ', 'HNR closing ', 'HNR end reached')):
        print(line)
if stats:
    print(stats[-1])
def visible(frame):
    # Loading dots and opening text alone cannot count as a scene.
    data = frame.read_bytes()
    return sum(max(data[i:i+3]) > 20 for i in range(0, len(data), 64)) > 10000


if result.returncode or not stats or not any(visible(f) for f in frames.glob('capture-03*.bin')):
    raise SystemExit(f'Run incomplete (host {result.returncode:#x}). Inspect local play.log')
print('Inspect raw RGBX frames to confirm the scene and input response.')
