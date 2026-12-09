# Final Fantasy Tactics Recompiled

An unofficial, noncommercial PSXRecomp compatibility project for **Final Fantasy
Tactics** (USA, `SCUS-94221`), also called **FinFanTacRecomp**.

**[Download the latest setup kit](https://github.com/NJH-1001/FinFanTacRecomp/releases/latest)**

Releases are **owned-input setup kits**: you supply your legally obtained disc
and generate the playable executable locally. No disc data, extracted game
executable, generated game code, retail PlayStation BIOS, saves, captures, or
analysis databases are included. OpenBIOS is included and used by default.

## Supported targets

- Windows 10 or 11, x86-64, Intel or AMD processor
- Linux x86-64
- macOS 11 or newer, Apple Silicon or Intel
- Android 8.0 or newer, 64-bit ARM: **build-it-yourself only, experimental and
  not yet tested on a device** (see [Android](#android))
- Final Fantasy Tactics (USA), `SCUS-94221`
- Matching Redump-style CUE/BIN disc dump (data track MD5: `b156ba386436d20fd5ed8d37bab6b624`)
- OpenBIOS with recompiled LLE execution
- Keyboard and SDL3-compatible controllers

## Using a release kit

1. Download the setup ZIP for your platform from
   [Releases](https://github.com/NJH-1001/FinFanTacRecomp/releases).
2. Extract the entire ZIP to a writable folder outside `Program Files`.
3. On Windows, run `Final_Fantasy_Tactics_Recompiled.exe`. On Linux or macOS,
   run `Final_Fantasy_Tactics_Recompiled` from a terminal in the extracted folder.
4. Select your legally obtained USA CUE file, then choose **Generate and Rebuild**.
   Game code is generated and compiled only on your computer.
5. Reopen the same executable after the build finishes. It starts the locally
   built game from `build-release/`.

The initial build requires Python 3 and a compatible CMake/Ninja/Clang toolchain;
the setup wizard can download its supported toolchain. Keep the extracted kit
together. See `README-SETUP.txt` inside the ZIP for setup details. Connect your
controller before launch and review Player 1's device and bindings in the launcher.

Linux and macOS are initial native setup-host releases built and smoke-tested on
GitHub-hosted Ubuntu and macOS runners. Gameplay validation remains strongest on
Windows; platform-specific controller, audio, rendering and full-game behavior
still need broader physical testing.

## Android

The Android port is built on your computer from your own disc and installed
on your own device; no APK is published, because the APK contains code
generated from your disc. You need the desktop developer prerequisites below
plus the Android SDK/NDK, JDK 17+ and Gradle:

```sh
python tools/android.py prepare
python tools/android.py generate --disc "/path/to/Final Fantasy Tactics (USA).cue"
python tools/android.py build
python tools/android.py install
```

The app imports and MD5-checks your CUE/BIN, offers the 16:9 3D View mod and
an on-screen pad, and uses SDL3 controllers. It uses the software renderer.
The port compiles and packages for `arm64-v8a` and `x86_64` but has not yet
been run on a device. See [android/README.md](android/README.md).

## Optional enhancements

### 16:9 3D View

Enable **16:9 3D View** in the launcher's **Mods** page before starting the game.
It reveals additional scenery in battles and in-engine 3D cutscenes. Standalone
2D screens and FMVs retain 4:3 presentation, and the battle interface keeps its
authored proportions rather than being stretched.

The option is disabled by default and marked experimental. The opening church,
first battle, four camera rotations, scene fades, battle-condition splash and
command-menu backdrop have been checked. Later maps still need broader testing.

### CRT Filter

Enable **CRT Filter** in the launcher's **Mods** page and choose its **Look**:

- **Monitor**: a studio monitor fed RGB. It has sharp scanlines, a fine
  aperture-grille phosphor mask, a faint glow and a flat face.
- **TV**: a television fed S-Video. It has softer colour, a slot mask, more
  glow and curved glass with rounded, darkened corners.

The filter changes only how the picture is presented. It draws each of the
game's display lines as a beam and works out how much light reaches every
window pixel. Because of that, the lines stay even at any window size. They
fade out when the window is too small to resolve them. The filter is part of the
OpenGL presenter, so enabling it selects the OpenGL renderer. It does not apply
on Android, which uses the software renderer. The looks follow the CRT model
of the Weltall project. The filter is disabled by default.

### Rendering and supersampling

Software rendering is the default. **OpenGL with 2x supersampling** has also
been verified in the opening scenes and first battle. This release includes
corrections for the comb-like texture edges, background-gradient seams,
transition corners and terrain disappearing beneath the widened menu backdrop.
Vulkan has not received the same live scene verification.

### Game speed: 60, 90 and 120 FPS

Press **F5**, or hold **Select** and press **L1** on a controller, to cycle the
game speed: **60 FPS** (original), **90 FPS** (1.5x) and **120 FPS** (2x). An
on-screen message shows the new speed. Rebind the key with `GameSpeed = ...`
under `[KeyMap]` in `config.ini`.

Music stays at its original pitch and tempo:

- At 90 or 120 FPS the sound chip runs on real time, so notes keep their pitch
  and the audio output does not overflow.
- The runtime watches which interrupt starts the music notes. If one root
  counter is responsible, only that counter is slowed back to real time. The
  sequencer then keeps its original tempo while the rest of the game runs
  faster. The on-screen message names the counter.
- If no root counter is clearly responsible, the message says *tempo follows
  game*: pitch stays correct, but songs play faster.
- The selected speed is a ceiling. Battles and event scenes are much heavier
  than menus and the world map, and a slower PC may not reach 90 or 120 FPS
  there. In that case the game does not run flat out: its speed would swing
  from moment to moment, and the sound would skip around menus, effects and
  sound effects. Instead the runtime measures how fast the PC can go and
  holds the game at a steady speed with about 15% to spare, for example
  1.4x instead of 2x. The sound chip and the music counter run at exactly
  that speed. When the scene gets lighter, the speed climbs back after a
  couple of seconds.
- If the sound buffer runs low after a slowdown, the sound chip briefly makes
  a few percent more samples until the buffer is full again. Pitch and tempo
  do not change; only the buffering does.

Movies, which use XA streaming, always play at 60 FPS. A faster speed resumes
when the movie ends. Game speed is unavailable in netplay. On a 60 Hz display,
90 and 120 FPS present about 60 frames per second while the game updates at
the selected rate. A 120 Hz display shows every frame at 120 FPS.

Checked in live FFT play on a battle savestate (idle and in the battle
menus) and on the world map, including on a heavily throttled CPU. The
`game_speed` TCP debug command reports which interrupt plays the music notes,
which counter is held at real time, the speed the game is held at
(`pace_ratio`), the sound clock (`audio_ratio`), and the speed and capacity
last measured (`achieved_x1000`, `capacity_x1000`). `game_speed fps=90`
selects a speed the same way the hotkey does. `spu_events` now stamps each
key-on and key-off with the audio sample clock and whether an interrupt
handler wrote it.

## Supported third-party mods

Some fan mods are distributed as patches against the stock USA disc. Supported
ones are installed with `tools/known_mods.py`, which needs only the mod's own
release and the disc you already use. It never builds a patched disc and never
regenerates or rebuilds the game. It checks your stock dump and the exact mod
patch. Then it converts the patch into a local package in
`<exe-dir>/mods/installed/`, which you switch on and off on the launcher's
**Mods** page like any other mod:

- Changed disc sectors become guarded disc overlays, checked against your
  stock dump before every launch.
- Changes to the boot executable become guarded executable patches. The stock
  executable stays on disc, so the recompiled code still matches what the
  BIOS loads; only the changed ranges run through the runtime's
  interpreter/native-overlay path.

The generated package contains data derived from your disc and from the mod.
Keep it private and do not redistribute it.

| Mod | Key | Patch | Status |
|---|---|---|---|
| The Lion War of the Lions 1.02 (Team TLW) | `tlw-1.02` | `The LionWar of the Lions v1.02.ppf` (SHA-256 `24c95dbe…a6ceef`), or its `.7z` release | Boots through the TLW splash, title, New Game and the opening narration to name entry; battle-engine tutorial checked with **Disable Idle Animation** |

```powershell
python tools/known_mods.py install tlw-1.02 --patch "C:/path/to/The Lion War of the Lions v1.02.7z" --enable
```

Reading the `.7z` directly requires 7-Zip; otherwise extract the `.ppf` and
pass that. `--enable` switches the mod on. The installer also checks every
bundled and installed mod's guarded bytes against what the patch changes. It
marks a mod as conflicting only on a real collision, and `--enable` then turns
that mod off. The checks also record the CUE and BIN digests the runtime may
see. If you move or replace your disc files, run the install again.
`python tools/known_mods.py uninstall tlw-1.02` removes the package.

TLW works with **Disable Idle Animation**. TLW leaves its hooked BATTLE.BIN
routines, every call into them and all SEQ animation files untouched. In TLW's
battle-flow tutorial, waiting humanoid units hold their standing pose with both
enabled and walk in place without it. The mod's turn-start refresh, which only
runs during real battle turns, has not yet been exercised under TLW.

**Saves:** TLW saves are not compatible with the unmodified game, and the
runtime does not yet keep separate memory cards per mod. Back up your memory
cards (the `saves` folder) before playing TLW, and do not load TLW saves
without the mod or vanilla saves with it. The optional TLW movie patch, which
is distributed separately, is not supported yet.

## Controller compatibility

Player 1 selects a connected controller automatically. The guest controller is
locked to **digital mode**, with hybrid mode disabled; modern controllers are
mapped to the original PlayStation buttons. Bindings remain configurable.

| Controller family | Compatibility and verification |
|---|---|
| Nintendo Switch | SDL3 support; physical testing pending |
| Nintendo Switch 2-compatible | **PowerA Advantage Wired Controller for Nintendo Switch 2** (`20D6:A720`) tested over USB; explicit mapping included |
| PlayStation 4 / DualShock 4 | SDL3 support; physical testing pending |
| PlayStation 5 / DualSense | SDL3 support; physical testing pending |
| Xbox | SDL3 support; physical testing pending |

The PowerA test does not establish compatibility with every Switch 2 controller.
Bluetooth/wireless operation, rumble, stick clicks and extra rear buttons remain
unverified. The measured PowerA mapping intentionally omits unverified extra buttons.

## Controls

**FFT USA uses Circle to confirm**: press **K** on the keyboard, **A** on a
Nintendo controller, **Circle** on PlayStation, or **B** on Xbox.

| PlayStation input | Keyboard | Switch / Switch 2 | PS4 / PS5 | Xbox |
|---|---|---|---|---|
| D-pad | WASD or arrows | D-pad / left stick | D-pad / left stick | D-pad / left stick |
| Cross / Circle | J / K | B / A | Cross / Circle | A / B |
| Square / Triangle | U / I | Y / X | Square / Triangle | X / Y |
| L1 / R1 | Q / E | L / R | L1 / R1 | LB / RB |
| L2 / R2 | 1 / 3 | ZL / ZR | L2 / R2 | LT / RT |
| Start / Select | Enter / Backspace | Plus / Minus | Options / Share or Create | Menu / View |

Hotkeys: **F5** or **Select + L1** cycles the game speed (60/90/120 FPS);
hold **Tab** to fast-forward.

These are positional mappings. If the controller is not responding, check that
Player 1 is using the connected gamepad and that only one game instance is running.

## Building from the repository

The Git repository uses two pinned source submodules and a reviewed framework
patch. Use Git, Python 3.11 or newer, and a MinGW-w64 GCC/CMake/Ninja toolchain.
The development helper defaults to `C:/msys64/mingw64/bin`; use `--toolchain`
for another installation. Network access is needed for initial dependencies.

```powershell
git clone https://github.com/NJH-1001/FinFanTacRecomp.git
cd FinFanTacRecomp
python tools/bootstrap.py
python tools/windows.py check
python tools/windows.py generate --disc "C:/path/to/Final Fantasy Tactics (USA).cue"
python tools/windows.py build
python tools/windows.py run --disc "C:/path/to/Final Fantasy Tactics (USA).cue"
```

The development build is `build-windows/Final_Fantasy_Tactics_Recompiled.exe`
(RelWithDebInfo). Bootstrap verifies the upstream pins and applies the checked
patch without resetting local edits. Release kits already contain the prepared
SDK; use their launcher rather than these Git-checkout commands.

Never commit `disc/`, `generated/`, retail BIOS files, memory cards, save states,
captures, logs, or Ghidra projects. See [PUBLICATION.md](PUBLICATION.md).

## Status and reporting

Local verification covers disc validation, native OpenBIOS boot, title/menu,
character creation, church scenes, first-battle movement and attacks, the command
menu, the PowerA controller and keyboard input. This is **not a full-game
completion claim**. Extended play, save/load round trips, separate Windows 10/11
systems and AMD hardware remain outside the verified scope.

All 58 enabled emitter tests and five focused renderer tests pass, including
116 procedural Beetle raster comparisons. See [VERIFICATION.md](VERIFICATION.md)
and [RENDERING.md](RENDERING.md) for the detailed evidence and limits.

[Report a problem](https://github.com/NJH-1001/FinFanTacRecomp/issues) with the
release version, renderer, supersampling level, enabled mods, controller model
and reproduction steps. Do not attach disc data, generated game code, memory
cards, saves, captures or analysis databases to this repository.

## Licensing and trademarks

Framework and third-party components retain their licenses; see
[THIRD_PARTY.md](THIRD_PARTY.md). Game-owned files do not currently assert a new
license. Names and trademarks identify compatibility only. This project is not
affiliated with or endorsed by Square Enix, Sony Interactive Entertainment, or
the original developers and publishers.
