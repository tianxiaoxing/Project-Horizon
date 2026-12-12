"""Extract Horizon Steam assets from the official DroidDeck APK."""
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
        for name, raw in data.items():
            p = output / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(raw)
        print("Verified and staged", len(data), "DroidDeck Steam assets")


if __name__ == "__main__":
    stage(Path(sys.argv[1]), Path(__file__).resolve().parents[2] / "app/src/main/assets/linuxfs")
