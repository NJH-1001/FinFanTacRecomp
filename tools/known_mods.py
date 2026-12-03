"""Install supported third-party FFT disc mods as local runtime mod packages.

A known mod is distributed by its authors as a patch against the stock USA
disc. This tool never builds or keeps a patched disc. It verifies the player's
stock dump and the exact mod patch, then converts the patch into a local
package under <exe-dir>/mods/installed:

* every changed disc sector outside the boot executable becomes a guarded
  ``disc_raw`` overlay whose stock range is checked by SHA-256 before launch;
* changes to the boot executable become guarded ``main_exe`` patches. The
  stock executable sectors stay untouched, so the statically recompiled code
  still matches what the BIOS loads, and only the changed ranges run through
  the runtime's dirty-RAM interpreter / native-overlay path.

The generated package contains data derived from the player's disc and the
mod patch. It is local output like generated/ and must never be committed or
redistributed.

    python tools/known_mods.py list
    python tools/known_mods.py install tlw-1.02 --patch "The Lion War of the Lions v1.02.7z" --enable
    python tools/known_mods.py uninstall tlw-1.02
"""
from __future__ import annotations

import argparse
import bisect
import hashlib
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import tempfile
import tomllib

ROOT = Path(__file__).resolve().parents[1]
SECTOR = 2352
USER_OFFSET = 24
USER_SIZE = 2048
EXE_HEADER = 0x800
# Unchanged gaps up to these sizes are folded into one guarded operation.
EXE_MERGE_GAP = 16
SECTOR_MERGE_GAP = 4
MAX_OVERLAY_SECTORS = 256

KNOWN_MODS = {
    "tlw-1.02": {
        "package_id": "fft.mod.tlw",
        "version": "1.0.2",
        "name": "The Lion War of the Lions",
        "author": "Team TLW",
        "source_name": "Final Fantasy Hacktics",
        "source_url": "https://ffhacktics.com/smf/index.php?board=78.0",
        "license": "Distributed by Team TLW; supply your own copy of the patch",
        "description": (
            "Team TLW's PlayStation port of the War of the Lions content: new "
            "scenes and battles, Dark Knight, Balthier and Ashley Riot, a "
            "20-unit party plus bench, WotL script and more. Built locally "
            "from your stock disc and your copy of the v1.02 PPF. Saves are "
            "not compatible with the unmodified game."),
        "feature_name": "The Lion War of the Lions 1.02",
        "group": "Total conversion",
        # Semantic conflicts that byte guards cannot detect, as
        # {package_id: feature_id}. Byte-level collisions with installed or
        # bundled packages are found at install time (see guard_collisions).
        # Disable Idle Animation is compatible: TLW leaves its hooked routines
        # (BATTLE.BIN 0x80070E6C turn dispatcher, 0x80082EEC-0x800830FF idle
        # selection and stubs), every call into them and all 14 SEQ files
        # untouched.
        "conflicts": {},
        "patch_format": "ppf3",
        "patch_name": "The LionWar of the Lions v1.02.ppf",
        "patch_size": 17777623,
        "patch_sha256": "24c95dbe5cd0c5fc4f5beed1fdb87de15244d4e7afbeda1e2fcbdb1ecfa6ceef",
        "result_md5": "61a3acfea542e36726721dec50fb88ba",
        "result_boot_exe": "TLWL_942.21",
        "result_exe_sha256": "874bc02823a17f57f3cdfe222cdd0d13af4aa69ef55ad984eee0bf4727e4976b",
    },
}


def fail(message: str) -> None:
    raise SystemExit("known_mods: " + message)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 22), b""):
            h.update(chunk)
    return h.hexdigest()


def load_game() -> dict:
    with (ROOT / "game.toml").open("rb") as f:
        return tomllib.load(f)


def cue_bin(cue: Path) -> Path:
    for line in cue.read_text(errors="replace").splitlines():
        text = line.strip()
        if text[:4].upper() != "FILE":
            continue
        rest = text[4:].strip()
        name = rest[1:rest.index('"', 1)] if rest.startswith('"') else rest.split()[0]
        return (cue.parent / name).resolve()
    fail(f"no FILE line in {cue}")


