"""Plays real games on the Mac build, headless, from copies of their saves: each game's screenshot must show a picture
(not a black or blank frame), the core must load it, and the host must exit cleanly. The games and saves are the
player's own (CLAUDE.md's ROM folder and RetroArch's saves); a game whose ROM or save isn't found is skipped, and
nothing is ever written next to them (every run gets a scratch DATA folder and a copy of the save).

  python3 macos/test_games.py <PokeDaisy.app or a folder with the host> [--out DIR] [--only NAME] [--frames N] [--arch x86_64]

Given a build folder instead of the app, the host is <folder>/pokedaisy-linux and the cores come from $POCKET_CORE_DIR.
Prints one line per game with its frame timings; exits 1 if a game that was found failed."""
from pathlib import Path
import argparse, os, re, shutil, struct, subprocess, sys, tempfile, zlib

HOME = Path.home()
ROMS = Path(os.environ.get('POKEDAISY_ROM_DIR', HOME / 'Downloads/Game ROMs & Emulation/gba')).parent
SAVES = Path(os.environ.get('POKEDAISY_SAVE_DIR', HOME / 'Documents/RetroArch/saves/mGBA'))

# name, ROM (under ROMS), save (under SAVES), frames, scripted keys (POCKET_KEYS: tick:key:hold) past the title to the field
GAMES = [
    ('firered', 'gba/Pokemon - FireRed Version (USA, Europe) (Rev 1).gba',
     'Pokemon - FireRed Version (USA, Europe) (Rev 1).srm', 1800, '700:start:6,900:start:6,1100:a:6,1300:a:6,1500:b:6'),
    ('emerald', 'gba/Pokemon - Emerald Version (USA, Europe).gba',
     'Pokemon - Emerald Version (USA, Europe).srm', 1800, '700:start:6,900:start:6,1100:a:6,1300:a:6,1500:b:6'),
    ('crystal', 'gbc/Pokemon - Crystal Version (USA, Europe) (Rev 1).gbc',
     'Pokemon - Crystal Version (USA, Europe) (Rev 1).sav', 1800, '600:start:6,800:a:6,1000:a:6,1200:a:6,1400:a:6'),
    ('yellow', 'gbc/Pokemon - Yellow Version - Special Pikachu Edition (USA, Europe) (CGB+SGB Enhanced).gb',
     'Pokemon - Yellow Version - Special Pikachu Edition (USA, Europe) (CGB+SGB Enhanced).sav', 1800,
     '600:start:6,800:a:6,1000:a:6,1200:a:6,1400:a:6'),
    ('platinum', 'nds/Pokemon - Platinum Version (USA) (Rev 1).nds',
     'Pokemon - Platinum Version (USA) (Rev 1).sav', 2400, '900:a:6,1100:a:6,1300:a:6,1500:a:6,1700:a:6,1900:a:6'),
    ('black', 'nds/Pokemon - Black Version (USA, Europe) (NDSi Enhanced).nds',
     'Pokemon - Black Version (USA, Europe) (NDSi Enhanced).sav', 2400,
     '900:a:6,1100:a:6,1300:a:6,1500:a:6,1700:a:6,1900:a:6'),
]


