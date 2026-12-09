cmake_minimum_required(VERSION 3.20)
set(PSXRECOMP_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/psxrecomp" CACHE PATH
    "Path to psxrecomp")
if(NOT EXISTS "${PSXRECOMP_ROOT}/runtime/runtime.cmake")
    message(FATAL_ERROR
        "PSXRecomp runtime is missing: ${PSXRECOMP_ROOT}/runtime/runtime.cmake\n"
        "This project expects the psxrecomp framework checkout at ${PSXRECOMP_ROOT}.\n"
        "Run: git submodule update --init --recursive\n"
        "If psxrecomp/ is not a submodule, set -DPSXRECOMP_ROOT=<path-to-psxrecomp>.")
endif()

project(FinFanTacRecomp LANGUAGES C CXX)

# --- Android (android/ Gradle project) --------------------------------------
# The APK is built from code generated on a desktop from the player's own disc;
# nothing is generated or compiled on the device. Its Java launcher replaces
# the Dear ImGui launcher and setup wizard, so those desktop-only surfaces
# (and netplay, rewind and Vulkan) are switched off here.
if(ANDROID)
    set(PSX_RECOMP_UI OFF CACHE BOOL "Android uses its own launcher activity" FORCE)
    set(PSX_NETPLAY OFF CACHE BOOL "Single-player title" FORCE)
    set(PSX_REWIND OFF CACHE BOOL "Build local rewind (requires retcomm-rbengine)" FORCE)
    set(PSX_ENABLE_VULKAN OFF CACHE BOOL "Vulkan backend is desktop-only" FORCE)
    set(PSX_SDL_BACKEND SDL3 CACHE STRING "SDL backend" FORCE)
    option(FFT_ANDROID_COMPILE_CHECK
        "Build the Android library without generated game code. For CI compile checks only: the result cannot play." OFF)
    # The APK carries only the bundled MIT OpenBIOS, recompiled with the game.
    set(PSXRECOMP_BIOS_STEMS "OpenBIOS" CACHE STRING "BIOS backends to link" FORCE)
    if(FFT_ANDROID_COMPILE_CHECK)
        set(PSXRECOMP_FORCE_SETUP_HOST ON CACHE BOOL "Android compile check" FORCE)
        set(PSXRECOMP_ALLOW_NO_BIOS ON CACHE BOOL "Android compile check" FORCE)
    else()
        set(PSXRECOMP_REQUIRE_GAME_C ON CACHE BOOL
            "Android cannot generate on device; generate on a desktop first" FORCE)
    endif()
    set(FFT_ANDROID_RUNTIME_DIR "" CACHE PATH
        "Directory the Gradle build packages as APK assets (runtime data)")
endif()

# --- Opt-in product surfaces (OFF by default in the framework) -------------
# Scaffold prompts / flags fill these. Without recomp-ui, PSX_RECOMP_UI is OFF.
# Setup-host CI requires WIZARD_CMAKE_BLOCK / ENABLE_SETUP_WIZARD (FORCE_SETUP_HOST
# alone does not open first-run / Generate & rebuild).
set(PSX_RECOMP_UI ON CACHE BOOL "Enable launcher and local generation wizard")
set(PSX_NETPLAY OFF CACHE BOOL "Single-player title")
# The source package does not bundle retcomm-rbengine. Keep the launcher rebuild
# consistent with the verified setup/development builds and hide rewind controls.
set(PSX_REWIND OFF CACHE BOOL "Build local rewind (requires retcomm-rbengine)")
set(PSX_SETUP_WIZARD ON CACHE BOOL "Generate locally from the player's disc")

include("${PSXRECOMP_ROOT}/runtime/runtime.cmake")

