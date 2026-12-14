# Susanoo PC backend (Android): PC fan games on a libretro core

Status: **opt-in, behind a build property, not in any release.** Everything it needs exists: Susanoo builds the core for both
Android ABIs (`crates/susanoo-libretro`, Susanoo's `docs/libretro.md`), and the app side is written, host-checked and run on
`emulator-5554` (see "Evidence and tests" and "What was run where"). Save states (the WASM guest's, SAVE STATE / LOAD STATE)
arrived with Susanoo `1af5be5`; **the player no longer has them**: the companion's STATES tab of a PC game is that game's own
SAVES (its save files, SAVE through its own routine, LOAD by a restore and a new process), and no screen or QUICK MENU tile
reaches a state any more (2026-12-13). The original emulator checks used `a02d406`; the integration draft uses the pin below and
has been tested on an ARM64 AYN Thor with Infinite Fusion. **The mkxp-z backend is removed (2026-12-09, the user's call):
Susanoo is the only RPG Maker backend, so a game this one refuses is not played (there is no fallback).** Desktop (Linux and
Windows) RPG Maker launch is unavailable until a Susanoo desktop host exists. Mentions of mkxp-z below are comparisons with, or
history of, the removed host (`docs/specs/pc-fan-games.md`, marked historical).

Susanoo (`~/Projects/android/susanoo`, GPL-3.0-or-later) is an RPG Maker XP / VX / VX Ace player. Its Android side is the
libretro core `libsusanoo_libretro.so` (`crates/susanoo-libretro`), which PokeDaisy loads from a folder it is given at build
time (below); this document covers the host side and the contract between them.

## What a build needs

- **Opt-in, never a dependency.** `-Ppokedaisy.susanooCore=<dir>` (or `pokedaisy.susanooCore` in `local.properties`) names a
  folder outside the repo, for example `~/susanoo-core`, laid out as:

  ```
  <dir>/arm64-v8a/libsusanoo_libretro.so   required
  <dir>/x86_64/libsusanoo_libretro.so      optional (the emulator)
  <dir>/LICENSE                            required: the core's licence, listed in Settings > LICENSES
  ```

  `app/build.gradle.kts` copies the `.so` files of the build's ABIs into the build's native libraries (`susanooCorePack`) and
  sets `BuildConfig.FEATURE_SUSANOO`. Without the property nothing is copied, no artifact is read and the flag is off: a
  default build never needs the core. armeabi-v7a never takes it.
- The Gradle script reads a path only. Nothing in PokeDaisy's build depends on the Susanoo project's sources or its build
  (no circular dependency), and no submodule or gitlink is added for it. A submodule, if the owner wants one later, is
  a separate decision.
- The core must link only against system libraries and `libc++_shared.so` (which the app already packages). Anything else
  has to be put in the APK by the owner, which this document does not cover.

## Integration draft: current core pin

Build [Susanoo `a12c8b4522811249e20017dfd1168c6a9e6b7555`](https://github.com/urioTV/susanoo/commit/a12c8b4522811249e20017dfd1168c6a9e6b7555)
as a whole; no individual build-script checkout or local source patches are needed. This revision defaults to native CRuby,
keeps the Font color wrappers alive across GC and permits exactly `<game>/susanoo/saves` as a native in-game save home.
Do not substitute the historical WASM builds. In a clean Susanoo checkout at the pinned revision:

```sh
nix develop .#default --option builders '' -c bash -c '
  set -e
  ./runtime/ruby-host/build.sh all
  ABI=arm64-v8a ./runtime/ruby-android/build.sh all
  RUNTIME=native PROFILE=release ABIS=arm64-v8a ./crates/susanoo-libretro/build-android.sh
  cp LICENSE android/out/libretro/LICENSE
'
```

In PokeDaisy (with `SUSANOO_SRC` set to the absolute path of that checkout):

```sh
nix develop .#android --option builders '' -c android-gradle :app:assembleDev \
  -Ppokedaisy.susanooCore="$SUSANOO_SRC/android/out/libretro" \
  -Ppokedaisy.pcGames=true -Ppokedaisy.n3ds=false -Ppokedaisy.x86_64=false -Ppokedaisy.armv7=false
```

The default Android CI job does not supply `pokedaisy.susanooCore` and does not exercise the opt-in backend.
For x86_64, also build `ABI=x86_64` Ruby and the x86_64 core, and enable `pokedaisy.x86_64` in the APK build.

## Historical packaging and checks (`a02d406`)

PokeDaisy never builds the Susanoo core, and its default build never needs one; producing the artifact is Susanoo's own build,
and this is the route from a fresh clone of either repository (no submodule, nothing vendored):

1. **Pin the Susanoo commit.** Build from one commit, not from a working tree, and write it down with the release (the app
   stores a path only, so the commit is the record of what shipped). The pin this document's final states, preload and core
   checks were made against is **Susanoo `a02d406`** ("SANITY: measure the game folder itself, and check the guest's offline
   HTTP", the tip of `agent/susanoo-unify`, fast-forwarded into `agent/wasm-android-jni`); it sits on the earlier `1af5be5`
   pin ("Make the WASI guest the core's only game runtime", `laptop-handoff/main` of `~/Projects/Android/susanoo-wasm`), and
   the device runs before it used `dc5efe1` (the fixture run at PokeDaisy `5ef816753`). Susanoo's `main` moves, so check
   `git -C <checkout> rev-parse HEAD` of the tree the artifact came from. A commit is built from a copy of its own, never in
   another checkout's working tree:

   ```sh
   git clone --no-hardlinks ~/Projects/Android/susanoo /tmp/susanoo-core-build
   git -C /tmp/susanoo-core-build checkout a02d406
   ```

   The pin's **build script** is not the one in that commit: at `a02d406` `build-android.sh` still greps for the native
   CRuby's extension marker (`cgi/escape.so`), which a guest-only core does not carry, and refuses its own correct artifact.
   The guard is fixed in **Susanoo `5732d3c`** ("libretro core: check the guest it runs, not the CRuby it dropped", on
   `agent/wasm-android-jni`); the engine sources are untouched by it, so the pin is *runtime `a02d406`, build script
   `5732d3c`* and the library stays the one the checks below were made against (`System::VERSION` is still `2.4.2/a02d406`).
   Take that one file, nothing else, and check it:

   ```sh
   git -C /tmp/susanoo-core-build checkout 5732d3c -- crates/susanoo-libretro/build-android.sh
   sha256sum /tmp/susanoo-core-build/crates/susanoo-libretro/build-android.sh
   # 0143116062992c6222ab58005091b6c5151ebf7b60b55d904ca2637bd7bde13d
   ```

   Building the whole tree at `5732d3c` is equivalent for the engine, but it also rebuilds the guest, so both halves are
   stamped `2.4.2/5732d3c` and the library then differs from the one recorded below in exactly 14 bytes (two copies of that
   id string). Build from this one file when the recorded hashes must match.

2. **Build Ruby for each ABI first, then both ABIs of the core**, in Susanoo's checkout and inside its Nix shell (its
   `docs/libretro.md` has the details). At `1af5be5` the core linked the Ruby of its target ABI statically; at `a02d406` the
   guest-only core no longer links it (the linker drops the unreachable native engine), but `build-android.sh` still *requires*
   the Ruby to be built already, because the engine crate compiles against it: it stops with
   `no Ruby for <abi>: run 'ABI=<abi> runtime/ruby-android/build.sh all'` when `runtime/ruby-android/install/<abi>` is missing:

   ```sh
   nix develop .#default --option builders '' -c bash -c '
     ./runtime/ruby-host/build.sh all                      # the host Ruby the core script drives (rbconfig wrapper)
     ABI=arm64-v8a ./runtime/ruby-android/build.sh all
     ABI=x86_64    ./runtime/ruby-android/build.sh all
     ./crates/susanoo-libretro/build-android.sh          # ABIS defaults to "x86_64 arm64-v8a"
   '
   # android/out/libretro/arm64-v8a/libsusanoo_libretro.so
   # android/out/libretro/x86_64/libsusanoo_libretro.so
   ```

   `build-android.sh` builds the game runtime itself too: `crates/susanoo-guest/build-guest.sh` fetches the pinned ruby.wasm
   3.4 tarball, wasi-sdk 22, CRuby's source and zlib (URLs and SHA-256s in that script), links the engine into one
   `susanoo.wasm`, Asyncify-instruments it with Binaryen's `wasm-opt` and precompiles an AOT module per Android triple with the
   host `run_guest` example. The first build therefore needs the network, and a shell without `wasm-opt` / `cc` re-enters
   `crates/susanoo-guest/toolchain`'s own Nix flake by itself. The artifact is self-contained: the guest, the Ruby standard
   library and the engine are inside `libsusanoo_libretro.so`.

   A build with one ABI only asks for only that ABI's Ruby first (`ABI=… runtime/ruby-android/build.sh all`, then
   `ABIS=… ./crates/susanoo-libretro/build-android.sh`); a rebuilt Ruby is picked up by rebuilding rb-sys, which the script does
   by noticing the new archive.

   The script refuses an artifact that links the native CRuby, that does not embed its ABI's WASI guest (the AOT module and
   the Ruby archive, byte for byte), that needs a non-system shared library, or that lost its extensions: the **five
   companion functions** (`susanoo_companion_protocol`, `_read`, `_submit`, `_request`,
   `_request_result`) and the **libretro extension functions** (`susanoo_libretro_api_version`, `_set_preload`, `_set_data_dir`),
   checked with `nm -D` in both Android libraries.

   **The build this document's last checks used** (2026-12-10, Susanoo `a02d406`, from a copy of the earlier build clone at
   `/tmp/susanoo-final-pin/build` so no other checkout was touched), inside `nix develop .#default --option builders ''`:

   ```sh
   runtime/ruby-host/build.sh all                  # host Ruby (the core script's rbconfig wrapper)
   ABI=x86_64    runtime/ruby-android/build.sh all
   ABI=arm64-v8a runtime/ruby-android/build.sh all
   ABIS="x86_64 arm64-v8a" ./crates/susanoo-libretro/build-android.sh
   # android/out/libretro/<abi>/libsusanoo_libretro.so, then, beside it in a folder the build reads:
   #   x86_64/libsusanoo_libretro.so      188,855,264 B  sha256 4d0b7634…efe791a0
   #   arm64-v8a/libsusanoo_libretro.so   174,499,888 B  sha256 2150282c…4405361c
   ```

   At `a02d406` the game runs only in the WASI guest, so the linker no longer pulls the native CRuby into the core: the
   libraries carry no `rb_*` symbols, no statically linked Ruby extension marker, and need no `libz`. `5732d3c`'s guard
   checks exactly that and the guest's presence (the two checks `build-apk.sh` makes on the release APK), so the pin needs
   no local patch. A rebuild of the pinned tree with that committed script, in a staging of its own presented at the same
   build path, produced the two libraries above **byte for byte** (188,855,264 / 174,499,888 B, the same SHA-256s), so the
   emulator run recorded below applies to them unchanged; the runs, logs and ELF comparison are in
   `~/.local/state/android-handoff/desktop-pokedaisy-final-pin-libretro-guard/`. The artifact's bytes do record the build
   path (`SUSANOO_GUEST_AOT_PATH`/`…_STDLIB_PATH`) and the commit its build script ran under, which is why the pin records
   both.

   Both exports 24 `retro_*` entry points and the nine extension / companion symbols (`susanoo_libretro_api_version`,
   `_set_preload`, `_set_data_dir`, `_state_load_limit`, `susanoo_companion_protocol`, `_read`, `_submit`, `_request`,
   `_request_result`) and needs only Android's own libraries (`libandroid, libdl, libaaudio, liblog, libm, libc`; the
   native-Ruby build also needed `libz`, this guest-only one does not).