def png_pixels(path):
    """(width, height, rows of RGB) of a non-interlaced 8-bit RGB / RGBA PNG (what the host's --shot writes)."""
    data = path.read_bytes()
    assert data[:8] == b'\x89PNG\r\n\x1a\n', 'not a PNG'
    pos, idat, w = 8, b'', 0
    while pos < len(data):
        n, kind = struct.unpack('>I4s', data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + n]
        if kind == b'IHDR':
            w, h, depth, ctype = struct.unpack('>IIBB', body[:10])
            assert depth == 8 and ctype in (2, 6), f'PNG depth {depth} type {ctype}'
            bpp = 3 if ctype == 2 else 4
        elif kind == b'IDAT':
            idat += body
        pos += 12 + n
    raw, stride, rows, prev = zlib.decompress(idat), w * bpp, [], bytearray(w * bpp)
    for y in range(h):
        f, line = raw[y * (stride + 1)], bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        for i in range(stride):
            a = line[i - bpp] if i >= bpp else 0
            b, c = prev[i], prev[i - bpp] if i >= bpp else 0
            if f == 1: line[i] = (line[i] + a) & 255
            elif f == 2: line[i] = (line[i] + b) & 255
            elif f == 3: line[i] = (line[i] + (a + b) // 2) & 255
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[i] = (line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(bytes(line[j:j + 3]) for j in range(0, stride, bpp))
        rows[-1] = list(rows[-1])
        prev = line
    return w, h, rows


def picture_check(path):
    """None when the screenshot shows a picture: enough lit pixels and enough different colours."""
    w, h, rows = png_pixels(path)
    lit, colours, total = 0, set(), 0
    for row in rows[::4]:
        for px in row[::4]:
            total += 1
            if sum(px) > 60:
                lit += 1
            colours.add(px)
    if lit < total * 0.25:
        return f'mostly black ({lit}/{total} lit)'
    if len(colours) < 24:
        return f'only {len(colours)} colours'
    return None


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('app', type=Path)
    ap.add_argument('--out', type=Path)
    ap.add_argument('--only')
    ap.add_argument('--frames', type=int)
    ap.add_argument('--arch', help="run the app's code for this CPU (x86_64: Intel's, through Rosetta on Apple silicon)")
    a = ap.parse_args()
    env = dict(os.environ, SDL_VIDEODRIVER='dummy', SDL_AUDIODRIVER='dummy', SDL_RENDER_DRIVER='software',
               POCKET_WINDOW='1280x800', POCKET_PERF='1')
    if a.app.suffix == '.app':
        host = a.app / 'Contents/MacOS/PokeDaisy'
        env['POCKET_CORE_DIR'] = str(a.app / 'Contents/Frameworks')
    else:
        host = a.app / 'pokedaisy-linux'
    out = a.out or Path(tempfile.mkdtemp(prefix='pokedaisy-mac-games-'))
    failed = ran = 0
    for name, rom, save, frames, keys in GAMES:
        if a.only and a.only != name:
            continue
        rom, save = ROMS / rom, SAVES / save
        if not rom.is_file() or not save.is_file():
            print(f'{name}: skipped (ROM or save not found)')
            continue
        ran += 1
        run = out / name
        shutil.rmtree(run, ignore_errors=True)
        (run / 'data').mkdir(parents=True)
        shutil.copy2(save, run / 'save.sav')
        shot = run / 'shot.png'
        cmd = (['arch', '-' + a.arch] if a.arch else []) + [str(host), '--data', str(run / 'data'), '--save', str(run / 'save.sav'),
               '--frames', str(a.frames or frames), '--shot', str(shot), str(rom)]
        try:
            p = subprocess.run(cmd, env=dict(env, POCKET_KEYS=keys), capture_output=True, text=True, timeout=600)
            log, code = p.stdout + p.stderr, p.returncode
        except subprocess.TimeoutExpired:
            log, code = 'timed out', -1
        (run / 'log.txt').write_text(log)
        problem = None
        if code:
            problem = f'exit {code}'
        elif 'load failed' in log or 'Core missing' in log:
            problem = 'the core did not load the game'
        elif not shot.is_file():
            problem = 'no screenshot'
        else:
            problem = picture_check(shot)
        cores = [float(m) for m in re.findall(r'core ([0-9.]+) ms', log)]
        timing = f'core {sum(cores) / len(cores):.2f} ms a frame' if cores else 'no timings'
        print(f'{name}: {"ok" if not problem else "FAILED: " + problem} ({timing}) {shot}')
        failed += bool(problem)
    print(f'{ran - failed} of {ran} games played; runs in {out}')
    sys.exit(1 if failed else 0)


if __name__ == '__main__':
    main()