# This project's own mod catalog. The FRAMEWORK stages it -- together with its
# builtin psx.* packages -- into <exe-dir>/mods/bundled, and refuses to
# configure if a catalog exists here but is not declared. Never copy it by
# hand: five titles did, and framework 4cc04be3's rename of the staged
# directory broke all five silently (bead beads-eio.3.101).
set(PSX_PRELOADED_MODS "${CMAKE_CURRENT_SOURCE_DIR}/mods/preloaded")
if(NOT IS_DIRECTORY "${PSX_PRELOADED_MODS}")
    set(PSX_PRELOADED_MODS "NONE")
endif()

psxrecomp_add_game_runtime(psx-runtime
    PRELOADED_MODS_DIR "${PSX_PRELOADED_MODS}"
    ENABLE_SETUP_WIZARD



    WINDOW_TITLE "Final Fantasy Tactics Recompiled"
    DEFAULT_GAME_CONFIG_PATH "game.toml"
    MAX_PLAYERS 1


    GEN_MARKER "generated/SCUS_942.21_dispatch.c"
    GEN_FULL_GLOB "generated/SCUS_942.21_full_*.c"
    CODEGEN_SETUP_SOURCES "${CMAKE_CURRENT_SOURCE_DIR}/codegen_setup.c"
)

target_sources(psx-runtime PRIVATE src/fft_widescreen.c src/fft_crt.c)

# Stage runtime configs next to the exe for direct build/ launches. Only copy
# files that exist — never fail POST_BUILD when game_options.toml is absent.
foreach(_PSX_RUNTIME_CONFIG game.toml game_options.toml gamecontrollerdb.txt)
    if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/${_PSX_RUNTIME_CONFIG}")
        add_custom_command(TARGET psx-runtime POST_BUILD
            COMMAND ${CMAKE_COMMAND} -E copy_if_different
                "${CMAKE_CURRENT_SOURCE_DIR}/${_PSX_RUNTIME_CONFIG}"
                "$<TARGET_FILE_DIR:psx-runtime>/${_PSX_RUNTIME_CONFIG}"
            COMMENT "Staging ${_PSX_RUNTIME_CONFIG}"
            VERBATIM)
    endif()
endforeach()

# Install the initial keyboard layout without replacing a player's rebindings.
if(NOT EXISTS "${CMAKE_CURRENT_BINARY_DIR}/keybinds.ini")
    configure_file(keybinds.ini keybinds.ini COPYONLY)
endif()

# Mirror the runtime data staged beside libmain.so (game configs, OpenBIOS,
# the mod catalog, icons) into the directory Gradle packages as APK assets.
# The launcher activity installs it into the app data directory, which the
# runtime uses as its anchor (psx_android.c). Every ABI stages identical
# files, so concurrent per-ABI builds merge into the same tree safely.
if(ANDROID AND FFT_ANDROID_RUNTIME_DIR)
    set(_fft_rt "${FFT_ANDROID_RUNTIME_DIR}")
    set(_fft_from "$<TARGET_FILE_DIR:psx-runtime>")
    add_custom_command(TARGET psx-runtime POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E make_directory "${_fft_rt}/mods"
        COMMAND ${CMAKE_COMMAND} -E copy_directory "${_fft_from}/bios" "${_fft_rt}/bios"
        COMMAND ${CMAKE_COMMAND} -E copy_directory "${_fft_from}/mods/bundled" "${_fft_rt}/mods/bundled"
        COMMAND ${CMAKE_COMMAND} -E copy_directory "${_fft_from}/assets" "${_fft_rt}/assets"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
            "${CMAKE_CURRENT_SOURCE_DIR}/game.toml"
            "${CMAKE_CURRENT_SOURCE_DIR}/game_options.toml"
            "${CMAKE_CURRENT_SOURCE_DIR}/gamecontrollerdb.txt"
            "${CMAKE_CURRENT_SOURCE_DIR}/keybinds.ini"
            "${CMAKE_CURRENT_SOURCE_DIR}/VERSION"
            "${_fft_rt}/"
        COMMENT "Staging Android runtime assets in ${_fft_rt}"
        VERBATIM)
endif()
