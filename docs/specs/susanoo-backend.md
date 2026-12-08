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
other flags do), Android 9 (API 28) or newer, the primary ABI is arm64-v8a or x86_64, and the core can be found (below).
Otherwise the library plays the game on the mkxp-z core as before: the mkxp-z path is the fallback and is untouched
(`LibraryActivity.playPc` only branches on the refusal).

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
4. **Nothing**: `SusanooBackend.Refusal.NOT_PACKAGED`, and mkxp-z plays as before.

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
  `linux/pc_games`, the channel patch applied) into app-private storage, `files/susanoo/preload/pokedaisy_companion.rb`. It is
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
  given is its sibling tree: `pc/susanoo/saves/<key>`, the system folder `pc/susanoo/system`, and the app's copy of the core
  `filesDir/pc/susanoo/<abi>/`. Nothing named here is a game's folder, and the game's folder stays read-only to the engine.
- **Optional, with a notice.** A core without the setter still loads the game and plays; the host logs a one-line notice
  ("this core exports no data directory setter: its files may be written under the game's folder") and the activity logs the
  status, so the case is visible in logcat (`pokedaisy/susanoo`). The statuses are `SUSANOO_DATA_DIR_*` (`susanoo_data_dir_status`):
  not requested, handed, no setter, other extension version, path too long.
- **Nothing else changes**: the same extension version gate (1) as the preload, the same bounded path (1 KiB), the same
  optional `dlsym`; a core without any of the extension's symbols plays exactly as before.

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

## Saves (the game's own saves, and SAVES)

The save feature of a Susanoo game is the game's own saves, kept on the host (`SusanooGameSaves`, `SusanooSavesHost`):

- **The list.** SAVES shows the game's save files at the top of its save folder (`pc/susanoo/saves/s-<key>/`: its slots, such as
  `File A.rxdata`, newest first, with their times) and the host's backups (`pc/susanoo/backups/s-<key>/<stamp>/`, each one
  restorable whole). The game's own subfolders are its data, not slots: its own backups in `backups/` are never listed one by
  one. A single-slot restore leaves them alone; the host's pre-restore backup and a full backup restore keep them whole (a full
  restore makes the saves equal to the backup, the subfolder included, and removes only what its pre-restore backup kept). It is in the running game's
  SETTINGS (the HOME page's line above CLOSE GAME) and in the library's PC game menu (where the Susanoo backend can run the
  game). The picker is the shared option list; the confirmation is the shared LOAD SAVE dialog, which says the current saves
  are kept in the backups folder.
- **LOAD = restore, then start.** The current saves are backed up first, under the start's own stamp scheme (nothing new is made
  when they already match the newest backup, and the notes and logs name that backup, not a new one). A chosen backup then
  makes the game's saves equal to it: its files are copied in, and the game saves it doesn't have are removed, only after their
  bytes are checked to be kept in the backup just made (or the one that already held them). A chosen save file is copied in
  alone, and nothing else is removed. Copies go through temporaries moved into place together. A name outside the save folder, a link out of it, or a failed backup refuses
  the restore, and the game doesn't start. Nothing is written into a game's folder; the source is only read.