def resolve_stock_bin(disc: Path | None, game: dict) -> Path:
    prep = game["prepare_disc"]
    if disc is None:
        disc = ROOT / prep["out_dir"] / prep["bin_name"]
    disc = disc.resolve()
    if not disc.exists():
        fail(f"stock disc not found: {disc} (pass --disc)")
    return cue_bin(disc) if disc.suffix.lower() == ".cue" else disc


def read_ppf3(data: bytes) -> list[tuple[int, bytes]]:
    if data[:5] != b"PPF30" or data[5] != 2:
        fail("patch is not a PPF 3.0 file")
    blockcheck, undo = data[57], data[58]
    pos = 60 + (1024 if blockcheck else 0)
    end = len(data)
    diz = data.rfind(b"@BEGIN_FILE_ID.DIZ")
    if diz >= pos:
        end = diz
    records = []
    while pos < end:
        if end - pos < 9:
            fail("truncated PPF record")
        offset = struct.unpack_from("<Q", data, pos)[0]
        size = data[pos + 8]
        pos += 9
        records.append((offset, data[pos:pos + size]))
        pos += size * (2 if undo else 1)
    if pos != end:
        fail("PPF record stream is malformed")
    return records


def load_patch(path: Path, mod: dict) -> bytes:
    path = path.resolve()
    if not path.exists():
        fail(f"patch not found: {path}")
    if path.suffix.lower() != ".7z":
        return path.read_bytes()
    seven = shutil.which("7z") or shutil.which("7za")
    for candidate in (Path(os.environ.get("ProgramFiles", r"C:\Program Files")) / "7-Zip/7z.exe",
                      Path(os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)")) / "7-Zip/7z.exe"):
        if not seven and candidate.exists():
            seven = str(candidate)
    if not seven:
        fail("7-Zip is needed to read a .7z archive; extract the .ppf and pass it instead")
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run([seven, "e", "-y", f"-o{tmp}", str(path), mod["patch_name"]],
                       check=True, capture_output=True)
        member = Path(tmp) / mod["patch_name"]
        if not member.exists():
            fail(f"{path.name} does not contain {mod['patch_name']}")
        return member.read_bytes()


class Image:
    """Stock BIN plus an in-memory overlay of the sectors a patch touches."""

    def __init__(self, path: Path):
        self.path = path
        self.size = path.stat().st_size
        if self.size % SECTOR:
            fail(f"{path.name} is not a raw 2352-byte-sector BIN")
        self.file = path.open("rb")
        self.patched: dict[int, bytearray] = {}

    def stock_sector(self, lba: int) -> bytes:
        self.file.seek(lba * SECTOR)
        return self.file.read(SECTOR)

    def sector(self, lba: int, patched: bool) -> bytes:
        if patched and lba in self.patched:
            return bytes(self.patched[lba])
        return self.stock_sector(lba)

    def apply(self, records):
        for offset, data in records:
            if offset + len(data) > self.size:
                fail("patch writes beyond the end of the stock image (expanded image?)")
            at = 0
            while at < len(data):
                lba, within = divmod(offset + at, SECTOR)
                buf = self.patched.get(lba)
                if buf is None:
                    buf = self.patched[lba] = bytearray(self.stock_sector(lba))
                n = min(len(data) - at, SECTOR - within)
                buf[within:within + n] = data[at:at + n]
                at += n
        # Records may rewrite bytes with their stock values.
        for lba in [l for l, buf in self.patched.items() if bytes(buf) == self.stock_sector(l)]:
            del self.patched[lba]

    def digests(self):
        """Single pass: (stock md5, patched md5)."""
        stock, patched = hashlib.md5(), hashlib.md5()
        self.file.seek(0)
        lba = 0
        while True:
            chunk = self.file.read(SECTOR * 4096)
            if not chunk:
                break
            stock.update(chunk)
            count = len(chunk) // SECTOR
            if any(l in self.patched for l in range(lba, lba + count)):
                view = bytearray(chunk)
                for l in range(lba, lba + count):
                    if l in self.patched:
                        o = (l - lba) * SECTOR
                        view[o:o + SECTOR] = self.patched[l]
                patched.update(view)
            else:
                patched.update(chunk)
            lba += count
        return stock.hexdigest(), patched.hexdigest()

    def user(self, lba: int, patched: bool) -> bytes:
        return self.sector(lba, patched)[USER_OFFSET:USER_OFFSET + USER_SIZE]

    def files(self, patched: bool) -> dict[str, tuple[int, int]]:
        pvd = self.user(16, patched)
        if pvd[1:6] != b"CD001":
            fail("no ISO9660 volume descriptor")
        out = {}

        def walk(lba, size, prefix):
            for i in range((size + USER_SIZE - 1) // USER_SIZE):
                block, j = self.user(lba + i, patched), 0
                while j < USER_SIZE and block[j]:
                    rec = block[j:j + block[j]]
                    j += block[j]
                    name = rec[33:33 + rec[32]]
                    if name in (b"\0", b"\1"):
                        continue
                    entry = (struct.unpack_from("<I", rec, 2)[0], struct.unpack_from("<I", rec, 10)[0])
                    text = prefix + name.decode("latin1").split(";")[0]
                    if rec[25] & 2:
                        walk(*entry, text + "/")
                    else:
                        out[text] = entry

        root = pvd[156:190]
        walk(struct.unpack_from("<I", root, 2)[0], struct.unpack_from("<I", root, 10)[0], "/")
        return out

    def file_bytes(self, entry, patched: bool) -> bytes:
        lba, size = entry
        data = b"".join(self.user(lba + i, patched)
                        for i in range((size + USER_SIZE - 1) // USER_SIZE))
        return data[:size]


def runs(pairs, gap):
    merged = []
    for start, end in pairs:
        if merged and start - merged[-1][1] <= gap:
            merged[-1][1] = max(merged[-1][1], end)
        else:
            merged.append([start, end])
    return merged


def hexbytes(data: bytes) -> str:
    return " ".join(f"{b:02x}" for b in data)


def toml_str(text: str) -> str:
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"') + '"'


def exe_patches(stock: bytes, modded: bytes, load: int):
    if len(stock) != len(modded) or stock[:EXE_HEADER] != modded[:EXE_HEADER]:
        fail("mod changes the boot executable layout; only in-place edits are supported")
    diffs, i = [], EXE_HEADER
    while i < len(stock):
        if stock[i] != modded[i]:
            j = i
            while j < len(stock) and stock[j] != modded[j]:
                j += 1
            diffs.append((i, j))
            i = j
        else:
            i += 1
    for start, end in runs(diffs, EXE_MERGE_GAP):
        yield load + start - EXE_HEADER, stock[start:end], modded[start:end]


def disc_targets(stock_bin: Path, stock_bin_sha: str, extra: list[Path], game: dict) -> list[str]:
    """SHA-256 of every file the runtime may hash as 'the disc'.

    The runtime hashes the path it launches with, which is a CUE or a BIN.
    Collect the prepared copy, the path given here and the paths the launcher
    remembers, keeping only those that resolve to this exact stock data track.
    """
    prep = game["prepare_disc"]
    candidates = [ROOT / prep["out_dir"] / prep["cue_name"], ROOT / prep["out_dir"] / prep["bin_name"], *extra]
    for build in ("build-release", "build-windows"):
        for cfg in ("disc.cfg", "rom.cfg"):
            p = ROOT / build / cfg
            if p.exists():
                text = p.read_text(errors="replace").strip()
                if text:
                    candidates.append(Path(text))
    seen, digests, bin_ok = set(), [stock_bin_sha], {stock_bin.resolve(): True}
    for c in candidates:
        try:
            c = c.resolve()
        except OSError:
            continue
        if c in seen or not c.is_file():
            continue
        seen.add(c)
        target = cue_bin(c) if c.suffix.lower() == ".cue" else c
        if target not in bin_ok:
            bin_ok[target] = (target.is_file() and target.stat().st_size == stock_bin.stat().st_size
                              and sha256_file(target) == stock_bin_sha)
        if bin_ok[target]:
            digest = sha256_file(c) if c != stock_bin.resolve() else stock_bin_sha
            if digest not in digests:
                digests.append(digest)
    return digests


def guard_collisions(mods_root: Path, own_id: str, image: Image,
                     exe_ranges: list[tuple[int, int]]) -> dict[str, tuple[str, str]]:
    """Other packages whose guarded bytes this mod changes.

    Runtime disc guards are checked after a raw overlay is applied, and one
    failed guard disables every disc patch for the session. Executable patches
    that overlap ours would be rejected by the resolver. Either way the pair
    cannot run together, so report it as {package_id: (feature_id, reason)}.
    """
    found: dict[str, tuple[str, str]] = {}
    manifests = [*mods_root.glob("bundled/*/*/manifest.toml"), *mods_root.glob("installed/*/*/manifest.toml")]
    for path in manifests:
        try:
            with path.open("rb") as f:
                manifest = tomllib.load(f)
        except (OSError, tomllib.TOMLDecodeError):
            continue
        package_id = manifest.get("id", "")
        if not package_id or package_id == own_id or package_id in found:
            continue
        operations = [(p, len(bytes.fromhex(p["expected"].replace(" ", ""))))
                      for p in manifest.get("patch", []) if "expected" in p]
        operations += [(o, None) for o in manifest.get("overlay", [])]
        for op, size in operations:
            target, feature = op.get("target"), op.get("feature", "legacy")
            if target == "main_exe":
                lo, hi = op["address"], op["address"] + size
                if any(lo < end and start < hi for start, end in exe_ranges):
                    found[package_id] = (feature, f"executable patch at 0x{lo:08X} overlaps this mod")
                    break
                continue
            if target not in ("disc_user", "disc_raw", "disc"):
                continue
            if size is None:  # file-backed overlay: any shared sector is unsafe
                unit = USER_SIZE if target == "disc_user" else SECTOR
                size = (path.parent / op["file"]).stat().st_size if "file" in op else 0
                first, last = op["offset"] // unit, (op["offset"] + max(size, 1) - 1) // unit
                if any(l in image.patched for l in range(first, last + 1)):
                    found[package_id] = (feature, f"disc overlay at LBA {first} shares sectors with this mod")
                    break
                continue
            if target == "disc_user":
                lba, within = divmod(op["offset"], USER_SIZE)
                within += USER_OFFSET
            else:
                lba, within = divmod(op["offset"], SECTOR)
            if lba in image.patched:
                stock = image.stock_sector(lba)[within:within + size]
                if bytes(image.patched[lba][within:within + size]) != stock:
                    found[package_id] = (feature, f"guarded bytes at LBA {lba}+{within} are changed by this mod")
                    break
    return found


def default_mods_root() -> Path:
    for build in ("build-release", "build-windows"):
        if (ROOT / build / "Final_Fantasy_Tactics_Recompiled.exe").exists():
            return ROOT / build / "mods"
    fail("no local build found; pass --mods-root <exe-dir>/mods")


def write_state(mods_root: Path, enable: dict[tuple[str, str], bool]) -> None:
    """Merge feature switches into mods/state.toml (format 2), as the runtime writes it."""
    path = mods_root / "state.toml"
    state = {"format_version": 2}
    if path.exists():
        with path.open("rb") as f:
            state = tomllib.load(f)
    if state.get("format_version") != 2:
        fail(f"unsupported {path} format; toggle the mod in the launcher instead")
    packages = state.setdefault("package", [])
    features = state.setdefault("feature", [])
    for (package_id, feature_id), value in enable.items():
        if not any(p.get("id") == package_id for p in packages):
            packages.append({"id": package_id})
        row = next((f for f in features if f.get("package_id") == package_id and f.get("id") == feature_id), None)
        if row is None:
            features.append({"package_id": package_id, "id": feature_id, "enabled": value})
        else:
            row["enabled"] = value
    lines = ["format_version = 2"]
    for p in sorted(packages, key=lambda p: p["id"]):
        lines += ["", "[[package]]", f"id = {toml_str(p['id'])}"]
        if p.get("version"):
            lines.append(f"version = {toml_str(p['version'])}")
        if "enabled" in p:
            lines.append(f"enabled = {'true' if p['enabled'] else 'false'}")
        for key in ("values",):
            if p.get(key):
                lines.append(f"[package.{key}]")
                lines += [f"{k} = {toml_str(str(v))}" for k, v in p[key].items()]
    for f in sorted(features, key=lambda f: (f["package_id"], f["id"])):
        lines += ["", "[[feature]]", f"package_id = {toml_str(f['package_id'])}",
                  f"id = {toml_str(f['id'])}", f"enabled = {'true' if f['enabled'] else 'false'}"]
        for key in ("values", "resources"):
            if f.get(key):
                lines.append(f"[feature.{key}]")
                lines += [f"{k} = {toml_str(str(v))}" for k, v in f[key].items()]
    tmp = path.with_suffix(".toml.tmp")
    tmp.write_text("\n".join(lines) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def install(args) -> None:
    mod = KNOWN_MODS[args.mod]
    game = load_game()
    prep = game["prepare_disc"]
    stock_bin = resolve_stock_bin(args.disc, game)

    patch = load_patch(args.patch, mod)
    if len(patch) != mod["patch_size"] or sha256_bytes(patch) != mod["patch_sha256"]:
        fail(f"{args.patch.name} is not {mod['feature_name']} (patch digest mismatch)")
    print(f"patch      {mod['patch_name']}: digest OK")

    image = Image(stock_bin)
    if image.size not in prep["known_sizes"]:
        fail(f"{stock_bin.name} is not the supported stock disc (size mismatch)")
    image.apply(read_ppf3(patch))
    print(f"disc       hashing {stock_bin.name} ...")
    stock_md5, result_md5 = image.digests()
    if stock_md5 not in prep["known_md5"]:
        fail(f"{stock_bin.name} is not the supported stock disc ({stock_md5}); the mod needs a clean, unexpanded dump")
    if result_md5 != mod["result_md5"]:
        fail(f"patched image digest {result_md5} does not match the published mod result")
    print(f"disc       stock md5 {stock_md5} OK; patched result md5 {result_md5} OK")

    stock_files, mod_files = image.files(False), image.files(True)
    boot = "/" + prep["boot_exe"]
    exe_entry = stock_files[boot]
    if mod_files.get("/" + mod["result_boot_exe"]) != exe_entry:
        fail("mod moved the boot executable; only in-place executable edits are supported")
    stock_exe = image.file_bytes(exe_entry, False)
    mod_exe = image.file_bytes(exe_entry, True)
    if sha256_bytes(mod_exe) != mod["result_exe_sha256"]:
        fail("modded executable digest mismatch")
    load = struct.unpack_from("<I", stock_exe, 0x18)[0]
    patches = list(exe_patches(stock_exe, mod_exe, load))

    exe_lbas = set(range(exe_entry[0], exe_entry[0] + (exe_entry[1] + USER_SIZE - 1) // USER_SIZE))
    changed = sorted(l for l in image.patched if l not in exe_lbas)
    groups = []
    for start, end in runs([(l, l + 1) for l in changed], SECTOR_MERGE_GAP):
        # Never fold a gap across the executable: those sectors must stay stock.
        cut = sorted(l for l in exe_lbas if start <= l < end)
        bounds = [start] + [b for l in cut for b in (l, l + 1)] + [end]
        for a, b in zip(bounds[::2], bounds[1::2]):
            for s in range(a, b, MAX_OVERLAY_SECTORS):
                if s < min(b, s + MAX_OVERLAY_SECTORS):
                    groups.append((s, min(b, s + MAX_OVERLAY_SECTORS)))

    mods_root = (args.mods_root or default_mods_root()).resolve()
    conflicts = {pid: (feature, "known incompatibility") for pid, feature in mod["conflicts"].items()}
    exe_ranges = [(address, address + len(expected)) for address, expected, _ in patches]
    conflicts.update(guard_collisions(mods_root, mod["package_id"], image, exe_ranges))
    for pid, (feature, reason) in sorted(conflicts.items()):
        print(f"conflict   {pid}/{feature}: {reason}")
    if not conflicts:
        print("compatible no byte collisions with installed or bundled packages")

    stock_bin_sha = sha256_file(stock_bin)
    extra = [args.disc] if args.disc else []
    targets = disc_targets(stock_bin, stock_bin_sha, extra, game)

    final = mods_root / "installed" / mod["package_id"] / mod["version"]
    staging = Path(tempfile.mkdtemp(prefix=".known-mod-", dir=mods_root))
    try:
        (staging / "overlays").mkdir()
        overlays = []
        for n, (start, end) in enumerate(groups):
            payload = b"".join(image.sector(l, True) for l in range(start, end))
            stock = b"".join(image.stock_sector(l) for l in range(start, end))
            name = f"overlays/{n:04d}_{start:06d}.bin"
            (staging / name).write_bytes(payload)
            overlays.append((start * SECTOR, name, sha256_bytes(payload), sha256_bytes(stock)))

        out = [
            "# Generated locally by tools/known_mods.py from your stock disc and your",
            "# copy of the mod patch. Contains derived game data: keep it private.",
            "format_version = 6",
            f"id = {toml_str(mod['package_id'])}",
            f"version = {toml_str(mod['version'])}",
            f"name = {toml_str(mod['name'])}",
            f"author = {toml_str(mod['author'])}",
            f"description = {toml_str(mod['description'])}",
            f"license = {toml_str(mod['license'])}",
            f"source_name = {toml_str(mod['source_name'])}",
            f"source_url = {toml_str(mod['source_url'])}",
            'resolver = "declarative"',
            'save_compatibility = "isolated"',
            "conflicts = [" + ", ".join(toml_str(c) for c in sorted(conflicts)) + "]",
        ]
        for digest in targets:
            out += ["", "[[target]]", f"game_id = {toml_str(game['game']['id'])}", f"disc_sha256 = {toml_str(digest)}"]
        out += ["", "[[feature]]", 'id = "main"', f"name = {toml_str(mod['feature_name'])}",
                f"description = {toml_str(mod['description'])}", f"group = {toml_str(mod['group'])}",
                "default_enabled = false"]
        for address, expected, replace in patches:
            out += ["", "[[patch]]", 'feature = "main"', 'target = "main_exe"', f"address = 0x{address:08X}",
                    f"expected = {toml_str(hexbytes(expected))}", f"replace = {toml_str(hexbytes(replace))}"]
        for offset, name, digest, stock_digest in overlays:
            out += ["", "[[overlay]]", 'feature = "main"', 'target = "disc_raw"', f"offset = {offset}",
                    f"file = {toml_str(name)}", f"sha256 = {toml_str(digest)}",
                    f"expected_sha256 = {toml_str(stock_digest)}"]
        (staging / "manifest.toml").write_text("\n".join(out) + "\n", encoding="utf-8")

        if final.exists():
            shutil.rmtree(final)
        final.parent.mkdir(parents=True, exist_ok=True)
        os.replace(staging, final)
    finally:
        if staging.exists():
            shutil.rmtree(staging, ignore_errors=True)

    sectors = sum(e - s for s, e in groups)
    print(f"installed  {final}")
    print(f"           {len(patches)} executable patches, {len(overlays)} disc overlays "
          f"({sectors} sectors, {sectors * SECTOR / 2**20:.1f} MiB), {len(targets)} disc identities")
    if args.enable:
        switches = {(mod["package_id"], "main"): True}
        for other, (feature, _) in conflicts.items():
            switches[(other, feature)] = False
        write_state(mods_root, switches)
        print(f"enabled    {mod['package_id']}"
              + (f"; disabled conflicting {', '.join(sorted(conflicts))}" if conflicts else ""))
    else:
        print("           enable it on the launcher's Mods page (or rerun with --enable)")


def uninstall(args) -> None:
    mod = KNOWN_MODS[args.mod]
    mods_root = (args.mods_root or default_mods_root()).resolve()
    folder = mods_root / "installed" / mod["package_id"]
    if not folder.exists():
        print(f"{mod['package_id']} is not installed under {mods_root}")
        return
    shutil.rmtree(folder)
    write_state(mods_root, {(mod["package_id"], "main"): False})
    print(f"removed {folder}")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="action", required=True)
    sub.add_parser("list", help="show supported mods")
    inst = sub.add_parser("install", help="build a local package from a mod patch")
    inst.add_argument("mod", choices=sorted(KNOWN_MODS))
    inst.add_argument("--patch", type=Path, required=True, help="the mod's .ppf, or its .7z release archive")
    inst.add_argument("--disc", type=Path, help="stock CUE or BIN (default: the prepared disc/ copy)")
    inst.add_argument("--mods-root", type=Path, help="<exe-dir>/mods (default: the local build)")
    inst.add_argument("--enable", action="store_true", help="enable it and disable conflicting mods")
    rm = sub.add_parser("uninstall", help="remove a generated package")
    rm.add_argument("mod", choices=sorted(KNOWN_MODS))
    rm.add_argument("--mods-root", type=Path)
    args = ap.parse_args()
    if args.action == "list":
        for key, mod in KNOWN_MODS.items():
            print(f"{key:10s} {mod['feature_name']}  ({mod['package_id']}, patch sha256 {mod['patch_sha256'][:16]}...)")
    elif args.action == "install":
        install(args)
    else:
        uninstall(args)


if __name__ == "__main__":
    main()
