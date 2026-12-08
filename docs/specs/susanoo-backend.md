# Susanoo PC backend (Android): PC fan games on a libretro core

Status: **opt-in, behind a build property, not in any release.** The app side is written and tested in parts (see
"Evidence" below); the core it needs is not built yet. The mkxp-z backend (`PcGameActivity`, `pk_pc.c`,
docs/specs/pc-fan-games.md) stays the default and the fallback wherever this one refuses.

Susanoo (`~/Projects/android/susanoo`, GPL-3.0-or-later) is an RPG Maker XP / VX / VX Ace player. Its Android side needs a
libretro core, `libsusanoo_libretro.so`, that PokeDaisy loads. That core does not exist in the Susanoo checkout yet
(main at de1dd15 has no libretro target); this document is the contract it has to meet.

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
  `pc/susanoo/saves/<game key>` (see Saves). The core writes its saves there and nowhere else (Susanoo's rule: never into
  a game folder).
- **Environment:** the host answers GET_LOG_INTERFACE, GET_CAN_DUPE, GET_AUDIO_VIDEO_ENABLE, GET_INPUT_BITMASKS,
  GET_LANGUAGE (English), GET_TARGET_REFRESH_RATE, GET_VARIABLE (no options: the core's defaults), SHUTDOWN (ends the game:
  the host returns false from `susanoo_run`), and accepts the option, geometry and message calls. Anything else is refused.
- **Save states: none.** `retro_serialize_size` is ignored and the host reports 0, never calls `retro_serialize` /
  `retro_unserialize`. The mkxp-z backend's `pc/states/` files are never read or written by this backend.
- **Single use:** the host accepts one game per process (`susanoo_open` refuses a second one, even after a failed core).
  The Ruby VM inside a core is single use, so the process ends with its game (below).

## Runtime rules (`SusanooBackend.refusal`)

Used only when all hold: the flag is on (`FEATURE_SUSANOO`, or the marker file `features/susanoo` in the app's storage, as the
other flags do), Android 9 (API 28) or newer, the primary ABI is arm64-v8a or x86_64, and the core is in the app's native
library folder. Otherwise the library plays the game on the mkxp-z core as before: the mkxp-z path is the fallback and is
untouched (`LibraryActivity.playPc` only branches on the refusal).

## Process and lifecycle

- `SusanooGameActivity` is declared with `android:process=":susanoo"`: the core runs in the app's own process of that name.
  It is not exported. Its configChanges keep a rotation from recreating it.
- The app's `Application` runs in that process too. `PokeDaisyApp.onCreate` does only the drawing wiring there (fonts,
  pictures, animated pictures, the language from Prefs, read-only); the logs, bug reports, the open count, the look and the
  flags are the main process's alone (they write shared files).
- Start: `LibraryActivity.playPc` calls `SusanooProcess.launch`, which waits (up to 5 s, on a thread of its own) until no
  `:susanoo` process from an earlier game is running, then starts the activity. A second tap never shares the process.
- Run: the GL thread (GLSurfaceView, GLES 3) opens the core on its first surface, then calls `SusanooCore.frame` per refresh
  (the core's frame rate, at most two frames a refresh). The picture is XRGB8888 converted to RGBA, drawn with the mkxp-z
  host's sharp fit (`pk_pc_fit.h`). Audio goes to an AudioTrack from `SusanooCore.audio`.
- Pause: the GL view pauses, the pad is released, the audio pauses. Nothing is saved on pause (no states); Android may
  kill the process meanwhile, and the next start is a new game from its boot.
- Close: BACK held (600 ms) or the core's own SHUTDOWN. The GL thread runs `SusanooCore.stop` (unload, deinit, dlclose),
  then the activity finishes and `onDestroy` ends the process (`Process.killProcess`), so the next game starts clean.
- Refusals and a failed start show a notice in the activity; BACK leaves it.

## Saves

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

## Input

`RetroPadKeys.bitFor` maps keys and controller buttons to RetroPad bits (the numbers are PcCore's = libretro's). The
on-screen controls send the same bits. The app's PC GAME BUTTONS mapping, QUICK MENU, ZOOM and COMPANION actions are not
part of this backend yet.

## The companion channel (PokeDaisy side)

Status: the host and the Kotlin side are written and tested without a device; the core's channel is not built, the preload
opt-in is not wired, and the PokeDaisy preload patch is not applied. Nothing here is end-to-end yet.

The companion reads what the game's preload publishes (the same JSON the mkxp-z mailbox carries, parsed by the shared
`PcCompanion`) and sends its picks back as typed values. Only the transport changes; the extractor, the parser, the model,
`CompanionScreen`, `PcCompanionWindow`, `FieldHud` and the battle screens are the shared ones.

Layers:

- **Native** (`pk_susanoo.c`, `pk_susanoo_jni.c`): after the core loads, the host resolves its optional
  `susanoo_companion_protocol`, `_read` and `_submit` (all three or none). Calls take a read lock that closing the core takes
  for writing, so no call reaches an unloaded core. Layouts in `pk_susanoo.h` are the host's copy of the expected ABI:
  snapshot `{seq, token, battle_id, battler, has_battle, menu, len}`, pick `{kind, index, battler, menu, battle_id, token}`.
