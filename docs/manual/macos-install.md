---
title: Install on a Mac, Apple silicon or Intel
summary: Download PokeDaisy for macOS, open it the first time, add your games and bring your saves from another emulator.
section: start
order: 87
keywords: [mac, macos, macbook, imac, mac mini, apple silicon, m1, m2, m3, m4, intel mac, app, zip, gatekeeper, cannot be opened, unidentified developer, open anyway, application support, rom folder, save folder, retina]
---

PokeDaisy also runs on a Mac: the same program as the [Linux](linux.md) and [Windows](windows-install.md) versions, with
the same companion, HUD, quick menu and `EXPAND`, in a window you can resize or make fullscreen with `F11` (or the
window's green button). One download runs on every Mac from 2020 on, with Apple silicon or an Intel chip.

> [!WARNING]
> The Mac version is new and in the betas only for now. If something goes wrong, [tell us](https://pokedaisy.com/feedback/#bug)
> which Mac and which macOS you used.

## What you need

- **A Mac on macOS 11 (Big Sur) or newer.** Apple silicon (M1 and later) or Intel.
- **Your own games.** PokeDaisy comes with no games. Use ROMs you dumped yourself from cartridges you own: `.gba`,
  `.gb`, `.gbc` or `.nds` files, loose or zipped.

## Download and open it

1. Open the [Mac download on PokeDaisy's site](https://pokedaisy.com/#download-macos) and download
   `PokeDaisy-<version>-macos.zip`.
2. Double click the zip. Drag `PokeDaisy` (the app it unpacks) into your `Applications` folder.
3. The first time, right click (or Control click) `PokeDaisy` in `Applications` and pick **Open**, then **Open** again.

macOS asks first because the app isn't signed with an Apple developer account yet. If it says the app **cannot be
opened** and offers no **Open** button, open **System Settings**, go to **Privacy & Security**, scroll down and click
**Open Anyway** beside PokeDaisy. After that first time it opens like any other app.

## Add your games

PokeDaisy keeps its games, saves, save states and settings in its own folder in your user Library:
`~/Library/Application Support/PokeDaisy`. To get there, open Finder, pick **Go** > **Go to Folder** in the menu bar,
type `~/Library/Application Support/PokeDaisy` and press Return. Copy your games into the `roms` folder there (PokeDaisy
makes it the first time it starts), then open the game list again.

To keep your games somewhere else, such as your Documents folder or an external drive, open `SETTINGS` on the game list
and pick `ROMS FOLDER` under `FOLDERS`: open the folders down to yours and choose `USE THIS FOLDER`. Drives you plug in
are in the `Volumes` folder at the top of the disk. `SAVES FOLDER` does the same for the saves.

The game list opens when PokeDaisy starts: pick a game with the arrow keys or a controller's D-pad and press A (Z on a
keyboard), or click it. The controls, the menu and the companion work as on Linux: see
[Linux, Steam Deck and handhelds](linux.md). Keep the window at least 3:2 (16:9 is) for `EXPAND`: a narrow window
leaves the game's own picture, and a DS game only widens past 3:2. In a DS game the mouse is the stylus.

## Bring your saves

A game's save is in the `saves` folder next to `roms`, or in the save folder you chose, named after the whole ROM file
name plus `.sav`: for `FireRed.gba` that's `saves/FireRed.gba.sav`. A save from another emulator works when you copy it
there under that name, a RetroArch `.srm` included. A save named after the ROM without its extension works too. The
game list's `IMPORT SAVE` opens the Mac's own file window to pick one. Keep a copy of your old save somewhere else
first.

Before a game opens, PokeDaisy copies its save to `pokedaisy-backups` in the save folder and keeps the newest 10
copies, so an older one is there if you need it. Save states from another emulator don't load.

## Updating

Download the newer zip, unpack it and drag the new `PokeDaisy` into `Applications` over the old one. Your games, saves,
states and settings are in your Library folder, not in the app, so they stay as they are. The first start of a new
version may ask again, as above.

## If something's wrong

- **macOS says PokeDaisy is damaged:** the zip was unpacked by a tool that dropped part of the app. Unpack it again by
  double clicking it in Finder.
- **A game isn't listed:** it has to be right in the ROM folder, not in a folder inside it, end in `.gba`, `.gb`,
  `.gbc` or `.nds`, or be a `.zip` with one inside. `.7z` files have to be unpacked.
- **My save didn't load:** the save needs the ROM's whole file name with `.sav` added, or the ROM's name without its
  extension, in the save folder. Check `pokedaisy-backups` there for an older copy.
- **The controller does nothing:** SDL doesn't know it yet. Put a `gamecontrollerdb.txt` with its mapping in
  `~/Library/Application Support/PokeDaisy`, next to `roms`.

Still stuck? [Tell us](https://pokedaisy.com/feedback/#bug) which Mac and macOS you used.