3. **Stage what the build reads** in a folder outside PokeDaisy's tree (what "What a build needs" describes), adding the licence
   text the APK lists:

   ```sh
   mkdir -p "$HOME/susanoo-core/arm64-v8a" "$HOME/susanoo-core/x86_64"
   cp android/out/libretro/arm64-v8a/libsusanoo_libretro.so "$HOME/susanoo-core/arm64-v8a/"
   cp android/out/libretro/x86_64/libsusanoo_libretro.so   "$HOME/susanoo-core/x86_64/"   # optional: the emulator
   cp LICENSE "$HOME/susanoo-core/LICENSE"
   ```
4. **Build PokeDaisy with it** (the PC games are behind their own flag, and the emulator's ABI behind another):

   ```sh
   ./gradlew assembleDebug "-Ppokedaisy.susanooCore=$HOME/susanoo-core" \
       -Ppokedaisy.pcGames=true -Ppokedaisy.x86_64=true
   ```

   The path is quoted with `$HOME`, not `~`: a tilde after the embedded `=` isn't expanded by the shell.

   Without `pokedaisy.susanooCore` the build is unchanged: no artifact is read, `FEATURE_SUSANOO` is off and the library takes
   no PC game is played. The property can live in `local.properties` instead (`pokedaisy.susanooCore=...`).

**No mkxp-z pack any more.** `NativePacks.PC_CORE` and `scripts/build_pc_core.sh` are removed (2026-12-09): a default build has no
PC game backend at all, and the Susanoo core is the one that runs.

## The core's contract (libretro)

The core exports the standard libretro entry points that `pk_susanoo.c` resolves (missing one = the game doesn't start):
`retro_api_version` (returns `RETRO_API_VERSION`, 1), `retro_get_system_info`, `retro_init`, `retro_deinit`, `retro_reset`,
`retro_run`, `retro_load_game`, `retro_unload_game`, `retro_get_system_av_info`, `retro_set_environment`,
`retro_set_video_refresh`, `retro_set_audio_sample`, `retro_set_audio_sample_batch`, `retro_set_input_poll`,
`retro_set_input_state`, `retro_get_region`, `retro_cheat_reset`, `retro_cheat_set`, `retro_serialize_size`,
`retro_serialize`, `retro_unserialize`. (`retro_serialize_size` must exist; the host never uses its answer.)

Behaviour the host relies on:

- **Game:** `retro_load_game` gets `info.path` = the game's `Game.ini` path, `data` NULL (`need_fullpath`). The core reads the
  game folder beside it. The game folder is read-only to the core.
- **Pictures:** software only. `RETRO_ENVIRONMENT_SET_PIXEL_FORMAT` must ask for `RETRO_PIXEL_FORMAT_XRGB8888`; the host
  refuses any other format and refuses `SET_HW_RENDER`. The video callback's pitch is honoured. A NULL frame is a dupe.
- **Sound:** interleaved int16 stereo, at the rate in `retro_get_system_av_info` (the host sizes its ring for a second).
- **Pad:** `retro_set_input_state` with `RETRO_DEVICE_JOYPAD` reads the held buttons: `RETRO_DEVICE_ID_JOYPAD_MASK` gives all
  16 bits, the others one each (B=0 ... R3=15, libretro's numbering). The host sends the RetroPad as it is; the PC GAME
  BUTTONS keyboard mapping (mkxp-z's) is not applied. The core maps the RetroPad to RGSS's buttons itself.
- **Directories:** `RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY` = `pc/susanoo/system`, `RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY` =
  `susanoo/saves/` **inside the game's folder** (see Saves), so a game's saves travel with it. The core writes its saves
  there and nowhere else; only a game folder that refuses the write (a read-only card, no permission) gets
  `pc/susanoo/saves/<game key>` instead, and the player is told which. Everything else of the engine's stays in the app's
  storage: a game folder holds the saves and their config, nothing else of the host's.
- **Environment:** the host answers GET_LOG_INTERFACE, GET_CAN_DUPE, GET_AUDIO_VIDEO_ENABLE, GET_INPUT_BITMASKS,
  GET_LANGUAGE (English), GET_TARGET_REFRESH_RATE, GET_VARIABLE (no options: the core's defaults), SHUTDOWN (ends the game:
  the host returns false from `susanoo_run`), and accepts the option, geometry and message calls. Anything else is refused.
- **Save states: the WASM guest's snapshot, one at a time.** `retro_serialize_size` answers the exact length of the frame
  waiting to be saved (0 when no frame can be: a game holding a file open at its frame boundary, a frame mid-transition),
  `retro_serialize` writes that blob and `retro_unserialize` takes it back, both only when asked and always on the thread that
  runs frames; the host never takes one on its own. Nothing asks any more (see "SAVE STATE / LOAD STATE"): a state is a copy of
  the emulated memory, and a PC game's saves are its own files. The blob is compressed, so its
  length changes frame to frame: the optional `susanoo_libretro_state_load_limit` gives the most the core takes back, the
  state file's own header gives the length to allocate, and `SUSANOO_STATE_MAX` (1 GiB, since a large Essentials game's state
  is about 760 MB) caps both. The mkxp-z backend's `pc/states/` files are never read or written by this backend.
- **Single use:** the host accepts one game per process (`susanoo_open` refuses a second one, even after a failed core).
  The Ruby VM inside a core is single use, so the process ends with its game (below).

## Runtime rules (`SusanooBackend.refusal`)

Used only when all hold: the flag is on (`FEATURE_SUSANOO`, or the marker file `features/susanoo` in the app's storage, as the
other flags do), Android 9 (API 28) or newer, the primary ABI is arm64-v8a or x86_64, and the core can be found (below).
A refused game is not played (`LibraryActivity.playPc` only branches on the refusal; there is no mkxp-z path to fall back to).

### Where the core is found (`SusanooBackend.locate`)

PokeDaisy packages its native libraries uncompressed and unextracted (no `extractNativeLibs`, no `useLegacyPackaging`: it
would extract about 160 MB at install), so on a real install `ApplicationInfo.nativeLibraryDir` can be empty: the loader takes
`lib/<abi>/*.so` straight from the APK. An earlier version of this backend looked only in `nativeLibraryDir`, so it reported
the core as not packaged and every PC game fell back to mkxp-z. The core is now found in this order:

1. **The app's own copy**, `filesDir/pc/susanoo/<abi>/libsusanoo_libretro.so`: internal storage, beside (not over) PcGames'
   mkxp-z core copy in `filesDir/pc/`, which this does not touch. It is used when its size matches the APK entry's (an
   uncompressed entry's size is the file's).
2. **Extracted once from the APK**: the entry `lib/<abi>/libsusanoo_libretro.so` of the base APK, or of the split that
   carries it (`splitSourceDirs`, base first), is copied into that folder in one step (a temporary file, checked size, rename)
   and the copy is used. A game started again finds the copy and copies nothing. Should the entry be absent from the base APK
   and present in a split, the split is used; a build with no entry anywhere counts as not packaged, and an old copy left by a
   previous install is not used.
3. **The library inside the APK**, `<apk>!/lib/<abi>/libsusanoo_libretro.so` (the loader's own form, API 23+): only when the
   copy could not be made (a full disk, an odd `filesDir`).
4. **Nothing**: `SusanooBackend.Refusal.NOT_PACKAGED`: the game is not played.

The path from any of these goes to the existing `susanoo_open` (`dlopen`), unchanged. Extraction happens only when a Susanoo
game starts, never at install or launch, and no global packaging setting changes. The decision is in
`SusanooBackend.locate`, pure enough to test with plain folders and real zip files
(`SusanooCoreDiscoveryTest`): a copy once, kept while its size matches, replaced when the entry's size changes, a split used
when only it has the entry, and the APK-internal path when copying fails.

## Process and lifecycle

- `SusanooGameActivity` is declared with `android:process=":susanoo"`: the core runs in the app's own process of that name.
  It is not exported. Its configChanges keep a rotation from recreating it.
- The app's `Application` runs in that process too. `PokeDaisyApp.onCreate` does only the drawing wiring there (fonts,
  pictures, animated pictures, the language from Prefs, read-only); the logs, bug reports, the open count, the look and the
  flags are the main process's alone (they write shared files).
- Start: `LibraryActivity.playPc` calls `SusanooProcess.launch`, which waits (up to 5 s, on a thread of its own) until no
  `:susanoo` process from an earlier game is running. The decision comes after the wait, under `SusanooLaunchGate`'s lock: several
  requests may all see the old process gone and exactly one starts. After a start, a new one waits out a 10 s window (the new
  process may not be listed yet) unless a poll has seen the game's process alive since. A request from a finishing activity
  starts nothing.
- Restart: the companion's RESTART GAME closes the game and starts `SusanooRelaunchActivity` (in the main process), which
  starts the game through the same gate once the old process is gone, then finishes. The new game is a new core in a new
  process; the core is single use per process, so this is the only way to restart.
- Run: the GL thread (GLSurfaceView, GLES 3) opens the core on its first surface, then calls `SusanooCore.frame` per refresh
  (the core's frame rate, at most two frames a refresh). The picture is XRGB8888 converted to RGBA, drawn with the mkxp-z
  host's sharp fit (`pk_pc_fit.h`). Audio goes to an AudioTrack from `SusanooCore.audio`.
- Pause: the GL view pauses, the pad is released, the audio pauses. Nothing is saved on pause (no states); Android may
  kill the process meanwhile, and the next start is a new game from its boot.
- Close: BACK held (600 ms) or the core's own SHUTDOWN. The GL thread runs `SusanooCore.stop` (unload, deinit, dlclose),
  then the activity finishes and `onDestroy` ends the process (`Process.killProcess`), so the next game starts clean.
- Refusals and a failed start show a notice in the activity; BACK leaves it.

## The preload (the companion's Ruby)

- **Stage.** `SusanooPreload.stage` copies the app's preload (`assets/pc_preload/pokedaisy_companion.rb`, built from
  `linux/pc_games`, which carries the channel itself) into app-private storage, `files/susanoo/preload/pokedaisy_companion.rb`. It is
  written to a temporary file and moved over the old copy in one step; it is refused unless it is a channel preload, not empty,
  and at most 256 KiB. Nothing outside that folder is written, and a game's folder is never named to the core.
- **Hand-over.** `susanoo_open` resolves the core's optional `susanoo_libretro_api_version` and
  `susanoo_libretro_set_preload` after loading it (`susanoo_libretro_set_data_dir` the same way, see "The engine's data
  directory"). With version 1 and a setter, the staged path is handed over before
  `retro_load_game` (`pk_susanoo.c`'s `handPreload`). The path is bounded (1 KiB). The core copies it and reads the file at load.
- **Game only.** When the hand-over doesn't happen, the game still opens and plays, with no companion, and the status says why
  (`susanoo_preload_status`: not requested, handed, no setter, bad version, path too long). The activity logs the gap
  (`SusanooPreload.gap`) and says it: the preload isn't in the build, the core has no companion, or the core has no channel.
- A hand-over with a file the core can't read is the core's warning: the game still runs without its companion, and the host
  reports the hand-over as done (the core doesn't say whether the file was read).

## The engine's data directory

On the libretro path nothing told the engine where its data root was, so it wrote into the game's folder: a real device
showed `<game>/susanoo/cache/paths/<hash>.paths` (its path cache). The core offers an optional
`susanoo_libretro_set_data_dir(const char *path)` beside `susanoo_libretro_api_version()`, and the host resolves and calls it
exactly like the preload's setter (`pk_susanoo.c`'s `handDataDir`), before `retro_load_game`:

- **The folder is the app's own `filesDir`** (`context.filesDir.absolutePath`, internal storage). The save folder the core is
  given is its sibling tree: `susanoo/saves` in the game's folder (or `pc/susanoo/saves/<key>` when that folder can't be
  written), the system folder `pc/susanoo/system`, and the app's copy of the core
  `filesDir/pc/susanoo/<abi>/`. Nothing named here is a game's folder, and the game's folder stays read-only to the engine.
- **Optional, with a notice.** A core without the setter still loads the game and plays; the host logs a one-line notice
  ("this core exports no data directory setter: its files may be written under the game's folder") and the activity logs the
  status, so the case is visible in logcat (`pokedaisy/susanoo`). The statuses are `SUSANOO_DATA_DIR_*` (`susanoo_data_dir_status`):
  not requested, handed, no setter, other extension version, path too long.
- **Nothing else changes**: the same extension version gate (1) as the preload, the same bounded path (1 KiB), the same
  optional `dlsym`; a core without any of the extension's symbols plays exactly as before.

## The save folders

All under `<external files>/pc/susanoo/`, apart from the mkxp-z backend's `pc/saves/` and `pc/states/`:

- `saves/<key>/`: the core's save directory for a game. `<key>` is `s-` and 16 hex digits of SHA-256 over the game's
  identity: the canonical path of its Game.ini (`SusanooSaves.key`). It carries no title, so two folders with the same
  `Title=` are two games, a retitled game keeps its saves, and symlinks or `..` to one folder are one game. A game moved to
  another folder gets a new key; its old saves stay where they are (not read by the new key).
- `backups/<key>/<yyyyMMdd-HHmmss>/`: before each start, a copy of `saves/<key>` when it differs from the newest copy;
  the newest 10 are kept. A failed backup keeps the game closed (`SusanooSaves.backup`), as the mkxp-z backend does.
- `system/`: GET_SYSTEM_DIRECTORY.
- Folders from the earlier title-keyed layout (`saves/<Title>`, never shipped) are never read, changed or removed.

Migration seam (`SusanooSaves.migrationPlan` / `migrate`): copies a mkxp-z save folder into an empty Susanoo folder, never
over a save, reading the source only. The source is found by `SusanooSaves.legacySaves`: the exact `Title=` as one plain path
segment directly under `pc/saves/mkxp-z/Saves` (no separator, `.`, `..`, padding or case folding; a symlink out is refused). **It is not called.** Whether a Susanoo core reads the
mkxp-z saves (Essentials writes RGSS Marshal files, the same format) is unverified; turn it on only after that is checked
with the real core on a copy of a real save.

## SAVES (the game's own saves: the list, SAVE, LOAD and restart)

The save feature of a Susanoo game is the game's own saves, kept on the host (`SusanooGameSaves`, `SusanooSavesHost`,
`SusanooSaveList`, `SaveFiles`): the file the game writes and reads through its own menus, never a snapshot of the emulated
memory. The STATES tab of a PC game is that list (its label reads SAVES; the tab id stays `STATES`, so every other game's own
tab and the player's tab bar are untouched), and the same choices are in the running game's SETTINGS (the HOME page's line
above CLOSE GAME) and in the library's PC game menu.

- **The list.** The tab draws, newest first: the game's own save files at the top of its save folder
  (`susanoo/saves/` in the game's folder, or `pc/susanoo/saves/s-<key>/` when that folder can't be written: its slots, such
  as `File A.rxdata`), the game's own backups of them (the name its engine gives
  them, `Backup000.rxdata`), and the host's backups (`pc/susanoo/backups/s-<key>/<stamp>/`, each one restorable whole). **Only
  the save files' extensions are offered** (RGSS's Marshal dumps: `.rxdata`, `.rvdata`, `.rvdata2`): a game keeps other things
  in the same folder (Infinite Fusion copies `keybindings.mkxp1` into its data directory), and those are not slots. The whole
  folder still counts for the backups and the fingerprint (`gameFiles`). The game's own subfolders are its data, not slots. A
  single-slot restore leaves them alone; the host's pre-restore backup and a full backup restore keep them whole (a full
  restore makes the saves equal to the backup, the subfolder included, and removes only what its pre-restore backup kept). The
  list is read on the IO thread, never on the UI or GL thread: once on the way in, again as soon as the game says something
  changed (a save or a load, its `revision`), and every few seconds for a save the game made by itself. A read in flight is
  never cut short by the next reason to read. The running game's SETTINGS picker still offers only the host's backups.
