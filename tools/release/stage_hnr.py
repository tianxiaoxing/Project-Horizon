"""Stage the ARM64 phone runtime only, from the matching local HNR checkout and test APK."""
import argparse
import hashlib
from pathlib import Path
import shutil
import tempfile
import zipfile

SHA = "47e1b4997f50ed964d577ebd5a985464661c51c07f6b81166bdcfe687e9f55cf"
CLASSES = """RetailActivity CoreDiagnosis FrameMeter FrameSmoother FramePacing GamePrompt
LaunchScreen PhoneRuntime Players RetailContent RunReport VirtualPad RetailFirmware RetailKeys
HorizonPackage Nsz NvnProgram RuntimeCore NsoImage TitleIcon HomeArt""".split()
LIBS = """hnr_runtime unicorn coreclr clrjit System.Globalization.Native System.IO.Compression.Native
System.Native System.Security.Cryptography.Native.Android""".split()


def stage(source, apk):
    dest = Path(__file__).resolve().parents[2] / "app/build/generated/hnr"
    dest.parent.mkdir(parents=True, exist_ok=True)
    with apk.open("rb") as f:
        digest = hashlib.sha256()
        for block in iter(lambda: f.read(1048576), b""):
            digest.update(block)
        if digest.hexdigest() != SHA:
            raise ValueError("Expected the matching HNR 0.40-test APK")
    with tempfile.TemporaryDirectory(dir=dest.parent) as temp, zipfile.ZipFile(apk) as z:
        out = Path(temp)
        package = Path("org/hnr/experimental")
        (out / "java" / package).mkdir(parents=True)
        for name in CLASSES:
            src = source / "android/src" / package / (name + ".java")
            code = src.read_text(encoding="utf-8")
            if name == "HomeArt":
                # Omit the standalone launcher's cover picker and its catalogue dependencies.
                code = code[:code.index("    static Bitmap game(")] + code[code.index("    static Bitmap menuCover("):]
            if name == "RetailActivity":
                code = code.replace("退出到 HNR", "返回 Horizon")
            (out / "java" / package / src.name).write_text(code, encoding="utf-8")
        for lib in LIBS:
            name = "arm64-v8a/lib" + lib + ".so"
            target = out / "jniLibs" / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(z.read("lib/" + name))
        for name in z.namelist():
            if not name.startswith("assets/") or "/" in name[7:] or "\\" in name:
                continue
            if name.endswith((".ttf", ".frag", ".txt", ".TXT", ".md", "phone-arm64-v8a.zip")):
                z.extract(name, out)
        if not (out / "assets/phone-arm64-v8a.zip").is_file():
            raise ValueError("Missing HNR phone modules")
        if dest.exists():
            shutil.rmtree(dest)
        out.rename(dest)
    print("Staged HNR 0.40 phone runtime")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository", type=Path)
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    stage(args.repository, args.apk)
