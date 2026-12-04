"""Build the Android APK from code generated on this computer from your own disc.

    python tools/android.py prepare
    python tools/android.py generate --disc "/path/to/Final Fantasy Tactics (USA).cue"
    python tools/android.py build [--abi arm64-v8a] [--abi x86_64]
    python tools/android.py install

The APK links the game code generated from your disc. Keep it for your own
devices; never upload or share it. Outputs stay in ignored directories.
"""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

from bootstrap import prepare as prepare_framework

ROOT = Path(__file__).resolve().parents[1]
FW = ROOT / "psxrecomp"
ANDROID = ROOT / "android"
SDL_DIR = ANDROID / "third_party" / "SDL3"
APK = ANDROID / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
GEN_MARKER = ROOT / "generated" / "SCUS_942.21_dispatch.c"


def sdl_pin():
    """SDL3 archive, digest and URL from the framework's dependency manifest."""
    for line in (FW / "third_party" / "deps.manifest").read_text().splitlines():
        parts = line.split()
        if len(parts) == 4 and parts[0] == "SDL3":
            return parts[1], parts[2], parts[3]
    raise SystemExit("SDL3 is not pinned in psxrecomp/third_party/deps.manifest")


def prepare_sdl():
    name, digest, url = sdl_pin()
    stamp = SDL_DIR / ".psxrecomp-archive"
    if stamp.is_file() and stamp.read_text().strip() == digest:
        print(f"SDL3 sources ready: {SDL_DIR} ({name})")
        return
    vendored = FW / "third_party" / name
    with tempfile.TemporaryDirectory(prefix="fft-sdl-") as tmp:
        archive = Path(tmp) / name
        if vendored.is_file():
            shutil.copy2(vendored, archive)
        else:
            print(f"Downloading {url}")
            with urllib.request.urlopen(url, timeout=120) as response, open(archive, "wb") as out:
                shutil.copyfileobj(response, out)
        actual = hashlib.sha256(archive.read_bytes()).hexdigest()
        if actual != digest:
            raise SystemExit(f"{name}: SHA-256 {actual} does not match the pinned {digest}")
        extract = Path(tmp) / "x"
        with tarfile.open(archive) as tar:
            members = tar.getmembers()
            for member in members:
                target = (extract / member.name).resolve()
                if not str(target).startswith(str(extract.resolve()) + os.sep) or \
                        member.issym() or member.islnk():
                    raise SystemExit(f"{name}: refusing unsafe archive entry {member.name}")
            if hasattr(tarfile, "data_filter"):
                tar.extractall(extract, filter="data")
            else:
                tar.extractall(extract)
        roots = [p for p in extract.iterdir() if p.is_dir()]
        if len(roots) != 1 or not (roots[0] / "android-project").is_dir():
            raise SystemExit(f"{name}: unexpected archive layout")
        if SDL_DIR.exists():
            shutil.rmtree(SDL_DIR)
        SDL_DIR.parent.mkdir(parents=True, exist_ok=True)
        shutil.move(str(roots[0]), SDL_DIR)
    stamp.write_text(digest + "\n")
    print(f"SDL3 sources ready: {SDL_DIR} ({name}, sha256 verified)")


def android_sdk():
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        value = os.environ.get(key)
        if value and Path(value).is_dir():
            return Path(value)
    local = ANDROID / "local.properties"
    if local.is_file():
        for line in local.read_text().splitlines():
            if line.startswith("sdk.dir="):
                return Path(line.split("=", 1)[1].replace("\\:", ":").replace("\\\\", "\\"))
    raise SystemExit("Android SDK not found: set ANDROID_HOME (Android Studio > SDK Manager "
                     "shows the path) or add sdk.dir to android/local.properties.")


def gradle_command():
    wrapper = ANDROID / ("gradlew.bat" if os.name == "nt" else "gradlew")
    if wrapper.is_file():
        return [str(wrapper)]
    gradle = shutil.which("gradle")
    if gradle:
        return [gradle]
    raise SystemExit("Gradle not found. Install Gradle 8.9 or newer, or open android/ once "
                     "in Android Studio, or run `gradle wrapper` inside android/.")


def run(command, cwd=ROOT, env=None):
    print("+ " + " ".join(str(c) for c in command), flush=True)
    subprocess.run([str(c) for c in command], cwd=cwd, env=env, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="action", required=True)
    sub.add_parser("prepare", help="verify the pinned framework and fetch SDL3's Android sources")
    gen = sub.add_parser("generate", help="generate game and OpenBIOS C from your disc")
    gen.add_argument("--disc", type=Path, required=True, help="your Final Fantasy Tactics (USA) .cue")
    build = sub.add_parser("build", help="build the release APK with Gradle and the NDK")
    build.add_argument("--abi", action="append", choices=("arm64-v8a", "x86_64"),
                       help="ABI to build (repeatable; default arm64-v8a)")
    build.add_argument("--compile-check", action="store_true",
                       help="build without generated code (CI only; the APK cannot play)")
    sub.add_parser("install", help="install the built APK on the connected device with adb")
    args = parser.parse_args()

    if args.action == "prepare":
        prepare_framework()
        prepare_sdl()
    elif args.action == "generate":
        prepare_framework()
        env = dict(os.environ, PYTHONUTF8="1", PSX_BIOS_HLE="0")
        run([sys.executable, FW / "psxrecomp_cli.py", "generate", "--config", "game.toml",
             "--project-root", ".", "--no-toolchain-download", "--disc", args.disc.resolve()],
            env=env)
        if not GEN_MARKER.is_file():
            raise SystemExit(f"Generation did not produce {GEN_MARKER}")
    elif args.action == "build":
        prepare_framework(check_only=True)
        if not (SDL_DIR / ".psxrecomp-archive").is_file():
            raise SystemExit("Run `python tools/android.py prepare` first.")
        if not args.compile_check and not GEN_MARKER.is_file():
            raise SystemExit("No generated game code. Run `python tools/android.py generate "
                             "--disc <your .cue>` first.")
        sdk = android_sdk()
        env = dict(os.environ, ANDROID_HOME=str(sdk))
        abis = ",".join(args.abi or ["arm64-v8a"])
        run(gradle_command() + ["--no-daemon", "assembleRelease", f"-Pfft.abis={abis}",
                                f"-Pfft.compileCheck={'true' if args.compile_check else 'false'}"],
            cwd=ANDROID, env=env)
        print(f"\nAPK: {APK}\nIt contains code generated from your disc: do not share it.")
    else:
        if not APK.is_file():
            raise SystemExit("No APK yet. Run `python tools/android.py build` first.")
        adb = shutil.which("adb") or str(android_sdk() / "platform-tools" / "adb")
        run([adb, "install", "-r", APK])


if __name__ == "__main__":
    main()