- **From the Android library.** The PC game's SAVES picker lists live files with their write dates and sizes above the
  whole-folder backups. Selecting a live file passes only its basename to the launch; it does not restore or swap any
  files. A backup still requires confirmation and is restored before launch. PLAY and a backup launch try the newest
  valid game-declared slot by the game's recorded save time (file time if absent); START AT TITLE opens normally. The
  staged preload consumes the choice once at `Scene_Intro#main`. For the supported MultiSaves title flow (Infinite Fusion),
  it selects the exact slot in the game's own Continue branch, including its post-load initialization. A missing or
  unreadable selected slot or a game without the supported title flow opens normally. The game's own startup messages and
  confirmations still appear. This is separate from the field-only request 12.
- **SAVE is the game's own routine, and the file decides.** SAVE (and SETTINGS' SAVE NOW) sends the companion channel's request
  1 ([SAVE NOW](#save-now)), which the preload runs inside a frame of the game's loop, on the game's own thread; nothing is
  written by the host and nothing is called from it. The host reads the save folder once before the request and once after it,
  both off the UI thread (each file's write time, size and a CRC32 of its bytes, so a save that writes as many bytes as before
  within the file system's timestamp resolution is still seen), and the verdict is the file: the save file that changed is the
  one saved. `Game.save` may return something other than `true` while it really saved, and a save can outlast the core's
  ten-second answer (EXPIRED), so the game's word alone isn't enough: a changed file with an EXPIRED answer reads SAVED, and an
  OK with no changed file is a failure (`SusanooSaveList.written`). The file that was already there and isn't one of the game's
  own backups wins (the slot the player was playing).
- **When SAVE is greyed out, and why.** The preload publishes, in the channel's snapshot, the reason its own field gate gives
  (`field_block`, the same function behind `field_free?`, so the disabled button and the game's answer can never disagree): a
  battle, a menu, a message, a running event (one `busy`), off the map, or no save routine at all. A battle is named before
  "off the map": Essentials v20 keeps `Scene_Map` up through a battle, but an older engine swaps `$scene` for its battle scene,
  and "GO TO THE MAP" would be the wrong reason there. The tab names it under the button (CAN'T SAVE IN A BATTLE / ... A MENU
  IS OPEN / ... A MESSAGE IS SHOWING / GO TO THE MAP TO SAVE / NOT NOW: TRY AGAIN / THIS GAME CAN'T SAVE), and a refusal the
  game gives anyway is said in the same words. The block is plain values (`blocked`, `how`, `file`, and the `load` block), no
  I/O and no arrays, published with the snapshot; an older preload sends none, and then the SAVE stays offered and the request
  is the one that answers. While a save or a load is in progress, both are disabled: a half-written save must not be swapped
  under a load.
- **LOAD is the game's own load for the files it names.** The snapshot's `load` block says what the game can load: the save
  files its own load screen offers, by name and in its order (`SaveData.each_slot` + `SaveData.get_full_path`, which is
  MultiSaves' `Auto 1`, `Auto 2`, `File A` .. `File H`; an engine with one file gives `SaveData::FILE_PATH`), whether `Game.load`
  takes the data (`api`), and - only when it can be told without reading the saves - the file its Continue would read (a game
  with one file; a slots plugin picks the newest by the saves' own times, which isn't guessed).
  A row whose file the game names is `SLOT`: **LOAD sends request 12 with the slot's index, and the game loads exactly those
  bytes through its own `Game.load`** - no file is written by the host, and the current saves stay as they are (they are copied
  into the host's backups first, because the game's own load runs the save's conversions and those rewrite the file it reads).
  This is the engine's own title-path load, verified against Infinite Fusion's scripts: `SaveData.read_from_file` + `valid?`,
  `SaveData.mark_values_as_unloaded` (what `Scene_Map#update` does on its way back to the title, since `Game.load` only replaces
  values that aren't loaded), and `Game.load(save_data)`, which sets `$scene = Scene_Map.new`. It cannot run inside the map
  scene's own `Graphics.update`, so the preload hands it to a scene of its own (`LoadScene`): `$scene` changes there and then,
  the map scene disposes itself, and only the loader's `main` runs the load - the answer comes from it, after the load, so the
  host knows it came out (or that it raised, which leaves the game on its own way back to the title, `$scene = nil`).
- **RESTART is for a whole-folder backup.** A host backup is the save folder made equal to it, backed up first, and then the
  game starts again in a new process (`SusanooRelaunchActivity`): its own Continue reads the newest save in it. That is the
  promise the tab makes ("the game closes and starts again, and its own Continue picks up from these saves"), and nothing else
  is promised for a file the game can't load.
- **The game's own backups are not loadable.** `Backup000.rxdata` and the like are the game's conversion backups. It never
  loads them itself, and nothing here renames one over a slot to make it loadable: the row is listed (and read) with "THE GAME
  WON'T LOAD THIS FILE" where the button would be. The same for any file the game doesn't name and that isn't its Continue's
  own single file - a file it doesn't load is never offered as a continue of bytes that were never selected. A game with one
  save file and no load API gets `RESTART` on that exact file instead: its Continue reads it.
- **Restoring a backup.** The current saves are backed up first, under the start's own stamp scheme (nothing new is made
  when they already match the newest backup, and the notes and logs name that backup, not a new one). A chosen backup then
  makes the game's saves equal to it: its files are copied in, and the game saves it doesn't have are removed, only after their
  bytes are checked to be kept in the backup just made (or the one that already held them). Copies go through temporaries
  moved into place together. A name outside the save folder, a link out of it, or a failed backup refuses
  the restore, and the game doesn't start. Nothing is written into a game's folder; the source is only read.
- **How a RESTART starts.** From the running game: the game closes, `SusanooRelaunchActivity` (in the main process) waits for
  the old process to end, restores (through `SusanooProcess.launch`'s `prepare` step, once the old process is gone), and starts
  the game in a new process, which loads the save through its own Continue. From the library: the same launch, without the
  close.
- **The game's own file name is a hint.** The snapshot also names the file the engine publishes (`SaveData::FILE_PATH`'s base
  name), and the tab says `SAVES TO <file>` under the button; a game whose plugin saves into slots of its own (Infinite Fusion's
  File A..H, Auto 1 / Auto 2) may write others, which is why the CURRENT tag and the SAVED verdict come from the before / after
  read, never from that name. Nothing here guesses a game's slot API: there is no per-slot SAVE, only the game's own routine.
- **Engine files are not saves.** The save folder holds the game's saves and one file the host writes at every start,
  `susanoo-libretro.json` (the engine configuration: the data directory, vsync, reset), plus anything named `susanoo-` (the
  engine's own). Those are never listed, never backed up, never restored over and never removed (`SusanooGameSaves.isGameSave`).
  The engine's other files (settings, the path cache, save identities) are in the separate data directory, not here.
- **The game's automatic save is kept, behind the same gate.** The preload saves with the game's own routine every ~4800
  frames (`auto_save`), through whichever routine the game has (`Game.save` or `pbSave`), and only where `field_block` is nil:
  never in a battle, a menu, a message or a scene of the game's, which is exactly where the SAVE request would refuse. The
  tab's list shows the file it wrote (`SAVES` itself is the player's, and both stay ordinary saves the game reads back through
  its own Continue).
- **A save outside the list's rule still counts.** The verdict looks at the listed save files first; when none of them changed,
  it looks at every file the game has in the folder (any extension, any depth, the game's own `backups/` folders left out). A
  plugin writing its own file still saved, and its SAVE mustn't read as a failure.
- **One restore at a time.** A relaunch can be asked for twice (the game's activity closing starts one, and a second
  request is not the player's): two restores copying the same temporaries into place made each other fail (`COPY_FAILED`
  on the emulator) and the chosen backup was not restored. `SusanooSavesHost.restorer` holds one lock per save folder, so a
  concurrent second call runs after the first, finds the folder equal to the backup and copies nothing. The move into
  place is atomic where the file system can do it and a plain replace where it cannot (`ATOMIC_MOVE` raised on the
  emulator's FUSE volume), so a restore no longer fails on the move alone.
- **A restore runs once per relaunch, even if the relaunch is re-created.** The emulator showed a *second* restore 19 ms
  after the first from the same process: closing a landscape game turned the display back to portrait, Android re-created
  `SusanooRelaunchActivity` (it had no `configChanges`), and the new instance restored again. That attempt was refused
  `BACKUP_FAILED` because its backup's stamp folder already existed, and its `.<stamp>.tmp` was left behind. The activity
  now keeps a rotation from re-creating it (`configChanges`) and carries `restored` in its instance state, so a re-creation
  still never restores twice. `SusanooSaves.backupOutcome` also gives a stamp that is already taken a `-2`, `-3` suffix
  (the caller gets the real folder name) instead of failing, and removes its temporary when it does fail: two backups can
  legitimately want the same second (a restore's own backup and the restarted game's start backup).
- **A RESTART's relaunch finishes the job.** `SusanooRelaunchActivity` runs in the app's own task (`taskAffinity=""`), because the game's task ends with the game's activity. The launch that follows a restore waits for the old game's process, restores, then starts the game; the old process can take longer to shut its CRuby down than one launch waits, and a launch that still sees it starts nothing, so the relaunch asks again (up to four attempts, six seconds apart) and starts from the application's own context when its own activity is already gone. The restore itself runs once, however many attempts it takes. Verified on emulator-5554: RESTART restored the chosen backup (`restore: 16 file(s) ... kept under backup …`), the game closed, a new process started and the game booted again.

## FAST FORWARD

The QUICK MENU's FF tile is a toggle at the speed SETTINGS > FF SPEED names (rounded to whole game frames per step, 1–5;
unlimited is 5). The game runs that many frames inside each host step (`susanoo_libretro_fast`; the core holds Ruby's
collector off for the batch), and **the host keeps stepping at the game's own rate**: the picture comes at 40 a second as
at 1×, and every step's sound is one game frame of real time, so the music keeps playing at its own pitch while the world
moves faster. FF off sends `susanoo_fast(1)` — before, it only reset the host's rate and left the core batching, so the game
kept running fast with FF off — and the sound was dropped while FF ran (`!fastForwardOn` around the write).

The sound follows the clock, not the steps (`topUpAudio` in `pk_susanoo_jni.c`): a step mixes one game frame of sound, so
steps that fall behind (a heavy batch, the wide map on a handheld) left the device short and the music stuttered. What the
time since the last refresh wants beyond what the steps gave is mixed on top through the core's
`susanoo_libretro_audio_more`, the refresh drains the whole ring (it used to read 4096 samples and leave the rest), and the
`AudioTrack` holds ~250 ms. A batched step runs once a refresh, never as a catch-up pair. Measured on the AYN Thor walking
in Vermillion: at 1× 40 steps a second and no underrun, wide or not; FF 3× 90–97 game frames a second (52–94 wide) with
~25 ms of underrun in 12 s; after FF 40 a second again and no underrun.

**The game's own speed-up (`REQUEST_SPEEDUP`, 10) is implemented but off by default** (`Prefs.ffGameSpeedup`). On a game with
Marin's "Better Fast-forward Mode" (Infinite Fusion: `SPEEDUP_STAGES = [1, 2, 3]`) it sets the plugin's `$GameSpeed` and its
TOGGLE mode for as long as FF runs on the map, so the game runs three game frames per drawn frame and the picture keeps its
40 frames a second: a step costs about 20 ms against 12.9 ms and covers three game frames. It is not shipped on because **a
skipped `Graphics.update` corrupts the WASI guest's heap**: repeated wild battles at stage 2 or 3 trap in about a third of
2000-frame runs (`memory fault … out of bounds` in `dlmalloc`, `bitmap_host`, `rb_io_s_open`), and the map at stage 3 traps
within ~2000 frames too, while the same runs at stage 1 never do. The corruption is the engine's to fix (its per-frame
bookkeeping expects one `Graphics.update` per game loop iteration); until then FF stays on the host's pacing, which never
skips a frame. `request REQUEST 10 arg=3: OK` was confirmed on an AYN Thor, and the same hold of RIGHT covered about three
times the ground — the mechanism works, its engine support does not yet.

### EXPAND

`ASPECT > EXPAND` makes the picture the screen's aspect (`wideAspectOrNull`: the window's real size, 4:3 to 21:9) at the
game's own height, so it fills the whole screen. It is the mkxp-z host's EXPAND preload (`pokedaisy_wide.rb`, removed with
that host) brought into the companion preload as `PokeDaisyWide`:

- `Graphics.resize_screen(w, h)` is wrapped: the engine gets `w + 2m`, and `Graphics.width` keeps answering `w`, so every
  layout stays the game's. Viewports, and sprites and windows without one, are moved right by `m`: menus, text, battles and
  the title sit in the middle (black beside them, as before).
- The map alone is opened: `Spriteset_Map`'s viewports (Infinite Fusion keeps them in class variables) get the whole width
  with their contents moved by `m`, and the `TilemapRenderer` is made for the whole width and run with the camera `m`
  further left.
- The aspect comes from `/data/pokedaisy-wide.txt` (the app writes it before the game starts, so it boots wide) or from
  `REQUEST_EXPAND` (11, the aspect × 1000; 0 = off) while it runs; a change there makes the map's renderer and spritesets
  again at the new width. The preload's text is the same with EXPAND on or off, so a state's identity doesn't change.

The previous version only called `Graphics.resize_screen(856, 480)`: the game then drew everything at 856x480 laid out for
640x480 — the map's viewports stayed 640 wide (black around it, characters only), and the touch layout took the picture's
856:480 aspect, shorter than the screen.

### Starting faster

A state's identity hashes every file in the game's folder (Infinite Fusion: 5.6 GB on an SD card): that was ~20 of the ~24 s
between the tap and the first picture on the Thor. The core now remembers it (`Artifact::identity_cached`, the data root's
`.susanoo-identity`) under a key of the same inputs with each file's name, size and modification time instead of its bytes;
the identity itself is unchanged, so states keep loading, and a changed file misses the key and is hashed again. Measured on
the Thor: `boot: guest 25139 ms` the first time, `3269 ms` after.

### A state's thumbnail

A save also writes `slot<N>.png` beside the slot's generations: the core's picture at the moment of the save (`SusanooCore.pictureSize`/`picturePixels`, the frame the frontend was handed, not a screenshot of the view), scaled to 240 pixels wide and written by the app's own encoder. The STATES screen reads it through `StateSlots.Slot.thumbPath` and keys the card on the state's and the thumbnail's write times; deleting a slot deletes its thumbnail.

## SAVE STATE / LOAD STATE (the guest's snapshot; the core's capability, not offered)

**No screen and no QUICK MENU tile reaches a state any more** (`SusanooCapabilities.SAVE_STATES` is false, 2026-12-13): a state
is a copy of the emulated memory, saved and loaded behind the game's own save system, and the companion's STATES tab of a PC
game is the game's own SAVES instead (above). What stays is the core capability the code was built around - `SusanooStates`,
`pk_susanoo_state_file.c`, `SusanooCore.stateSave` / `stateLoad` and their tests - which a future native core with a real
serializer would want; nothing in the UI reaches it.

A Susanoo game can snapshot the running frame and come back to it (`SusanooStates`, `pk_susanoo_state_file.c`; the core's
side is its own, `docs/libretro.md`'s "Save states"). State operations run on the GL thread between two frames, the only place
the core's serializer may run:

- **A state is a pair plus a commit point**, in `pc/susanoo/states/s-<key>/`: `slot<N>.<gen>.state` (the core's opaque,
  compressed blob), `slot<N>.<gen>.txt` (the sidecar: the saves' fingerprint, the blob's SHA-256, the slot and the
  generation) and `slot<N>.cur` (`<gen>`), the only file renamed into place, so a crash leaves the previous complete pair as
  the current one and a blob edited after the fact fails its sidecar's hash. `<key>` is the game's identity, the same one its
  save folder has, so two games never share states and a retitled game keeps them.
- **Ten slots** (0–9), as they were in the STATES tab this replaces. Susanoo does not offer undo or thumbnails here. The saves guard the load: the sidecar records the game saves' fingerprint at the moment of the save, and LOAD only restores a state whose fingerprint is
  the saves the game has now. A state never brings older progress back over newer saves; the message says so ("NO STATE THAT
  MATCHES THESE SAVES").
- **Any length is accepted**, not the core's current `retro_serialize_size`: a compressed blob is a different size every
  frame. The load reads the length from the file's header, checks it against the core's `susanoo_libretro_state_load_limit`
  (optional; the host falls back to the current size), allocates exactly that, and calls `retro_unserialize`. The ceiling is
  `SUSANOO_STATE_MAX`, 1 GiB.
- **The frame hook is the preload's.** `linux/pc_games/pokedaisy_companion.rb` hooks the game's frame with
  `Graphics.__susanoo_after_update` when the core offers it (an aliased `Graphics.update` leaked machine stack on the WASM
  core); the hook is what lets a state be taken at a frame boundary.
- The host's own `pc/states/` (the removed mkxp-z backend's files) is never read or written, and nothing resumes from a state
  on launch: a state is only what the player asks for.

## SAVE NOW

The player asks the game to save through its own routine, from SETTINGS' SAVE NOW row and from the SAVES tab's SAVE button
(the same `saveGame`). Host: `SusanooCore.companionRequest(SAVE)` (the core's `susanoo_companion_request`, status 0 accepted,
-40 busy, -42 no game), then the answer polled from a thread of its own (`susanoo_companion_request_result`: pending 1,
answered 0 with the code, -41 unknown), every 100 ms, for up to twelve seconds (a load gets thirty). The core answers EXPIRED
itself after ten seconds to a request the game never took, and the host's own wait is no answer either: both read
`Outcome.EXPIRED`, which is kept apart from the game's own NOT NOW (`Outcome.NOT_NOW`). **The verdict, though, is the save
file's** (see "SAVES"): the folder is read before the request and after it. A changed file is SAVED when the answer was OK, or
FAILED after the routine had written, or EXPIRED - the game took the save and is still at it. The game's own refusal is
different: nothing ran there, so a changed file is its automatic save and the tab says the refusal (`SusanooSaveNow.saveVerdict`).
An answer with no changed file is `THE SAVE FAILED`. The feature is hidden where the core doesn't export the two symbols
(resolved on their own, not with the channel's three).

Preload (`linux/pc_games/pokedaisy_companion.rb`, channel mode only), with the core's Ruby names as the core agent defined them:
each tick, `SusanooCompanionChannel.take_request` (no arguments; only when the channel answers to `take_request`) returns nil or
`[id, request, arg]` (integers; `request` 1 is SAVE) and marks the request taken. A SAVE is answered at once with
`SusanooCompanionChannel.answer_request(id, code)` (it returns true or false; the preload ignores the result): 0 (OK) when the game
saved (`Game.save` in Essentials v20 and up, `pbSave` before it; `true` = saved), -3 (FAILED) when it said no or raised, -2
(UNSUPPORTED) when this game has no save routine or the request is another kind, -1 (NOT_NOW) when the player isn't on the field
(nothing is held for later). The core answers -4 (EXPIRED) itself after a timeout. A malformed take (not a three-element Array) is
ignored, never raised.

**A refused request says why, in one line.** Each refusal the preload's field gate gives logs `companion: a request was
refused: <battle|menu|message|busy|scene>` (the same word the SAVES tab shows), so a device log names the gate that said
no without a debugger; the host's own line carries the answer (`save: NOT_NOW (raw -1), written no file`).

**A slots plugin's own answer.** Infinite Fusion's MultiSaves overrides `Game.save` to write the slot the player chose
(`$Trainer.save_slot`) and answers `false` while a new game has not chosen one - the game's own pause menu asks for a slot
there, which a request cannot do. A game with that shape also has its own `Game.auto_save`, which picks a slot (the first
free auto slot, else the oldest), so a SAVE the game refuses is retried through it and answers OK when it wrote
(`PokeDaisyCompanion.game_save`), which is what the periodic automatic save uses too. The file decides the verdict as always,
so the tab names the file it actually wrote (`Auto 1.rxdata`), and the game's own Continue reads it. A game whose
`Game.auto_save` also refuses (or has none) keeps its own `false` and the tab says `THE SAVE FAILED`.

**A game folder the host keeps read-only.** Infinite Fusion downloads its settings, credits and custom-dex files into
its own folder (`Data/Scripts/DownloadedSettings.rb` and the like) and opens the target before it checks anything, so a
read-only game folder (`/game` in the WASI guest, or a folder the player cannot write) raised `Errno::EACCES`, which the
game does not rescue: the run ended at its load screen (`HttpCalls.rb`). The preload wraps that one write path
(`PokeDaisyCompanion.hook_fusion_readonly_downloads`): the download itself still happens, and only `EACCES`/`EPERM`/`EROFS`
from the write become the `nil` the game already reads as "not downloaded". Nothing else is skipped, the folder is not made
writable and no other networking changes. `scripts/check_fusion_readonly_downloads.rb` pins it (a writable folder writes,
a refused one answers nil with the download kept, another `Errno` still raises, and the game's two-String signature is
kept).

## Field actions (HEAL, PC, FLY, FLASH, REPEL, BIKE, ROD)

Every field action uses the same request transport as SAVE NOW, with the core's codes (`SusanooFieldRequests`): HEAL 2, PC 3,
FLY 4, FLASH 5, REPEL 6, BIKE 7, ROD 8. The host sends the code and the argument (`repel` names the kind the menu picked; the
rest take 0), polls the answer on a thread of its own (the shared poller), and tells the player: HEAL's success is the shared
"Your POKéMON are fully healed."; the others are silent on success (the game's own screen or message shows it); NOT NOW,
CAN'T FROM HERE and FAILED have their own notices. The tiles exist only where the core exports the request symbols
(`SusanooFieldActions.ByRequests`); without them nothing is offered (`SusanooFieldActions.Unsupported`); an action the game
answers -2 for stops being offered for the rest of the session.

PC opens the game's own screen, so the companion's window and the QUICK MENU close first, and input goes to the game.

Every action is answered before it runs its game routine: the checks (on the field? the routine there? the item, the Pokémon, the
map?) change nothing, and only an answer of OK is followed by the game's own screen or message. So the host never waits on a
scene it opened. Blocks that open a screen (PC, FLY, ROD) run it after the answer, and its own updates re-enter the tick, which
returns at once (the guard in `PokeDaisyCompanion.tick`), so a queued request isn't taken inside the screen.

| Request | Code | Checked first (answers -1 when it can't here, -2 when the game lacks it) |
|---|---|---|
| SAVE | 1 | on the field; `Game.save` (v20 and up) or `pbSave` |
| HEAL | 2 | on the field; `$player.heal_party`, `$Trainer.heal_party`, `pbHealAll` |
| PC | 3 | on the field; `pbPokeCenterPC` or `pbTrainerPC` |
| FLY | 4 | a party Pokémon with FLY, `pbFly` and a destination picker (`pbBetterRegionMap`), `pbCanUseHiddenMove?` |
| FLASH | 5 | a party Pokémon with FLASH, `pbUseHiddenMove`, `pbCanUseHiddenMove?` (the game's darkness and badge checks) |
| REPEL | 6 | on the field, `pbRepel`, a repel in the bag, none active |
| BIKE | 7 | `pbMountBike`/`pbDismountBike`, the bike in the bag, `pbCanUseBike?` |
| ROD | 8 | `pbFishing`, a rod in the bag, facing water (`can_fish`) |
| WILD | 9 | not used by the host (see the table above) |

Answers: 0 OK, -1 NOT_NOW (not here: off the field, a message up, a menu, the map forbids it, one already active), -2 UNSUPPORTED
(the game has no routine or item for it), -3 FAILED (it raised), -4 EXPIRED (the core, if the game never took it). An action the
game answers -2 for stops being offered for the rest of the session (as the mkxp-z host simply doesn't offer what its core can't
do), and the player is told. Every request logs one line with its name and a neutral outcome (`request FLY: OK`,
`request REPEL: NOT_NOW`, ...).

**Field HUD and messages.** `field_free?` now also counts the game's own message displays: the preload prepends a counter to
`pbMessageDisplay` / `pbMessageDisplayNoSound` (the routines `pbMessage` and `pbConfirmMessage` go through; their windows don't set
`$game_temp.message_window_showing`), and treats `$game_temp.message_text` as a message too. The field, and so the HUD over it,
pauses while text is up and comes back after it. The mkxp-z host reads the same flag from the same preload, so it benefits too.
`scripts/check_field_actions_taker.rb` checks FLY, FLASH, REPEL, BIKE and ROD (33 cases); the message counter is checked by a
small stub script (`/tmp` only, not committed).

Not checked on any engine: which of these routines a given Essentials version has, and what each action looks like in
Infinite Fusion beyond HEAL and PC (checked on the AVD). The routines named are Infinite Fusion's, read from its scripts, with the
usual Essentials fallbacks in the code.

## Quick menu checks (symbols, `repel`, `dark`)

The QUICK MENU is the shared one, and its `quickBlocked` judges tiles from the snapshot: a party move's id (`FLY_MOVE` 19,
`FLASH_MOVE` 148), bag item ids (`GBA_REPEL_KINDS` 86 / 83 / 84, `KeyItems.BIKES` 360 / 259 / 272, `KeyItems.RODS` 264 / 263 / 262),
the repel's steps left (`repelSteps`) and whether the map is dark (`dark`). A PC game's snapshot carries names only, so on its own
every field tile read "No one in your party knows FLY" / "No REPEL in your bag".

Two additions make those checks work for PC games (and leave the GBA / DS readers alone):

- **The preload names its rows** (`linux/pc_games/pokedaisy_companion.rb`, channel mode only: the mailbox's bytes stay as they
  were): every move gets `"sym":"FLY"` and every bag item `"sym":"REPEL"` / `"BICYCLE"` / `"SUPERROD"` — the engine's own id as a
  word, from `GameData::Move` / `GameData::Item` (`get(id).id`), in each of the three engines' encoders. The snapshot also carries
  the field state the menu reads: `"repel"` (`$PokemonGlobal.repel`) and, where the game can tell, `"dark"` (the game's own map
  flag: `$game_map.dark`, the darkness sprite, or the map metadata's dark map; absent when it can't be told).
- **The reader maps them** (`PcGameIds`, `PcCompanion`): `FLY` → 19, `FLASH` → 148, `REPEL` / `SUPERREPEL` / `MAXREPEL` → 86 / 83 /
  84, `BICYCLE` / `MACHBIKE` / `ACROBIKE` (and `RACEBIKE`) → 360 / 259 / 272, `OLDROD` / `GOODROD` / `SUPERROD` → 262 / 263 / 264.
  A row whose symbol isn't one of those keeps its place id. `repel` and `dark` become `PcCompanion.repelSteps` / `darkHere`, and the
  Susanoo host's `QuickActions` passes them to the menu.
- **A snapshot with no symbols** (an older preload, or the mkxp-z host's own path): `PcGameIds.named(json)` is false, the reader sets
  `SnapshotView.gameIdsKnown = false`, and `quickBlocked` leaves the move and item checks open — the game answers (-2 unsupported,
  -1 not now) and the host then hides the tile for the session. Nothing about a GBA / DS snapshot changes: it is always `true`, as
  its ids are the game's.

The snapshot also carries `"bike"` (`$PokemonGlobal.bicycle`), so the BIKE tile reads GET OFF while the player rides (`QuickActions.riding`).

**The shared menu's callbacks, one by one** (`QuickActions`, wired in `SusanooGameActivity`): `offered` and `run` (the tiles),
`repelSteps` and `flashDark` (the snapshot's `repel` / `dark`), `riding` (the snapshot's `bike`), `turbo` (TURBO A's latch) — all answered.
`repel(itemId)` is the menu's own call for REPEL (its list, or the only kind in the bag): wired as above. Left at their defaults, deliberately:
`flyTo` (FLY opens the game's own map, so no destination list of ours), `flying` and `wildEncounters` (FLIGHT and WILD are not offered), and the
battle panel's `menuCursor`, `lastBall` / `throwBall` and `undoTurns` (the game's own battle menu is driven by typed picks; the panel doesn't throw
balls or undo turns for a PC game).

A change to the snapshot's channel keys (`sym`, `repel`, `dark`, `bike`) changes Susanoo's fixture snapshots
(`tests/companion/pokedaisy/fixtures/*.json`), so they are regenerated there with `UPDATE=1 ./run.sh` against this preload (they
already carry them); the legacy mailbox stays byte-identical (checked).

## Input

`RetroPadKeys.bitFor` maps keys and controller buttons to RetroPad bits (the numbers are PcCore's = libretro's). The
on-screen controls send the same bits. The QUICK MENU (L3: the tiles the game's requests answer), ZOOM (R3, on the field),
FAST FORWARD runs the game's own speed-up when it has one (see "FAST FORWARD" below); TURBO A and the COMPANION window are part
of this backend; PC GAME BUTTONS is not, by design: the RetroPad goes to
the core as it is and the core maps it to RGSS itself.

## The companion channel (PokeDaisy side)

Status: the channel is PokeDaisy's own, in `linux/pc_games/pokedaisy_companion.rb` (the preload Susanoo's
`tests/companion/pokedaisy/run.sh` now checks; its `pokedaisy-channel.patch` is history, for a pre-channel preload). The ABI is
Susanoo's (`crates/susanoo-app/include/susanoo_companion.h`, protocol 1: snapshots, picks and the three original C functions
unchanged; the requests added), the host layouts are checked against that header, and the core exports it from both Android
libraries. End to end on `emulator-5554`: the fixture's battles and picks, and Infinite Fusion's party, battle panel, SAVE NOW,
HEAL and PC (see "What was run where").

The companion reads what the game's preload publishes (the same JSON the mkxp-z mailbox carries, parsed by the shared
`PcCompanion`) and sends its picks back as typed values. Only the transport changes; the extractor, the parser, the model,
`CompanionScreen`, `PcCompanionWindow`, `FieldHud` and the battle screens are the shared ones.

Layers:

- **Native** (`pk_susanoo.c`, `pk_susanoo_jni.c`): after the core loads, the host resolves its optional
  `susanoo_companion_protocol`, `_read` and `_submit` (all three or none). Calls take a read lock that closing the core takes
  for writing, so no call reaches an unloaded core. Layouts in `pk_susanoo.h` follow the final header: snapshot
  `{seq, token, battle_id, len, battler, has_battle, menu}` (48 bytes on 64-bit), pick `{kind, index, battler, menu, battle_id,
  token}` (32 bytes). Static asserts in `pk_susanoo.c` pin the offsets; `native-capture/susanoo_host/run.sh` with
  `SUSANOO_INCLUDE=<dir of susanoo_companion.h>` compares every layout and constant with the authoritative header. A 32-bit
  build has no companion. The header is not vendored (default builds don't need it).
- **Feed** (`SusanooFeed`): one read per poll, newer than the last sequence kept; the JSON and its header come from the same
  read. A too-small buffer is grown once to the size asked for (at most 256 KiB, the core's bound).
- **Panel** (`SusanooPanel`): the header of the snapshot the screen presents, set on the UI thread together with the
  snapshot's view. A pick is built from that context, never from the newest read, so it names what the player saw.
- **Picks** (`SusanooBattleInput`): the `BattleInput` buttons become picks: ACTION (0..3), FIGHT (move 0..3), SWITCH (party
  slot from the personality), BACK. Nothing is sent without a battle in the shown snapshot. Accepted picks are busy for 600 ms,
  as the mkxp-z input is. The core's refusal codes are kept in `lastResult`; a refusal is not retried.
- **A move tapped in the overlay's list is two picks.** The shared `BattleButtons` move list is the host's: a tap calls
  `BattleInput.selectMove` while the GAME is still at its command menu (the list opened locally, no pick yet). The channel
  accepts a `fight` pick only in the game's own fight menu, so `selectMove` at `MENU_COMMAND` sends `action 0` (FIGHT) on the
  command menu's incarnation and remembers the move; when the feed presents the game's fight menu (a new incarnation, same
  battle) `SusanooPanel.onPresented` hands it to `SusanooBattleInput.onPresented`, which sends the `fight` pick with THAT
  context. A move that no fight menu answers within 5 s is dropped, and a fight menu of another battle is ignored. Before this,
  a move went as one `fight` pick on the command menu's context, which the core refused (`-25`) with nothing logged, so the
  list stayed open and no pick reached the game (the AVD's finding). At a `MENU_FIGHT` context `selectMove` sends the `fight`
  pick at once (the game's own move menu).
- **Diagnosable**: every submit is logged (`Log.i`, tag `pokedaisy/susanoo`) with its kind, index, battler, menu, battle,
  token and the core's result, and every dropped call (no battle menu on screen, a menu that doesn't take it, the move
  pending too long) with why. On the device this reads as `pick kind=1 index=1 … -> 0`.
- **Screens** (`SusanooGameActivity`): a feed thread reads every 250 ms while the game is in front. The companion is the
  second screen's `CompanionScreen` or the one-screen `PcCompanionWindow` over the game; `FieldHud` shows over the picture
  while the player walks (`onField`), with the wild list (`hudWild`). Settings are `SusanooCapabilities.SETTINGS_ROWS`.
- **Battle buttons** (PokeDaisy's, never the core's): the shared `BattleButtons` composable is composed over the picture in the
  HUD layer, with the gate and parameters `PokeDaisyActivity` uses: `battleButtonsWanted(battleButtonsOn, singleScreen,
  portrait = false, snapshot) && rememberBattleButtonsRead(snapshot) && !windowOpen`, `core = ` the picture's rectangle,
  `avoid` the on-screen controls, `onWindow` = the HUD's panel flag (so BACK goes to the list and the game's keys wait),
  BATTLE HINTS and BATTLE STYLE from Prefs. So FIGHT / BAG / POKéMON / RUN stand beside the picture while the snapshot's
  `battleInputState` is `BATTLE_INPUT_ACTION_SELECT`, the move and party lists open from there, and each tap is a typed pick
  (`SusanooBattleInput`) naming the snapshot on screen. It is not drawn on two screens, over the companion's window, outside a
  battle, or before the battle's input was read; the game's own party / bag screens are states the shared component slides its
  buttons out for. The core draws game frames only: no core UI is shown, ported or reused. Taps on the overlay are its own
  (Compose hit-testing); the touch controls below keep the spots it doesn't cover.

Capabilities (`SusanooCapabilities` in `SusanooGameActivity.kt`; what isn't offered is not in the UI):

| Feature | Here | Why not / what it needs |
|---|---|---|
| Party, bag, map, guide, wild, summaries | yes, from the snapshot | needs the channel's snapshot (the preload) |
| Battle picks (fight, switch, bag action, back) | yes, typed | needs the channel and the core's `_submit` |
| HUD over the game, touch controls | yes | none |
| BATTLE BUTTONS (FIGHT / BAG / POKéMON / RUN, and the move / party lists) | yes: PokeDaisy's shared `BattleButtons` over the picture, one screen | the game's `battleInputState` from the snapshot; each tap is a typed pick |
| SETTINGS rows: theme, dark mode, tabs, HUD, touch, hints, battle style, click, language, help | yes | none |
| PC GAME BUTTONS (keys for mkxp-z's keyboard) | no, by design | the core maps the RetroPad to RGSS itself: a key remap here would be a second, conflicting mapping. The pads' buttons and the touch controls are the input |
| TURBO A (QUICK MENU) | yes, host-side | A held on the pad every frame, as PokeDaisy's latch |
| HEAL (QUICK MENU) | yes, where the core exports the game requests | `SUSANOO_COMPANION_REQUEST_HEAL` (2): `$player.heal_party`, else `$Trainer.heal_party`, else `pbHealAll`; success is PokeDaisy's "Your POKéMON are fully healed." |
| PC (QUICK MENU) | yes | `REQUEST_PC` (3): `pbPokeCenterPC`, else `pbTrainerPC`; the overlays step aside, and the answer comes before the screen opens |
| FLY (QUICK MENU) | yes, where the game has a fly and a destination picker | `REQUEST_FLY` (4): the game's own fly (a party Pokémon that knows FLY, then the game's region map picking the destination; Infinite Fusion's `pbBetterRegionMap`). The host passes argument 0: no destination UI is shared with the GBA games' map, the game picks |
| FLASH (QUICK MENU) | yes | `REQUEST_FLASH` (5): a party Pokémon that knows FLASH and the game's own hidden move (`pbUseHiddenMove`), so only on a map the game darkens |
| REPEL (QUICK MENU) | yes | `REQUEST_REPEL` (6): the game's `pbRepel`, used up as the item's own use does; not when one is already active. The shared menu asks for the kind it picked (`QuickActions.repel(itemId)`, its list when the bag has more than one), and that kind rides the request's argument (0 = the best in the bag, what an older host sent) |
| BIKE (QUICK MENU) | yes | `REQUEST_BIKE` (7): the game's `pbMountBike` / `pbDismountBike`, only with the bike in the bag and where the map allows cycling |
| ROD (QUICK MENU) | yes | `REQUEST_ROD` (8): the game's `pbFishing` with the best rod owned (Super, Good, Old), facing water as the rod's item use requires |
| FLIGHT (TAKE OFF) | no, by design | PokeDaisy's own free-flight overlay over a GBA game: it has no Essentials equivalent (the games fly through their own map) |
| WILD (QUICK MENU) | no, by design | PokeDaisy's WILD ENCOUNTERS is a GBA/DS encounter-rate toggle written into game memory; there is no safe, version-independent Essentials call for it (the mkxp-z PC host doesn't offer it either) |
| SOFT RESET | no, by design | a GBA/DS engine reset; the core has none (RESTART GAME covers restarting a PC game) |
| Emulator save states (SAVE / LOAD STATE) | **no**: no tile, no tab (`SusanooCapabilities.SAVE_STATES` false); the core's serializer stays as a capability (`SusanooStates`) | the WASM guest's snapshot, one pair per generation under `pc/susanoo/states/s-<key>/`; nothing in the player's way reaches it |
| SAVES: the game's save files and backups, SAVE, LOAD (the game's own load) and RESTART | yes: the companion's STATES tab (labelled SAVES); the game's SETTINGS and the library's PC game menu offer the host's backups | the game's own save files (`.rxdata` / `.rvdata` / `.rvdata2`), its own backups and the host's, under `susanoo/saves/` in the game's folder (or `pc/susanoo/saves/s-<key>/` when it can't be written) and the app's `pc/susanoo/backups/s-<key>/`; a file the game names is loaded by the game itself (request 12, its `Game.load`), a backup is restored and the game restarted; see "SAVES" |
| SAVE (the game saves through its own routine) | yes: the SAVES tab's SAVE and SETTINGS' SAVE NOW, greyed out with the game's own reason; hidden where the core exports no game requests | the core's `susanoo_companion_request` / `_request_result`, the preload's taker (see "SAVE NOW"), and the save file the verdict comes from |
| Resume on pause | no | never taken on the host's own initiative; the mkxp-z backend's resume stays its own |
| FF (speed-up) | yes: a QUICK MENU toggle at SETTINGS > FF SPEED | a game with its own speed-up stages (Infinite Fusion's Marin plugin: `SPEEDUP_STAGES`) runs them through `REQUEST_SPEEDUP`, so its world moves 3× while it still draws 40 frames a second; a game without them has the host run several frames a refresh (four per refresh unlimited). The sound is dropped meanwhile |
| ZOOM | yes: host-side, R3, on the field only | the zoom from `pk_pc_fit.h`, the companion's `onField` decides the field; every change is logged with the flags that decided it |
| EXPAND (the wide picture) | yes: SETTINGS > ASPECT > EXPAND | the preload's `PokeDaisyWide` (see "EXPAND" below): the picture as wide as the screen at the game's own height (852x480 on a 16:9 screen), the map opened to the whole width and everything else kept in the middle |
| RESTART GAME | yes: a new process | `SusanooRelaunchActivity`, once the old process is gone |
| QUICK MENU (the shared menu, on L3; BACK or L3 closes it) | yes: COMPANION (one screen), FF, TURBO, and the field actions HEAL, PC, FLY, FLASH, REPEL, BIKE, ROD | each tile is offered only when the game answers it; the menu isn't disabled because some are absent. No SAVE STATE / LOAD STATE tile: the saves are the game's own files (the companion's SAVES tab) |

What each action still needs, for the few that are not offered (nothing here is guessed):

- **FLIGHT** (TAKE OFF): PokeDaisy's own free-flight overlay over a GBA game. It has no Essentials equivalent: the games fly
  through their own region map, which FLY already uses.
- **WILD** (WILD ENCOUNTERS): a GBA / DS encounter-rate toggle written into game memory by the GBA / DS reader. Essentials has
  no safe, version-independent call for it (the mkxp-z PC host doesn't offer it either), so it is left out rather than
  half-done.
- **SOFT RESET**: a GBA / DS engine reset. The core has no soft reset; RESTART GAME (a new process) covers restarting a PC game.
- **TOUCH SCREEN**: DS and 3DS only.

**TURBO A** is built (host-side pad pulsing, no engine function), as is FF and ZOOM.

## Seams still open

1. **Migration** of an mkxp-z save folder into a Susanoo one (`SusanooSaves.migrate`): written and tested, not called - the game
   reads the saves the host puts in its folder, and the mkxp-z saves of the same game were never verified to be what a Susanoo
   build expects. The backups' restore is the SAVES list.
2. **Library entry.** `LibraryActivity.playPc` picks the backend; the PC games' cards and marker files are the same as before
   (`PcLibrary`, unchanged).
3. **Shared glue.** `PcGameActivity` and `SusanooGameActivity` repeat the companion's glue (back handling, the settings object, the
   HUD and window wiring). Extracting it is a refactor of the legacy activity; it is not done.

## Evidence and tests

- Host (desktop C, this repo): `native-capture/susanoo_host/run.sh` builds `pk_susanoo.c` and `fake_core.c` variants and runs
  the scenarios in separate processes: symbols, API version, folders, XRGB8888 / HW refusal, pad mask, pitch, dupes, audio,
  SHUTDOWN, single use, save folder, game folder untouched, no state taken while playing (the serializer only on a request),
  the states themselves (a blob round trip, refusals, a size that changes between frames, a blob over the host's ceiling, a
  failed serialize), the state file's wrapper (opaque bytes, damage refused, a failed save keeps the old state), unload before
  deinit; the companion
  pass-through and pick checks; the preload hand-over (handed before the load, none, no setter, bad version, too long: the
  game plays in each); the pure pacing and zoom maths. The fake core implements the expected ABIs as a test double, not the
  core's own code.
- The companion ABI: with `SUSANOO_INCLUDE` set, the run compares 41 layout and constant facts with the authoritative header;
  a deliberately swapped copy of the header is rejected.
- JVM (`app/src/test/kotlin/com/pokedaisy/app/Susanoo*Test.kt`, `RetroPadKeysTest.kt`): refusal rules, save keys and legacy
  lookup, backups, migration seam, the process wait, the launch gate (including a 64-way race), key mapping, the channel's
  decode, feed, presented-context pairing and picks (including FIGHT then a move, each naming its own menu incarnation, and
  the move at the command menu going as FIGHT + the move on the new incarnation against a fake channel that advances
  incarnations like the fixture), the
  preload staging and gap, the quick-menu rule (no state tiles), SAVES (listing, restore, refusals, the game folder untouched,
  and `SusanooSaveList`: only the RGSS extensions, the save file that changed as the verdict - including a plugin's own file
  outside the list's rule, and never a backup - the rows' groups, how each row can be loaded and a row's id), the snapshot's
  `save` and `load` blocks (`saveNow`), SAVE's and LOAD's verdicts (`saveVerdict` / `loadVerdict`, the game's refusal apart
  from no answer), the poll's own and a load's timeouts, SAVE NOW's answers, the field actions' codes, offers and REPEL kinds,
  the snapshot's symbols (`PcGameIds`) and the states
  (`SusanooStates`: the pair per generation, the commit rename, a sidecar naming another blob, newer saves, the fingerprint):
  181 tests. They pass in
  the real Gradle build (`./gradlew :app:testDebugUnitTest --tests 'Susanoo*' --tests 'PcGameIdsTest' --tests 'RetroPadKeysTest'`:
  181 of 181, BUILD SUCCESSFUL), which also compiles the app's Kotlin against the Android SDK; a local kotlinc harness with stubs
  ran them during development, before this checkout could build Gradle. The battle buttons' shared gate is `shared-ui`'s
  `BattleOverlayStateTest`; the lists' own opening is the shared composable's and needs a Compose test, not a JVM one.
- The preload's Ruby side, with stubs (plain Ruby, no game and no device): `scripts/check_save_now_taker.rb` (14),
  `scripts/check_field_requests_taker.rb` (20), `scripts/check_field_actions_taker.rb` (39: FLY, FLASH, REPEL and its arg, BIKE,
  ROD, each also answering before its screen opens), `scripts/check_snapshot_symbols.rb` (16: the symbols, `repel`, `dark`,
  `bike`), `scripts/check_saves_block.rb` (the reason words, the field's gate, the file name, the mailbox's bytes) and
  `scripts/check_saves_load.rb` (30: the slot list, the load block, the hand-over to the load scene, every refusal, a load that
  raises, the single-file engine, and the battle named before the map). The message counter is checked by a small stub script
  kept out of the repo.
- **Not yet on a device or with a real core**: the SAVES tab's own list, its SAVE and its LOAD, in particular the game-side load
  of request 12. Its pieces are checked against the engine's scripts (Infinite Fusion's under `/tmp` in the review) and by the
  stubs above; nothing here has run it in a real game.
- Susanoo's own checks of this preload pass in this checkout: `tests/companion/pokedaisy/run.sh` with
  `POKEDAISY_PRELOAD=linux/pc_games/pokedaisy_companion.rb` runs the channel and mailbox modes, the three variants through their
  real hooks and compares their fixtures (which Susanoo regenerated with the channel's keys: `sym`, `repel`, `dark`, `bike`), and
  the legacy mailbox is byte-identical (SHA-256 `8ef4093b…`, before and after every channel change).
- Cross-compile: NDK clang (API 28, arm64-v8a, x86_64, armeabi-v7a) for `pk_susanoo.c`, `pk_susanoo_jni.c` and `pk_pc.c`
  with `-Wall -Wextra -Werror`.

## What was run where

| Where | What ran |
|---|---|
| Host (this checkout) | `native-capture/susanoo_host/run.sh` (67 checks, the ABI compared with Susanoo's header through `SUSANOO_INCLUDE`: 67 passed, 0 failed), the four preload stub scripts (89), translations and the bindings check |
| Host, real Gradle build | `:app:testDebugUnitTest` filtered to `Susanoo*`, `PcGameIdsTest`, `RetroPadKeysTest`: 181 of 181, BUILD SUCCESSFUL (the app's Kotlin compiles there too) |
| `emulator-5554` (API 35, x86_64), APK `5ef816753` | the fixture game through the real core and preload: FLY to the fixture's destination (2, 4, 8), FLASH (the dark flag true → false), BIKE (mounted), ROD (SUPERROD, on water); an earlier run HEALed the fixture's party to 52/52 |
| `emulator-5554`, APK `93f28041f` | REPEL (100 steps, the bag's count 1 → 0) and BIKE reading GET OFF while riding; RESTART GAME in the companion's SETTINGS, confirmed, ended the `:susanoo` process (pid 13343 → 13693) and the fixture booted again (`PKFIX: BOOT`) |
| `emulator-5554`, Infinite Fusion | the companion's PARTY, the battle panel, SAVE NOW (the field saved and its file rewritten in `pc/susanoo/saves/`), its refusal during a message, a SAVES restore the game's own Continue picked up, HEAL (OK on the free field; the party was already full, so no HP change was observed), PC (the game's built-in screen opened), and the HUD hiding while a message was up |
| `emulator-5554` (API 35, x86_64), this integration: PokeDaisy `1f641fe9f` + `9b1b5d84c` / `a66afd44d`, Susanoo `1af5be5`, x86_64 core (145,016,184 B) | the fixture game imported from `pc/games/PokeDaisyFixture`: SAVE STATE on the free field (the block at game x 31.6), a held RIGHT moving it to x 223.6, LOAD STATE back to x 31.6 with the game running on (the yellow frame bar still animating, the block movable again). A second state came out at a different length (generation 2, 40,935,596 B, against generation 1's 41,112,220 B: a compressed state's size is not the same every frame) and a load of either was accepted at its own length. A load was refused (`state load slot 0: false`) once a file was added to the game's save folder, and accepted again once the folder matched the state's fingerprint. Core log: `core Susanoo 0.1.1 (libretro)`, `preload: handed to the core before the game loads`, `data dir: …/files`, `loaded … via WASM: 640x480 at 40 fps`; app log: `state save slot 0: true`, `state load slot 0: true` / `false`; the screen's own notices SAVED SLOT 0 / LOADED SLOT 0 |
| `emulator-5554` (API 35, x86_64), final pin: PokeDaisy `6467fa74d`, Susanoo `a02d406` (`agent/susanoo-unify`, merged into `agent/wasm-android-jni`), x86_64 core (188,855,264 B) | the fixture booted through the WASI guest with the preload (`preload: handed to the core before the game loads`, `loaded … via WASM: 640x480 at 40 fps`); SAVE STATE at about 3,920 fixture frames (`state save slot 0: true`, 40,918,875 B), a held RIGHT moved the block x 79.6 → 271.6, LOAD STATE back to 79.6 (`state load slot 0: true`); a file added to the save folder made the app refuse a load (`state load slot 0: false`, then `true` once removed); the fixture's own save (pad X) was written from the guest with `frames=5014`; an old `1af5be5` state (41,128,429 B, sidecar `saves=e492465a`) was refused by the new core (`WASM load state: invalid or incompatible WASM state`, `state load slot 0: false`) while the game kept running |
| `emulator-5554`, this build's arm64-v8a core (174,499,888 B) | built and its exports checked with the NDK's `llvm-nm -D` (24 `retro_*` and the nine extension / companion symbols, `llvm-readelf` needing only Android's own libraries); **not run**: the emulator is x86_64 |
| Host, the packaged APK | its `lib/x86_64` and `lib/arm64-v8a` `libsusanoo_libretro.so` carry the staged artifacts' SHA-256s (76b2554c… / a614aaef…), and `assets/pc_preload/pokedaisy_companion.rb` is the repo's `linux/pc_games/pokedaisy_companion.rb` byte for byte (sha256 a7df477a…), its `__susanoo_after_update` frame hook included |
| Host, the final APK | the same two entries with the final core's SHA-256s (x86_64 `4d0b7634…efe791a0`, 188,855,264 B stored; arm64-v8a `2150282c…4405361c`, 174,499,888 B stored), the same preload (`a7df477a…`), APK sha256 `ab93d10a…b2a04f` (427,230,211 B), and `BuildConfig.FEATURE_SUSANOO` / `FEATURE_PC_GAMES` both true |
| Susanoo's checkout | both Android libraries built (arm64-v8a and x86_64), five host exports checked in each with `nm -D`; the companion fixtures and variants |

Earlier builds' emulator runs also covered SAVE NOW, PC, the HUD and the battle panel; the rows above name what was recorded
per build. Nothing was run on a physical device. The arm64-v8a core is built and its exports checked, but only x86_64 has been run.

**States do not cross core builds.** A state's identity covers the embedded AOT image and Ruby archive, so a state taken with
`1af5be5` is refused by `a02d406` (the app passes it when the save folder matches, and the core answers `WASM load state:
invalid or incompatible WASM state`); take fresh states after replacing the core. The separate app-side guard (a sidecar's
`saves=` fingerprint) still refuses a state once the game's save folder changes, and is checked above.

After the mkxp-z removal (the Android host in `2c4f724ef`, the Linux slice in `1bcf0bfc2`, branch `susanoo-remove-mkxp-desktop`), the
lead verified on Android that the Susanoo core fixture boots, that a build without a core shows the no-core notice, and that both
Gradle builds pass. Those runs are the lead's and were not repeated in the removal slice; the Linux slice's own checks are in its
commit message and were headless only (no Gradle, no emulator, no desktop window).

## Open issues

- **No fallback (closed 2026-12-09).** The mkxp-z host, its core pack (`NativePacks.PC_CORE`) and `scripts/build_pc_core.sh` are
  removed; a build without a Susanoo core plays no PC game. Whether to host a desktop Susanoo build is a later decision.
- **RESTART is device-verified for the fixture only**, and the launch gate's edge cases (a second tap while the first waits, a
  finishing activity) are JVM tests; Infinite Fusion's own restart has not been tried.
- **REPEL's kind in the bag's list**: the fixture and Infinite Fusion both had one kind per bag in the runs above; the list with
  two or more kinds and the argument's 1 / 2 / 3 path are stub- and JVM-checked, not seen on a device.
- **The Kotlin side is compiled and tested by Gradle, not here**: this checkout has no Android SDK platform 34, NDK
  28.2.13676358 or submodules, so the lead's build is what compiles `SusanooGameActivity` and runs the filtered unit tests (above);
  a Kotlin syntax pass with a stub harness is all that is local.
- **Variant engines**: the symbols and the field routines are read from Infinite Fusion's scripts with the usual Essentials
  fallbacks; a v16 / v17 engine that names no symbols sends none, and the host then leaves those checks to the game.
- **Translations** of the new strings are drafts (CI checks that all eight languages exist; a native speaker should review them).
- No settings row or manual page: the backend is chosen by the build, not by the player. The manual and the NEW tags wait for the
  PC games flag to go.
