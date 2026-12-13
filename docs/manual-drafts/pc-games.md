---
title: PC fan games
summary: How to play fan games made for computers with Pokémon Essentials, where their files go, and how your progress is kept.
section: player
order: 15
keywords: [pc games, fan games, install, download, add a pc game, zip, 7z, unzip, key bindings, buttons, keyboard keys, remap, widescreen, wide screen, zoom, quick menu, saves, save files, backups, essentials, rpg maker, mkxp, mkxp-z, joiplay, game.ini, computer games, reborn, rejuvenation, insurgence, infinite fusion, vitro]
---

<!--
When the flag goes (FeatureFlags.pcGames) and this page moves into docs/manual/, put these back and delete this note:
- library.md, the header's `+` row: "... `PATCH A ROM`, `ADD A GAME KIT` or `ADD A PC GAME` (see [Adding games](#adding-games),
  [Game kits](game-kits.md) and [PC fan games](pc-games.md#adding-a-game))", and under "Import with +" a "### PC fan games" section:
  `ADD A PC GAME` in the `+` menu puts a game made for computers in your library from the `.zip` or `.7z` you downloaded from
  its website; such a game's folder in one of your ROMs folders joins the library too; a `PC` tag and the `PC` quick view.
- controls.md, after GAME BUTTONS' "In a game..." paragraph: "PC fan games read a computer's keys instead: what each button
  does in them is `PC GAME BUTTONS` (see [PC fan games](pc-games.md#buttons))."
- settings-reference.md, top screen's Controls after `QUICK MENU`: `PC GAME BUTTONS` | a page | What each button does in a PC
  fan game: a key of the game's (`ENTER`, `ESC`, `ALT`, `SHIFT`, `LEFT SHIFT`, `CTRL`, `A KEY`, `S KEY`, `D KEY`, `Q KEY`,
  `W KEY`), `QUICK MENU`, `ZOOM`, `COMPANION` or `NOTHING`, then `RESET TO DEFAULTS`; the companion's Controls: "As on the top
  screen; only while a PC fan game runs."
- SettingRows.kt: the "PC GAME BUTTONS" keywords from FLAGGED_SETTING_KEYWORDS into SETTING_KEYWORDS.
-->

Some fan games are made for computers rather than for a console. Most of them are built with Pokémon Essentials, a kit
for making these games. PokeDaisy can play the ones made with Essentials version 19 or newer (such as Pokémon Infinite Fusion), Pokémon Reborn and Pokémon Rejuvenation,
and ones made with versions 16 and 17, such as Pokémon GS Vitro and Pokémon Insurgence.

## What you need

- The game itself, from its own website. PokeDaisy doesn't come with any game. A game is a folder holding a file called
  `Game.ini` next to folders such as `Data`, `Graphics` and `Audio`, and its website hands it out packed in a `.zip`
  (sometimes a `.7z`). Any version of the download works: the one for Windows, Mac or Linux has the same game inside.
- Room for it: a game takes from about 1 GB to 4 GB once it's unpacked, and the download needs room too while it's
  being put in place.
- The part that runs these games, the game core. PokeDaisy downloads it the first time you open a PC game (about 20 MB,
  once).

## Adding a game

The easiest way, all on your device:

1. On your device, open the game's website in your browser and download the game. It lands in your `Download` folder
   as a `.zip` (or a `.7z`). Don't unpack it.
2. Open PokeDaisy, tap `+` at the top of the library and pick `ADD A PC GAME`.
3. Pick the file you downloaded. PokeDaisy unpacks the game into its own folder. A big game takes a few minutes: leave
   PokeDaisy open until it's done.
4. Tap `PLAY`. The game is in your library now, with the game's own title picture as its cover and a `PC` tag. The
   `PC` quick view at the top of the library shows your PC games alone.

![ADD A PC GAME putting a game in place](shots/library-pc-import.png "ADD A PC GAME")

Once the game is in, you can delete the file you downloaded to get the room back.

If the download is a `.rar`, unpack it on a computer first, then use one of the ways below.

### Other ways

- **In a ROMs folder.** A game's whole folder (the one with `Game.ini` in it) inside one of your ROMs folders joins the
  library too, played from where it is (see [Your game library](library.md#adding-games)). Copy it there from a computer
  or with a file manager, then tap refresh in the library.
- **In PokeDaisy's own folder.** Put the game's whole folder in `Android/data/com.pokedaisy.app/files/pc/games/`, one
  folder per game. Newer versions of Android hide that folder from most file managers, so a computer is the easy way
  there.

The first start of a game takes a while, as the game gets its own code ready. After that it starts much faster.

A game's menu in the library (`⋮`, or a long press) has `FAVORITE`, `RENAME`, `SET COVER`, `HIDE` and, for a game
`ADD A PC GAME` put in place, `DELETE`, which removes the game's folder. Its saves stay.

<!-- Drafted before the mkxp-z host was removed (2026-12-09): a game core of your own is no longer read. Susanoo is the only
     PC game backend; say how a game is played on it when the feature ships. -->

## Playing

- The game fills the screen in its own shape, its pixels kept sharp.
- With `ASPECT` on `EXPAND` (Settings, the same as for your other games), a wide screen shows more of the map round
  you, to the screen's edges. The game's menus, messages and battles stay in the middle in their own shape. It's set
  as the game starts: change it, then close the game and open it again. A spot to come back to (`RESUME GAMES`) made
  the other way isn't used then; the game starts from its own save.
- The buttons and the stick work as in the game itself: A to pick, B to go back. `START` opens the game's own menu,
  as on a console, and `SELECT` is the game's own speed-up: a tap turns it on and off (in Pokémon Infinite Fusion, the
  way its own options set it up). `PC GAME BUTTONS` changes what each button does (see [Buttons](#buttons)).
- Pokémon Insurgence shows a few of its places tilted in 3D, such as the flights over its regions. Here they show flat,
  seen from above like the rest of the game.
- On a screen with no controller, the on-screen controls show, the same ones (and the same `TOUCH CONTROLS` settings)
  as in your other games, with X and Y too.
- With two screens, the companion is on the other one. Press BACK twice to close the game.
- With one screen, press BACK (or tap the small tab on the screen's right edge) to open the companion over the game,
  which keeps running. Your buttons move around the companion while it's open, `L` and `R` switch its tabs, and BACK
  closes it again. To close the game, hold BACK, or tap `CLOSE GAME` while the companion is open. The battle buttons
  are only on a second screen; with one, the companion's BATTLE tab tells you about the battle and the game's own menu
  picks.
- The HUD shows over the game as it does over your other games (`HUD` in Settings: its layout, look, size and parts):
  your team (tap one for its summary), the game's own Town Map around you (tap it for the MAP), your Poké Balls, `BAG`
  and `WILD`, the wild Pokémon where you are. It shows while you walk around and steps aside for a battle, the game's
  own menu, a message or a scene. With one screen, its `COMPANION` button opens the companion.
- `B` opens the game's own menu too, as `X` or `Esc` would on a computer.
- `R3` (pressing the right stick) zooms in on the field, in two steps that keep the pixels sharp, and a third press
  goes back. Menus, messages and battles always show the whole picture.
- `L3` (pressing the left stick) opens the `QUICK MENU`: `FF` (the game's speed-up), `TURBO A` and, with one screen,
  `COMPANION`. Its look and which tiles show are the same `QUICK MENU` settings as in your other games. There is no
  `SAVE STATE` here: a PC game's saves are its own files (see [Saves](#saves)).
- The companion's `SETTINGS` has the rows that work in these games: `ASPECT`, `HUD`, `THEME`, `DARK MODE`, the battle
  rows, `TAB BAR`, `CLICK SOUND`, `TOUCH CONTROLS`, `LANGUAGE` and `HELP`, with `CLOSE GAME` and `RESTART GAME` under
  them. `RESTART GAME` starts the game again from its own save.
- The companion has your team (tap one for its summary, its moves and its stats), your
  bag and the MAP, every name and type as the game has them. The MAP is the game's own Town Map with where you are on it:
  tap a spot to see what it's called, or pick a place from `PLACES`. The GUIDE's HERE lists the wild Pokémon where you
  are right now: how to meet them, their levels and how often they show up. One you haven't seen yet stays hidden until
  you tap it. In a battle the BATTLE tab joins them: both sides' Pokémon, how well
  each move works on the other side, what the foe is weak to, and a trainer's whole team. When the game asks what to
  do, the companion's buttons answer it: FIGHT and a move, RUN, or POKéMON to pick who switches in. BAG opens the
  game's own bag.

## Buttons

These games are made for a computer's keyboard. PokeDaisy turns each of your buttons into a key the game knows, and
`PC GAME BUTTONS` (in Settings' `CONTROLS` group, and in the companion's `SETTINGS` while a PC game runs) lets you pick
which. Tap a button's row and pick what it does. The D-pad and the stick are always the arrows. One set of buttons is
used for every PC game. `RESET TO DEFAULTS` puts them all back.

![PC GAME BUTTONS: a row for each button with the key it presses](shots/settings-pc-buttons.png "PC GAME BUTTONS")

| Button | At first | What that does |
| --- | --- | --- |
| A | `ENTER` | Talk, pick, go on |
| B | `ESC` | The game's menu, back |
| X | `LEFT SHIFT` | Run while held |
| Y | `A KEY` | Sorting and more, by game |
| L | `Q KEY` | The page before |
| R | `W KEY` | The next page |
| L2 | `CTRL` | With Q or W, ten pages at once |
| R2 | `SHIFT` | Run while held |
| L3 | `QUICK MENU` | PokeDaisy's quick menu |
| R3 | `ZOOM` | PokeDaisy's zoom |
| START | `ESC` | The game's menu, as on a console |
| SELECT | `ALT` | The game's speed-up |

The other keys you can pick are `S KEY` and `D KEY`, `COMPANION` (opens the companion over the game, on one screen) and
`NOTHING`. What a letter key does is up to each game. Pokémon Reborn, for one, uses `S` to use an item and `D` to save
quickly; its own controls page, shown at the start of a new game, lists them all.

## Saves

The last tab of a PC game's companion is `SAVES`. It lists the saves the game itself wrote, and the copies PokeDaisy keeps:

- The game's own save files, newest first. These are the files the game's `Save` menu writes, so a file it calls
  `File A.rxdata` or `Auto 1.rxdata` is listed with that name, and a `CURRENT` tag marks the one you were playing.
- The game's own backups, the ones it writes beside its saves (names starting with `Backup`), if it writes any.
- PokeDaisy's copies, under `BACKUPS`: one folder for each moment a save was put in place or the game restarted, the same
  copies its library menu offers you.

`SAVE` asks the game to save with its own save routine, exactly as its own `Save` menu does, so nothing is written by
PokeDaisy and the save is one the game reads back. The line under the button says which file it will write. While you are
in a battle, in a menu, reading a message or in the middle of a scene, `SAVE` is greyed out and the line says why, because
the game itself would refuse. A game with no save function of its own says so.

`LOAD` next to one of the game's own save files loads that save, now: the game reads the file and carries on from it with
its own load, the same one its own `Continue` uses, so the bytes played are the ones you picked. Nothing is written: the
saves on your device stay as they are, and only progress you hadn't saved since the last one is lost. When you load a
save the game can't read any more, it says so and nothing happens.

`RESTART` next to one of PokeDaisy's copies (`BACKUPS`) begins the game again with that copy in place, and its own
`Continue` carries on from the newest save in it. The copies you had are kept in the backup folder first.

A file with neither button, such as the game's own backup of a save, is listed for you to see and to find in PokeDaisy's
copies, but the game itself has no way to load it, and the row says so rather than promising a continue it can't give.

The game saves by itself now and then while you walk around, with its own save routine, so a long session survives a
crash of the game core. Those become ordinary save files, listed here, and the game reads them like any other.

## What doesn't work yet

- The GUIDE's other pages (the next boss, where things are), and the companion's settings that only the other games
  have (speeds, rewind, cheats, `GAME BUTTONS` and `HOTKEYS`: these games use `PC GAME BUTTONS`).
- The MAP only shows once the game's Town Map has a spot for where you are.
- With `EXPAND`, a game's own pictures (a scene drawn for its 4:3 screen) don't reach past it, and on a few maps the
  water or a shadow looks a little different past the game's own edges.
- Double battles: their picks stay in the game's own menu.
- Games made with versions of Essentials older than 16.
- Anything a game does online. Its update check, online play and Discord status act as on a computer with no internet,
  so update a game by copying its newer folder in. Pokémon Rejuvenation can't see your Pokémon Reborn save for its
  bonuses either.
