# Verified framework changes

`psxrecomp-fft.patch` applies to the PSXRecomp commit in `framework_pins.txt`.
It includes the rendering, controller database loading, Windows verification,
packaging, 60/90/120 FPS game speed (with the music clock held at real time)
and independent Beetle diagnostic changes used for this project.
`manifest.json` records the patch digest and complete affected-file list.

`psxrecomp-android.patch` applies on top of it and adds the Android port's
framework support: the runtime builds as `libmain.so` for SDL's
`SDLActivity`, a stack-switching fiber backend for arm64 and x86-64 (bionic
lacks `makecontext`/`swapcontext`), an Android entry shim (large-stack runtime
thread, logcat output, app data folder as the runtime anchor) and the software
renderer on Android. Desktop builds are unchanged. `manifest.json` lists it
under `followup_patches` with its digest and affected files.

`psxrecomp-crt.patch` applies last. It adds a CRT presentation pass to the
OpenGL presenter. The pass runs in the present and frame-interpolation shaders
and covers game content only, never the OSD or bezel. The patch also adds the
`psx_mod_set_crt_look` mod API, which the game-owned `fft.presentation.crt`
package (`src/fft_crt.c`) uses to select the Monitor or TV look. Nothing
changes unless that mod is enabled.

Run `python tools/bootstrap.py` after cloning. It verifies dependency pins,
applies the patches once, in order, and refuses conflicting edits. It does not reset or
overwrite an existing checkout. `--check` performs read-only verification.
The Windows development helper also runs this preparation step.

The patch was applied against a pristine pinned Git index and every resulting
file compared with the locally verified implementation. The procedural raster
fixture contains generated test patterns and hashes, not game pixels or code.
Private session logs are omitted. Existing upstream notices remain intact;
see `THIRD_PARTY.md`. No framework fork or unpublished commit is required.