- **Feed** (`SusanooFeed`): one read per poll, newer than the last sequence kept; the JSON and its header come from the same
  read. A too-small buffer is grown once to the size asked for (at most 256 KiB, the core's bound).
- **Panel** (`SusanooPanel`): the header of the snapshot the screen presents, set on the UI thread together with the
  snapshot's view. A pick is built from that context, never from the newest read, so it names what the player saw.
- **Picks** (`SusanooBattleInput`): the `BattleInput` buttons become picks: ACTION (0..3), FIGHT (move 0..3), SWITCH (party
  slot from the personality), BACK. Nothing is sent without a battle in the shown snapshot. Accepted picks are busy for 600 ms,
  as the mkxp-z input is. The core's refusal codes are kept in `lastResult`; a refusal is not retried.
- **Screens** (`SusanooGameActivity`): a feed thread reads every 250 ms while the game is in front. The companion is the
  second screen's `CompanionScreen` or the one-screen `PcCompanionWindow` over the game; `FieldHud` shows over the picture
  while the player walks (`onField`), with the wild list (`hudWild`). Settings are `SusanooCapabilities.SETTINGS_ROWS`.

Capabilities (`SusanooCapabilities` in `SusanooGameActivity.kt`; what isn't offered is not in the UI):

| Feature | Here | Why not / what it needs |
|---|---|---|
| Party, bag, map, guide, wild, summaries | yes, from the snapshot | needs the channel's snapshot (the preload) |
| Battle picks (fight, switch, bag action, back) | yes, typed | needs the channel and the core's `_submit` |
| HUD over the game, touch controls | yes | none |
| SETTINGS rows: theme, dark mode, tabs, HUD, touch, hints, battle style, click, language, help | yes | none |
| PC GAME BUTTONS (keys for mkxp-z's keyboard) | no | the RetroPad goes to the core as it is |
| SAVE / LOAD STATE, resume | no | the core's serializer is size zero: a missing engine capability |
| FF (speed-up), ZOOM | no | no speed or zoom control in the core's host |
| EXPAND (the wide picture) | no | a preload's job in the mkxp-z host; not in the core |
| RESTART GAME | no | needs a new process started from outside the one that ends |
| QUICK MENU | no | depends on the states, FF and ZOOM above |

Open items on this side, in order:

1. **The core's final header.** The companion worktree's committed header (afce1e4) has a different read signature and a
   `susanoo_companion_context` call; the layouts here are the expected ones. Check `pk_susanoo.h` field by field against the
   core's header and the refusal codes, then add a compile-time check.
2. **The preload opt-in.** The core needs a setter, called by the host before `retro_load_game`, that takes the app's own
   preload text (from `assets/pc_preload/`, never a game path, never an eval). Not named yet; `SusanooCore` calls nothing.
3. **The preload patch.** `tests/companion/pokedaisy/pokedaisy-channel.patch` (Susanoo's repo) passes its own check on a copy of
   the current `linux/pc_games/pokedaisy_companion.rb` (channel mode and legacy mode, legacy byte-identical). It is not applied
   to PokeDaisy: wait for its final format. Open question: whether the Susanoo path gets a channel-mode file by a build step
   or the shared file takes the patch (legacy stays identical either way).
4. **A real run.** Nothing has run against a real core or a device. The lead coordinates the emulator.
5. **Shared glue.** `PcGameActivity` and `SusanooGameActivity` repeat the companion's glue (back handling, the settings
   object, the HUD and window wiring). Extracting it is a refactor of the legacy activity and is left for later.

## Seams still open

1. **Save states** (QUICK MENU SAVE / LOAD, resume): `SusanooCore` has no state calls; `serialize_size` returns 0 on purpose.
2. **Migration** (above) and the backups' restore: no UI.
3. **Library entry.** `LibraryActivity.playPc` picks the backend; the PC games' cards and marker files are the same as
   before (`PcLibrary`, unchanged).

## Evidence and tests

- Host (desktop C, this repo): `native-capture/susanoo_host/run.sh` builds `pk_susanoo.c` and `fake_core.c` variants and
  runs 26 checks in separate processes (symbols, API version, folders, XRGB8888 / HW refusal, pad mask, pitch, dupes,
  audio, SHUTDOWN, single use, save folder, game folder untouched, no serializer call, unload before deinit; and the
  companion pass-through and pick checks, against a fake core that implements the EXPECTED ABI as a test double).
- JVM (`app/src/test/kotlin/com/pokedaisy/app/Susanoo*Test.kt`, `RetroPadKeysTest.kt`): refusal rules, save keys, backups,
  migration seam, the process wait, key mapping, the channel's decode, feed, presented-context pairing and picks (35 tests
  across these files, run with kotlinc on this machine, not Gradle).
- The companion recipe (Susanoo's `tests/companion/pokedaisy/run.sh`) run on a temporary copy of the current PokeDaisy
  preload, with the recipe applied to the copy only: channel mode and legacy mode pass (legacy mailbox byte-identical).
- Cross-compile: NDK clang (API 28, arm64-v8a and x86_64) for `pk_susanoo.c`, `pk_susanoo_jni.c` and `pk_pc.c` with
  `-Wall -Wextra -Werror`.

## Open issues

- The core: nothing to test against yet. Every check above uses a fake core. The first real core run needs a built
  `libsusanoo_libretro.so` from the Susanoo project and a device (the emulator only with the owner's say-so).
- `SusanooGameActivity` and the Gradle packaging have not been compiled by Gradle here: no Android SDK platform 34, no NDK
  28.2.13676358, no submodules in this checkout. The activity had a syntax-level pass only.
- Translations for the six new strings are drafts (CI checks that all eight languages exist; a native speaker should
  review them).
- No settings row or manual page: the backend is chosen by the build, not by the player. The manual and the NEW tags wait
  for the PC games flag to go.