- **How it starts.** From the running game: the game closes, `SusanooRelaunchActivity` (in the main process) waits for the old
  process to end, restores (through `SusanooProcess.launch`'s `prepare` step, once the old process is gone), and starts the
  game in a new process, which loads the save through its own Continue. From the library: the same launch, without the close.
- **Listing the current save** and restoring it is a restart with the saves as they are (the backup of them is a no-op).
- **Engine files are not saves.** The save folder holds the game's saves and one file the host writes at every start,
  `susanoo-libretro.json` (the engine configuration: the data directory, vsync, reset), plus anything named `susanoo-` (the
  engine's own). Those are never listed, never backed up, never restored over and never removed (`SusanooGameSaves.isGameSave`).
  The engine's other files (settings, the path cache, save identities) are in the separate data directory, not here.

## SAVE NOW

The player asks the game to save through its own routine. Host: `SusanooCore.companionRequest(SAVE)` (the core's
`susanoo_companion_request`, status 0 accepted, -40 busy, -42 no game), then the answer polled from a thread of its own
(`susanoo_companion_request_result`: pending 1, answered 0 with the code, -41 unknown), every 100 ms, and told as SAVED (0),
NOT NOW (-1, -4 expired: the core answers that itself after ten seconds untaken, so the poll waits twelve), CAN'T SAVE FROM HERE (-2 unsupported, or no game) or SAVE FAILED (-3). The
feature is hidden where the core doesn't export the two symbols (resolved on their own, not with the channel's three).

Preload (`linux/pc_games/pokedaisy_companion.rb`, channel mode only), with the core's Ruby names as the core agent defined them:
each tick, `SusanooCompanionChannel.take_request` (no arguments; only when the channel answers to `take_request`) returns nil or
`[id, request, arg]` (integers; `request` 1 is SAVE) and marks the request taken. A SAVE is answered at once with
`SusanooCompanionChannel.answer_request(id, code)` (it returns true or false; the preload ignores the result): 0 (OK) when the game
saved (`Game.save` in Essentials v20 and up, `pbSave` before it; `true` = saved), -3 (FAILED) when it said no or raised, -2
(UNSUPPORTED) when this game has no save routine or the request is another kind, -1 (NOT_NOW) when the player isn't on the field
(nothing is held for later). The core answers -4 (EXPIRED) itself after a timeout. A malformed take (not a three-element Array) is
ignored, never raised.

## Field actions (HEAL and PC)

HEAL and PC use the same request transport as SAVE NOW, with the core's codes HEAL 2 and PC 3 (`SusanooFieldRequests`). The
host sends the code (`SusanooCore.companionRequest`), polls the answer on a thread of its own (the shared poller), and tells the
player: HEAL's success is the shared "Your POKéMON are fully healed."; PC is silent on success (its screen opens); NOT NOW, and the
failures have their own notices. The tiles exist only where the core exports the two request symbols
(`SusanooFieldActions.ByRequests`); without them nothing is offered (`SusanooFieldActions.Unsupported`).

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

The companion's own fixture snapshots (`tests/companion/pokedaisy/fixtures/*.json` in Susanoo's repository) gain the new keys, so
they must be regenerated there (`UPDATE=1 ./run.sh`) with this preload; the legacy mailbox is byte-identical (checked).

## Input

`RetroPadKeys.bitFor` maps keys and controller buttons to RetroPad bits (the numbers are PcCore's = libretro's). The
on-screen controls send the same bits. The app's PC GAME BUTTONS mapping, QUICK MENU, ZOOM and COMPANION actions are not
part of this backend yet.

## The companion channel (PokeDaisy side)

Status: the ABI is the FINAL one (Susanoo commit `ae934bc`, `crates/susanoo-app/include/susanoo_companion.h`). The host
layouts are checked against that header; the PokeDaisy preload patch (Susanoo's `tests/companion/pokedaisy/pokedaisy-channel.patch`)
is applied to `linux/pc_games/pokedaisy_companion.rb`. The core side (the channel in libsusanoo / the libretro core) and the
preload setter are not in yet: the host calls nothing that the core doesn't export, and the app never guesses a symbol. Nothing
here is end-to-end until a core with the channel runs.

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
| Emulator save states (SAVE / LOAD STATE) | no, by design | RGSS games are too fragile for emulator states, and the core has none (its serializer size is 0). The game's own saves are the save feature: SAVES (below) and SAVE NOW |
| SAVES: the game's save files and backups, restore and restart | yes: a list in the game's SETTINGS (HOME, running game) and the library's PC game menu | the game's own save folder (`pc/susanoo/saves/s-<key>/`) and its backups; see "Saves" |
| SAVE NOW (the game saves through its own routine) | yes, where the core exports the game requests; hidden otherwise | the core's `susanoo_companion_request` / `_request_result`, and the preload's taker (see "SAVE NOW") |
| Resume on pause | no | never taken on the host's own initiative; the mkxp-z backend's resume stays its own |
| FF (speed-up) | yes: host-side, a QUICK MENU toggle | the host runs four frames a refresh; the sound is dropped meanwhile |
| ZOOM | yes: host-side, R3, on the field only | the zoom from `pk_pc_fit.h`, the companion's `onField` decides the field; every change is logged with the flags that decided it |
| EXPAND (the wide picture) | no | a preload's job in the mkxp-z host; not in the core |
| RESTART GAME | yes: a new process | `SusanooRelaunchActivity`, once the old process is gone |
| QUICK MENU (the shared menu, on L3; BACK or L3 closes it) | yes: COMPANION (one screen), FF, TURBO | the field and other engine actions need the channel's new pick kind; the menu isn't disabled because some are absent. There is no plain SAVE tile: SAVE NOW is in SETTINGS |

Exact additional APIs needed for the tiles that are not offered (nothing here is guessed):

- **Emulator save states**: none, by design (not an open item): the core's serializer is size 0 and the host never calls it.
- **TURBO**: a host-side pad pulse (no engine function). Not built.
- **FLY, FLIGHT, FLASH, REPEL, BIKE, ROD, WILD**: game actions with no request code in the core's ABI yet. HEAL and PC use the
  game-request transport (below), as SAVE NOW does.
- **TOUCH SCREEN, SOFT RESET**: DS and GBA only; not applicable to PC games. `retro_reset` is a hard reset, not the game's
  soft reset, so it is not offered as SOFT RESET.


Open items on this side, in order:

1. **The preload opt-in is done.** The host resolves `susanoo_libretro_api_version` / `susanoo_libretro_set_preload` and
   hands the staged app-owned path over before `retro_load_game` (below), the data directory on extension version 2, the
   companion channel on its own `susanoo_companion_*` symbols. Verified on the AVD: the companion, the battle overlay and the
   battle picks work end to end.
2. **The patch is applied** (`linux/pc_games/pokedaisy_companion.rb`). The mkxp-z mailbox is byte-identical to the unpatched
   file (checked), so the desktop and the mkxp-z path are unchanged. Channel mode runs only where `SusanooCompanionChannel`
   is defined.
3. **A real run**: the fixture on the AVD runs it end to end (companion, battle overlay's FIGHT then a move, FF, the fixture's
   own checks). Save states and field actions wait for the core's side.
4. **Shared glue.** `PcGameActivity` and `SusanooGameActivity` repeat the companion's glue (back handling, the settings
   object, the HUD and window wiring). Extracting it is a refactor of the legacy activity and is left for later.

