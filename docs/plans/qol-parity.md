# QUALITY OF LIFE on every platform (map, 2026-12-13)

Which of the Android app's helpers (companion SETTINGS > GAMEPLAY > QUALITY OF LIFE, `SETTINGS_PAGES` in
`SettingRows.kt`, plus the battle page's and the field's helpers) each other build has. Found by reading each host's code,
not by playing: a row a host wires but that was never tried is still "yes" here.

- **iOS**: `shared-ui/src/iosMain/.../IosCompanionSettings.kt` (the shared Compose settings; a row shows where the host
  overrides its `*Supported`).
- **Desktop GBA / GB**: `libretro/pd_libretro.c` over `3ds/core`'s shared settings page (`pd_ui_settings.c`: a row is `N/A`
  unless the core sets its `host.*Supported`). Linux, Windows, Steam Deck, PortMaster and the Switch all run it (armGBA or
  mGBA under it).
- **Desktop DS**: the DS companion (`linux/libretro-ds/companion_ui.cpp`) on DSperate (`pd_ds_libretro.cpp`) and melonDS
  (`windows/ds-core`, Windows / Switch / aarch64).
- **3DS homebrew**: `3ds/host/*.c` (only retail English FireRed / LeafGreen / Emerald and the Game Boy games).

"GBA only" = the app itself offers it only on GBA (or Game Boy) games, so a DS build without it is at parity.

| Helper | iOS | Desktop GBA / GB | Desktop DS | 3DS |
| --- | --- | --- | --- | --- |
| WILD ENCOUNTERS | yes | yes | yes | yes |
| INSTANT TEXT | yes | yes | yes (Gen 4; Gen 5 `N/A`) | yes |
| AUTO-RUN | yes | yes | yes | yes |
| RUN INDOORS | yes | yes | GBA only | yes |
| AUTO REFILL | yes | yes | yes | **no** |
| REUSABLE TMS | yes | yes | yes (Gen 4; Gen 5 `N/A`) | yes |
| NO HMS NEEDED | yes | yes | melonDS (DSperate none, as the app) | **no** |
| EXP SHARE | yes | yes | yes | **no** |
| LEVEL CAP | yes | **no** (row `N/A`) | melonDS | **no** |
| LEVEL UP ALL (Monomyth) | yes | **no** | GBA only | not a 3DS game |
| TRADE EVOS | yes | yes | melonDS | yes |
| QUICK HATCH | yes | yes | GBA only | **no** |
| WILD PIN | yes | yes (no PIN on the HUD's WILD; no Royal Sapphire, Monomyth) | GBA only | **no** |
| OTHER VERSION (HG / SS) | **no** | not a GBA helper | **no** (the app: melonDS only) | not a 3DS game |
| SHINY ODDS | yes | **no** (row `N/A`) | melonDS | **no** |
| SHINY ALERT | yes | yes | yes | **no** |
| ALWAYS CATCH | yes | **no** | GBA only | **no** |
| EASY FISHING | yes | **no** | GBA only | **no** |
| BOSS RETRY | yes | **no** (row `N/A`) | yes | **no** |
| UNDO TURN | yes | yes | **no** | **no** |
| LOW HP BEEP | yes | yes | yes | **no** |
| FIELD POISON | yes | yes | GBA only | **no** |
| GAME CLOCK / SEASON | **no** | yes | melonDS | **no** |
| LAST BALL (battle) | yes | **no** (row `N/A`) | row shown, not checked | **no** |
| BATTLE COACH (battle) | yes | yes | **no** | **no** |
| HIDE BATTLE MENU (two screens) | one screen | no second-screen companion yet | **no** | **no** (has two screens) |
| POKéMON CENTER (summary's CENTER, HEAL) | yes | **no** (HEAL THE PARTY `N/A`) | GBA only | **no** |
| PC anywhere, FLY, quick menu's REPEL / BIKE / ROD | yes | yes | PC / FLY | yes |
| FREE FLIGHT, FLY STYLE, FLIGHT AREA | yes | yes | FLIGHT AREA | yes |
| SCENE SPEEDS | yes | yes | melonDS | yes |
| NUZLOCKE | yes | yes | yes | yes |
| SPOILERS | yes | yes | **no** | **no** |
| SHINY HUNT tab | yes | yes (and the HUD's count) | yes | **no** |
| MISSIONS tab | yes (shared code) | yes (Rhythm and Mariomon 1.4.2 aren't desktop games) | not a DS feature | not a 3DS game |

## What stands out

1. **The desktop GBA core shows six rows it never turns on**: LEVEL CAP, SHINY ODDS, BOSS RETRY, LAST BALL, HEAL THE PARTY and
   HIDE BATTLE MENU are drawn by the shared page but say `N/A`, because `pd_libretro.c` never sets their `host.*Supported`.
   desktop-parity.md's "Already there" listed the first three as done (corrected there). The engine work exists on the
   DS side (`ds_level_cap`, `shiny_odds.cpp`) and in the app (`LevelCap.kt`, `ShinyOdds.kt`, `BattleBall.kt`,
   `PokemonCenter.kt`); BOSS RETRY is UNDO TURN's ring with one state. Biggest gain for the least new code.
2. **ALWAYS CATCH and EASY FISHING** (new in 1.7.1) are small ROM patches like REUSABLE TMS: the desktop GBA core and the 3DS
   can take them through the same option-patch path (`pd_rom_options.c`).
3. **The 3DS port** has the field rows and little else: AUTO REFILL, EXP SHARE, NO HMS NEEDED, LOW HP BEEP, FIELD POISON,
   SHINY ALERT, QUICK HATCH, WILD PIN, UNDO TURN, BATTLE COACH, SPOILERS and SHINY HUNT are all in `3ds/core` or `linux/`
   already and run in the desktop GBA core: the 3DS host needs the same wiring as `pd_libretro.c` (and HIDE BATTLE MENU
   fits it, with its two screens).
4. **The desktop DS companion**: UNDO TURN, BATTLE COACH (Gen 4 / 5 damage rules first) and SPOILERS; OTHER VERSION on the
   melonDS core.
5. **iOS**: GAME CLOCK / SEASON and OTHER VERSION aren't wired in `IosCompanionSettings`.
