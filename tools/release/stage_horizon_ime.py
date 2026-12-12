"""Extract Steam Pinyin, Fossilize, session snapshots and LSFG NPU assets from the official DroidDeck APK."""
import hashlib
import json
from pathlib import Path, PurePosixPath
import sys
import zipfile

APK_SHA = "7bf00c4b61d59dd064e8dc4fc95e0e7c1f5f247d87694dca6154bbf014d65b42"
INDEX = "usr/local/share/droiddeck/ime-files.json"


def stage(apk, output):
    with apk.open("rb") as f:
        if hashlib.file_digest(f, "sha256").hexdigest() != APK_SHA:
            raise ValueError("Expected the official unmodified DroidDeck 0.8.0085 APK")
    with zipfile.ZipFile(apk) as z:
        index = z.read("assets/linuxfs/" + INDEX)
        manifest = json.loads(index)
        if manifest["engine"] != "pinyin":
            raise ValueError("Unexpected IME")
        data = {INDEX: index}
        for name, item in manifest["files"].items():
            if not name.startswith("usr/") or ".." in PurePosixPath(name).parts or "\\" in name:
                raise ValueError(name)
            raw = z.read("assets/linuxfs/" + name)
            if hashlib.sha256(raw).hexdigest() != item["sha256"]:
                raise ValueError(name)
            data[name] = raw
        script = "usr/local/bin/droiddeck-steam-ime"
        data[script] = z.read("assets/linuxfs/" + script)
        replay = "usr/local/bin/droiddeck-fossilize-replay"
        data[replay] = z.read("assets/linuxfs/" + replay)
        if data[replay][:5] != b"\x7fELF\x02" or data[replay][18:20] != b"\xb7\0":
            raise ValueError("Expected the ARM64 Fossilize replay binary")
        for license_file in ("LICENSE", "LICENSE.miniz", "LICENSE.rapidjson", "LICENSE.volk"):
            name = "usr/local/share/doc/droiddeck-fossilize/" + license_file
            data[name] = z.read("assets/linuxfs/" + name)
        for name in (
            "usr/local/bin/ddsnap", "usr/local/bin/ddwlrelay",
            "usr/local/lib/droiddeck-snapshot/libvkshim.so", "usr/local/lib/droiddeck-snapshot/vkshim_icd.json",
            "libddnatv-hook.so", "libddsession.so", "x86_64/libddsession.so", "i386/libddsession.so",
        ):
            data[name] = z.read("assets/linuxfs/" + name)
        dsp = output.parent / "lsfg-npu/libthorflow_skel.so"
        dsp.parent.mkdir(parents=True, exist_ok=True)
        dsp.write_bytes(z.read("assets/lsfg-npu/libthorflow_skel.so"))
        for name, raw in data.items():
            p = output / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(raw)
        print("Verified and staged", len(data), "DroidDeck runtime assets and LSFG DSP")


if __name__ == "__main__":
    stage(Path(sys.argv[1]), Path(__file__).resolve().parents[2] / "app/src/main/assets/linuxfs")
