# PokeDaisy on macOS

The Mac build is the desktop host (`linux/main.c`, the SDL2 libretro frontend that the Linux, Windows and Switch builds
share) packed as `PokeDaisy.app`, with the same cores beside it. It is not the iOS app: Apple Silicon Macs run iPad apps
only from the App Store or TestFlight, and Kotlin/Native (the iOS app's shared code) has no Mac Catalyst target.

The user's calls (2026-12-15): ad hoc signing for now, with notarization ready for a Developer ID; a desktop 3DS shared by
every desktop host, tried on the Mac first; public from the next beta; one universal app (Apple Silicon + Intel).

## What already worked before any change (2026-12-15, an M4 Pro, macOS 26)

- The host, the GB core (mGBA), the armGBA core and the DS core (the app's melonDS engine, `linux/ds-core`) all build with
  the Linux CMake files (`-DCMAKE_POLICY_VERSION_MINIMUM=3.5`).
- Headless runs from real saves reach the field with the HUD and minimap: FireRed rev 1 (Route 20), Crystal rev 1
  (Route 29), Platinum rev 1 (Twinleaf Town).
- armGBA fails to load any ROM on Apple Silicon: its recompiler asks for a read-write-execute page
  (`third_party/armgba/src/cpu/jit.c`), which macOS refuses on arm64 without `MAP_JIT`. Built with `ARMGBA_JIT=OFF`
  it plays: its interpreter takes 1-2 ms of a frame on the M4.

## Phase 1: GBA, Game Boy and DS (the first beta)

| Piece | Work |
|---|---|
| Host | `__APPLE__` paths in `linux/main.c`: cores are `.dylib`, read from the bundle's `Contents/Frameworks` (else beside the binary, else `POCKET_CORE_DIR`); DATA in `~/Library/Application Support/PokeDaisy` when run from the bundle (a dev build keeps `.`); its own executable path (`_NSGetExecutablePath`, no `/proc`); a 1280x720 window like Windows, the cursor shown; Retina (`SDL_WINDOW_ALLOW_HIGHDPI`, mouse points scaled to pixels); the file dialog through `osascript`; `macos` in bug reports and the title. |
| armGBA | `ARMGBA_JIT=OFF` on Apple builds (both CPUs). A `MAP_JIT` recompiler (`pthread_jit_write_protect_np` around code writes) is a later speed-up, not needed. |
| DS core | melonDS's JIT on Apple Silicon: check it's really on (melonDS upstream handles `MAP_JIT`), else the interpreter. Platinum, HeartGold / SoulSilver, Black / White / Black 2 from real saves. |
| SDL2 | Homebrew's `sdl2` is now `sdl2-compat` over SDL3, arm64 only. The app carries its own SDL2 (2.32.x from source, universal, a dylib in `Contents/Frameworks`), its licence in the licences page. |
| Universal | Each CPU is configured and built apart (`CMAKE_OSX_ARCHITECTURES` one at a time: melonDS and armGBA pick their CPU code at configure time), then joined with `lipo`. Minimum macOS 11. |
| Bundle | `macos/package.sh`: build both CPUs, `lipo`, `PokeDaisy.app` (Info.plist, the flower as `.icns` from `linux/icon.png`, licences), ad hoc `codesign`, `ditto` zip `PokeDaisy-macos.zip`. With `~/.config/pokedaisy/macos/notary.env` present (a Developer ID and a notarytool profile) it signs with the hardened runtime and the JIT entitlement and notarizes instead. |
| Tests | `macos/test_games.py`: real games from the ROM folder with copies of their saves, headless, through the packed app's own binary and cores (skips quietly without ROMs). CTest's host tests run on the Mac build too. |
| CI and release | A `macos` job on the Mac runner (tags and `ci/*`), `stage_files.sh` stages the zip, the site's download card (`downloads.js`, a drawing of our own), README's install section, the manual's `macos.md` (install, the right-click > Open step, where DATA is). |

## Phase 2: 3DS on the desktop hosts (Mac first)

The Android app runs 3DS games through its own JNI front end (`n3ds/src/main/cpp/pk_n3ds_jni.cpp`) and draws their
companion in Kotlin (`Gen6Reader` and co.): neither reaches the desktop host. Azahar has its own libretro core
(`third_party/azahar/src/citra_libretro`), which the host can load like any core. On macOS Azahar has no OpenGL
renderer (its CMake turns it off on Apple), so the core draws in **software** (works on every host as it is) or through
**Vulkan** (MoltenVK on the Mac, which needs the host to give libretro cores a Vulkan context).

1. Build Azahar's libretro core with our patch and the key blob forced off (`third_party/patches/apply_azahar_patch.cmake`,
   `scripts/check_azahar_patch.py`): `pokedaisy_3ds_libretro.dylib`. Decrypted carts only, as in the app.
2. The host lists `.3ds` / `.cci` / `.cxi` / `.app` in its game list and starts them on that core, with the software
   renderer: measure the frame rate on the M4 on X / Y and Omega Ruby.
3. Vulkan for libretro cores in the host (`RETRO_HW_CONTEXT_VULKAN`, `retro_hw_render_interface_vulkan`), MoltenVK
   bundled on the Mac: full speed and resolution. Linux and Windows get the same path with their own Vulkan.
4. The companion: the C companion (`3ds/core`) reads Gen 3 data only. A 3DS companion means porting `Gen6Reader`'s
   reads (party, bag, battle) to C over the core's memory (`RETRO_ENVIRONMENT_GET_MEMORY_MAPS` or a PokeDaisy env call).

Phase 2 ships behind `POCKET_N3DS` (off) until step 3 runs a game at full speed.

## Not in scope

- The Android app's own features the desktop host lacks (its QoL helpers): that is the "feature parity" request, shared
  with Linux and Windows, and goes there.
- Wii / GameCube (Dolphin) on the Mac: its libretro core draws with OpenGL, which the Mac caps at 4.1.
- The Mac App Store (sandboxing, no JIT, no loading cores from beside the app).
