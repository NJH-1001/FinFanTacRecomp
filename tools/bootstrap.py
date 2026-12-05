"""Initialize pinned dependencies and apply the reviewed framework patches."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]


def git(directory, *args, check=True):
    directory = directory.resolve()
    return subprocess.run(
        ["git", "-c", "safe.directory=" + directory.as_posix(), "-C", str(directory), *args],
        check=check, capture_output=True, text=True)


def prepare(check_only=False):
    pins = dict(line.split("=", 1) for line in
                (ROOT / "framework_pins.txt").read_text().splitlines() if line)
    for name, pin in pins.items():
        folder = ROOT / name
        if not (folder / ".git").exists():
            if check_only:
                raise RuntimeError(f"Missing dependency: {name}; run python tools/bootstrap.py")
            git(ROOT, "submodule", "update", "--init", "--", name)
        if git(folder, "rev-parse", "HEAD").stdout.strip() != pin:
            raise RuntimeError(f"{name} does not match framework_pins.txt; preserve local work before changing it")
    manifest = json.loads((ROOT / "patches/manifest.json").read_text())
    patch = ROOT / "patches/psxrecomp-fft.patch"
    if (manifest["framework_base"] != pins["psxrecomp"] or
            hashlib.sha256(patch.read_bytes()).hexdigest() != manifest["patch_sha256"]):
        raise RuntimeError("Framework patch identity check failed")
    # Reviewed patches in application order: the FFT patch, then follow-ups
    # (the Android port) that apply on top of it.
    patches = [patch]
    for followup in manifest.get("followup_patches", []):
        extra = ROOT / "patches" / followup["file"]
        if hashlib.sha256(extra.read_bytes()).hexdigest() != followup["sha256"]:
            raise RuntimeError(f"Framework patch identity check failed: {extra.name}")
        patches.append(extra)
    fw = ROOT / "psxrecomp"
    # The newest patch that reverse-applies marks how far the stack is applied.
    applied = 0
    for index in range(len(patches), 0, -1):
        if git(fw, "apply", "--reverse", "--check", str(patches[index - 1]), check=False).returncode == 0:
            applied = index
            break
    if applied == len(patches):
        print("Pinned dependencies and framework patches verified.")
        return
    if check_only:
        raise RuntimeError("Framework patches are not applied; run python tools/bootstrap.py")
    for extra in patches[applied:]:
        result = git(fw, "apply", "--check", str(extra), check=False)
        if result.returncode:
            raise RuntimeError(f"{extra.name} conflicts with local edits:\n" + result.stderr)
        git(fw, "apply", "--whitespace=nowarn", str(extra))
        print(f"Applied the reviewed framework patch {extra.name}.")

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify without modifying dependencies")
    try:
        prepare(parser.parse_args().check)
    except (RuntimeError, subprocess.CalledProcessError) as error:
        raise SystemExit(str(error))
