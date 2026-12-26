"""Stage only the ARM64 phone runtime from matched HNR sources and a pinned APK."""
import argparse
import hashlib
from pathlib import Path
import shutil
import tempfile
import zipfile

SHA = "47e1b4997f50ed964d577ebd5a985464661c51c07f6b81166bdcfe687e9f55cf"
PUBLIC_SHA = "9c84e66ac48ff722db93cb314e1ef6b39e5dfeed136fab579628957c4450d5b1"
Y700_SHA = "ade99b7fa4c7adf5d75a07137e9d8a61551b4e85621753d564b2bb44c2e8f203"
HORIZON_SHA = "77f41af7f04881a03a647e27509e2962b6aff25b925e2881a1f8ba780aec8ab0"
CLASSES = """RetailActivity CoreDiagnosis FrameMeter FrameSmoother FramePacing GamePrompt
LaunchScreen PhoneRuntime Players RetailContent RunReport VirtualPad Y700 RetailFirmware RetailKeys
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
        checksum = digest.hexdigest()
        if checksum not in (SHA, PUBLIC_SHA, Y700_SHA, HORIZON_SHA):
            raise ValueError("Expected HNR 0.40-test, 0.40-test-y700.2 or Horizon 3.2.0.39")
    optimized = checksum in (Y700_SHA, HORIZON_SHA)
    with tempfile.TemporaryDirectory(dir=dest.parent) as temp, zipfile.ZipFile(apk) as z:
        out = Path(temp)
        package = Path("org/hnr/experimental")
        if optimized and not (source / "android/src" / package / "Y700.java").is_file():
            raise ValueError("Apply tools/release/hnr-y700.patch to the hnr-v0.40-test source first")
        (out / "java" / package).mkdir(parents=True)
        for name in CLASSES:
            src = source / "android/src" / package / (name + ".java")
            if name == "Y700" and not src.is_file():
                continue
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
    print("Staged HNR 0.40-test-y700.2" if optimized else "Staged HNR 0.40-test (base modules)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository", type=Path)
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    stage(args.repository, args.apk)