## Seams still open

1. **Migration** (above): not called; the backups' restore is the SAVES list now (below).
3. **Library entry.** `LibraryActivity.playPc` picks the backend; the PC games' cards and marker files are the same as
   before (`PcLibrary`, unchanged).

## Evidence and tests

- Host (desktop C, this repo): `native-capture/susanoo_host/run.sh` builds `pk_susanoo.c` and `fake_core.c` variants and runs
  the scenarios in separate processes: symbols, API version, folders, XRGB8888 / HW refusal, pad mask, pitch, dupes, audio,
  SHUTDOWN, single use, save folder, game folder untouched, no serializer call, unload before deinit; the companion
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
  preload staging and gap, the quick-menu rule, SAVES (listing, restore, refusals, the game folder untouched) and SAVE
  NOW's answers, the field actions' codes and offers: 137 tests, run with kotlinc on this machine, not Gradle. The battle buttons'
  shared gate is `shared-ui`'s `BattleOverlayStateTest`; the lists' own opening is the shared composable's and needs a Compose
  test, not a JVM one.
- The companion recipe (Susanoo's `tests/companion/pokedaisy/run.sh` at ae934bc) passes on the unpatched preload, and the
  same checks pass on the applied file in this checkout (legacy mailbox byte-identical, three variant fixtures).
- Cross-compile: NDK clang (API 28, arm64-v8a, x86_64, armeabi-v7a) for `pk_susanoo.c`, `pk_susanoo_jni.c` and `pk_pc.c`
  with `-Wall -Wextra -Werror`.

## Open issues

- The core: every host check uses a fake core. The core's preload extension (`susanoo_libretro_api_version`,
  `susanoo_libretro_set_preload`) is in Susanoo's `libretro` branch (its HEAD); the real artifact and the lead's emulator run
  are the lead's. Nothing here has run the real core.
- RESTART and the gate have not been run on a device: the restart path needs the real process lifecycle.
- SAVES' restore and SAVE NOW have not been run on a device or against a real core. The Ruby names of the taker are the core
  agent's (confirmed); the C request symbols and codes are checked against Susanoo's `susanoo_companion.h` (the constants and
  the prototypes: `native-capture/susanoo_host/run.sh` with `SUSANOO_INCLUDE`). The taker was checked with stubs only, in a
  temporary file (`/tmp/kcheck/requests_check.rb`, not committed).
- FF, ZOOM and the quick menu's FF tile are not checked on a device or emulator: the drawing and the sound are not in the
  harness. Their maths is.
- `SusanooGameActivity` and the Gradle packaging have not been compiled by Gradle here: no Android SDK platform 34, no NDK
  28.2.13676358, no submodules in this checkout. The activity had a syntax-level pass only.
- Translations for the new strings are drafts, the SAVES / SAVE NOW ones included (CI checks that all eight languages exist; a
  native speaker should review them).
- No settings row or manual page: the backend is chosen by the build, not by the player. The manual and the NEW tags wait
  for the PC games flag to go.
