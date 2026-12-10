#!/usr/bin/env bash
# Tests the Susanoo libretro host (app/src/main/cpp/pk_susanoo.c and pk_susanoo_state_file.c) on this machine against fake
# cores (fake_core.c): every scenario in its own process, as the app runs them. Needs a C compiler, libretro.h and zlib:
#
#   LIBRETRO_INCLUDE=<dir holding libretro.h> native-capture/susanoo_host/run.sh
#   (ZLIB_INCLUDE / ZLIB_LIB point at zlib's headers and library when they aren't found otherwise)
#
# LIBRETRO_INCLUDE defaults to third_party/mgba/src/platform/libretro (the submodule's copy, as the app builds with); zlib is
# taken from pkg-config, else from this machine's Nix store (a *-zlib-*-dev output and the library beside it). Builds go to a
# temporary directory; nothing is written into the repo.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
inc="${LIBRETRO_INCLUDE:-$root/third_party/mgba/src/platform/libretro}"
[ -f "$inc/libretro.h" ] || { echo "no libretro.h in $inc (set LIBRETRO_INCLUDE)" >&2; exit 2; }
cc="${CC:-cc}"
# zlib, for the state file's wrapper: the caller's paths, else pkg-config, else the newest Nix store zlib with headers.
zlib_inc="${ZLIB_INCLUDE:-}"
zlib_lib="${ZLIB_LIB:-}"
if [ -z "$zlib_inc" ] && command -v pkg-config >/dev/null 2>&1 && pkg-config --exists zlib 2>/dev/null; then
    zlib_inc="$(pkg-config --variable=includedir zlib)"
    zlib_lib="$(pkg-config --variable=libdir zlib)"
fi
if [ -z "$zlib_inc" ] && command -v nix >/dev/null 2>&1; then
    # the matching pair of outputs (headers live in -dev, the library in the package itself)
    zdev="$(nix eval --raw 'nixpkgs#zlib.dev' --option builders '' 2>/dev/null || true)"
    zpkg="$(nix eval --raw 'nixpkgs#zlib' --option builders '' 2>/dev/null || true)"
    if [ -n "$zdev" ] && [ -f "$zdev/include/zlib.h" ]; then zlib_inc="$zdev/include"; fi
    if [ -n "$zpkg" ] && [ -e "$zpkg/lib/libz.so" ]; then zlib_lib="$zpkg/lib"; fi
fi
if [ -z "$zlib_inc" ]; then
    dev="$(ls -d /nix/store/*-zlib-*-dev 2>/dev/null | sort -V | tail -1 || true)"
    if [ -n "$dev" ]; then
        zlib_inc="$dev/include"
        ver="$(basename "$dev" | sed -E 's/^[a-z0-9]+-zlib-([^-]+)-dev$/\1/')"
        for lib in /nix/store/*-zlib-"$ver" /nix/store/*-zlib-"${ver%%.*}" /nix/store/*-zlib-*; do
            if [ -f "$lib/lib/libz.so" ] || [ -f "$lib/lib/libz.a" ]; then zlib_lib="$lib/lib"; break; fi
        done
    fi
fi
[ -f "${zlib_inc:-/nonexistent}/zlib.h" ] || { echo "no zlib.h (set ZLIB_INCLUDE/ZLIB_LIB)" >&2; exit 2; }
work="$(mktemp -d "${TMPDIR:-/tmp}/susanoo-host.XXXXXX")"
trap 'rm -rf "$work"' EXIT
cflags=(-std=gnu11 -O1 -Wall -Wextra -Werror -I"$inc" -I"$root/app/src/main/cpp" -I"$zlib_inc")
ldflags=(-L"$zlib_lib" -lz)

build_core() { # name, extra flags...
    local name="$1"; shift
    "$cc" "${cflags[@]}" -fPIC -shared "$@" -o "$work/$name.so" "$here/fake_core.c"
}
build_core good
build_core missing -Dretro_cheat_set=retro_cheat_set_gone
build_core api2 -DFAKE_API=2
build_core quit -DFAKE_QUIT_AFTER=2
build_core dupe -DFAKE_DUPE
build_core save -DFAKE_WRITE_SAVE
build_core rgb565 -DFAKE_PIXEL_FORMAT=RETRO_PIXEL_FORMAT_RGB565
build_core companion -DFAKE_COMPANION
build_core ext -DFAKE_LIBRETRO_EXT
build_core ext_api2 -DFAKE_LIBRETRO_EXT -DFAKE_LIBRETRO_API=2
build_core ext_nodata -DFAKE_LIBRETRO_EXT -DFAKE_NO_DATA_DIR
build_core ext_api0 -DFAKE_LIBRETRO_EXT -DFAKE_LIBRETRO_API=0
build_core requests -DFAKE_REQUESTS
build_core states -DFAKE_STATES
build_core states_fail -DFAKE_STATES -DFAKE_SERIALIZE_FAIL
build_core states_over -DFAKE_STATES -DFAKE_STATES_SIZE=1200000000   # over SUSANOO_STATE_MAX (1 GiB: a large game's ~760 MB fits)
build_core states_changing -DFAKE_STATES -DFAKE_STATES_SETTABLE
build_core requests_notnow -DFAKE_REQUESTS -DFAKE_REQUEST_CODE=-1
"$cc" "${cflags[@]}" -o "$work/test_host" "$here/test_host.c" "$root/app/src/main/cpp/pk_susanoo.c" \
    "$root/app/src/main/cpp/pk_susanoo_state_file.c" "${ldflags[@]}" -ldl

# A game folder with its Game.ini, a system and a save folder, all in the temp dir.
game="$work/games/Pokemon Test"; sys="$work/system"; sav="$work/saves/Test"
mkdir -p "$game" "$sys" "$sav"
printf '[Game]\nRTP1=Standard\nLibrary=RGSS104E\nScripts=Data/Scripts.rxdata\nTitle=Test\n' > "$game/Game.ini"
pass=0; fail=0
ok() { echo "ok   $*"; pass=$((pass + 1)); }
bad() { echo "FAIL $*"; fail=$((fail + 1)); }
run() { # scenario core-name
    local s="$1" c="$2" log="$work/$1.log"
    rm -f "$log"
    if FAKE_LOG="$log" "$work/test_host" "$s" "$work/$c.so" "$game" "$sys" "$sav" > "$work/$s.out" 2>&1; then
        ok "$s"
    else
        bad "$s"; cat "$work/$s.out" >&2 || true
    fi
}
before="$(cd "$game" && find . -type f | sort)"

run open_run good
grep -qx "init sys=$sys sav=$sav" "$work/open_run.log" && ok "open_run: the core got the system and save folders" || bad "open_run: folders"
grep -q "^load path=$game/Game.ini " "$work/open_run.log" && ok "open_run: the core loaded the Game.ini" || bad "open_run: Game.ini"
grep -qx "pf=1" "$work/open_run.log" && grep -qx "hw=0" "$work/open_run.log" && ok "open_run: XRGB8888 accepted, hardware rendering refused" || bad "open_run: pixel format / hw"
grep -qx "mask=141" "$work/open_run.log" && ok "open_run: the pad mask reached the core" || bad "open_run: pad mask"
grep -qE "^(serialize|unserialize)$" "$work/open_run.log" && bad "open_run: the core's serializer was called while playing" || ok "open_run: no state taken while playing"
u=$(grep -n "^unload$" "$work/open_run.log" | cut -d: -f1); d=$(grep -n "^deinit$" "$work/open_run.log" | cut -d: -f1)
[ -n "$u" ] && [ -n "$d" ] && [ "$u" -lt "$d" ] && ok "open_run: unload before deinit" || bad "open_run: close order"
[ "$before" = "$(cd "$game" && find . -type f | sort)" ] && ok "open_run: the game folder is unchanged" || bad "open_run: the game folder changed"

run missing_file good
run missing_symbol missing
grep -q "missing retro_cheat_set" "$work/missing_symbol.out" && ok "missing_symbol: the host names the missing entry point" || bad "missing_symbol: no message"
run api_mismatch api2
run quit quit
grep -qx "init sys=$sys sav=$sav" "$work/quit.log" && ok "quit: the core's shutdown call is honoured" || bad "quit: log"
run dupe dupe
run single_use good
run close_without_game good
run pixel_format rgb565
grep -qx "pf=0" "$work/pixel_format.log" && ok "pixel_format: a 16-bit picture is refused" || bad "pixel_format: not refused"

run run_one save
[ -f "$sav/Save1.rxdata" ] && ok "save: the core's save went to the save folder" || bad "save: no save in the save folder"
[ "$before" = "$(cd "$game" && find . -type f | sort)" ] && ok "save: nothing written into the game folder" || bad "save: game folder written"

# The companion channel, through the host's pass-through (the fake core's ABI is a test double, see fake_core.c).
run companion_protocol companion
run companion_read companion
run companion_submit companion
build_core nochannel
run companion_absent nochannel

# The engine's data directory: handed before the load, and the game opening whatever the core supports.
run data_handed ext_api2 # the data directory extension is version 2
grep -qx "data_dir /data/user/0/com.pokedaisy.app/files" "$work/data_handed.log" && ok "data_handed: the folder reached the core" || bad "data_handed: no folder in the core"
d=$(grep -n "^data_dir " "$work/data_handed.log" | cut -d: -f1); l=$(grep -n "^load path=" "$work/data_handed.log" | cut -d: -f1)
[ -n "$d" ] && [ -n "$l" ] && [ "$d" -lt "$l" ] && ok "data_handed: before retro_load_game" || bad "data_handed: order"
run data_none ext
grep -q "^data_dir " "$work/data_none.log" && bad "data_none: a folder was handed" || ok "data_none: nothing handed"
run data_no_setter ext_nodata
grep -q "^data_dir " "$work/data_no_setter.log" && bad "data_no_setter: a setter was called" || ok "data_no_setter: nothing handed, the game opens"
grep -q "data dir: this core exports no data directory setter" "$work/data_no_setter.out" && ok "data_no_setter: the notice is logged" || bad "data_no_setter: no notice logged"
run data_bad_version ext # version 1: no data directory extension
grep -q "^data_dir " "$work/data_bad_version.log" && bad "data_bad_version: handed to a core of another version" || ok "data_bad_version: not handed"
run data_too_long ext_api2
grep -q "^data_dir " "$work/data_too_long.log" && bad "data_too_long: a long path was handed" || ok "data_too_long: not handed"

# TURBO: the masks the core saw, 2 frames on and 2 off (the fake logs each distinct mask).
run turbo good
grep -o "mask=[0-9a-f]*" "$work/turbo.log" | tr '\n' ' ' | grep -q "mask=1 mask=0 mask=1 mask=0" && ok "turbo: A pulsed 2 on / 2 off" || { bad "turbo: the pulse pattern"; grep "mask=" "$work/turbo.log" | head -8; }

# The game requests (SAVE NOW): present (the core exports them), answered as the game answers, and absent (hidden).
run requests_present requests
run requests_notnow requests_notnow
run requests_absent good

# Save states: the core's own blob, opaque to the host, with its refusals.
run state_ok states
run state_refusals states
run state_wrong_thread states
run state_size_changes states_changing
run state_zero good            # a core without states
run state_over states_over     # a core asking for more than the host's ceiling
run state_serialize_fail states_fail

# The state file's wrapper (no core): opaque bytes round trip, damage refused, a failed save keeps the old state.
run state_file good
run state_file_damage good
run state_file_keeps_old good

# The pure pacing and zoom maths (no core).
run pace_and_zoom good

# The companion ABI's layout and constants against the AUTHORITATIVE header (Susanoo's susanoo_companion.h), when its
# directory is given: SUSANOO_INCLUDE=<dir>. Without it this check is skipped, and the run says so.
if [ -n "${SUSANOO_INCLUDE:-}" ]; then
    [ -f "$SUSANOO_INCLUDE/susanoo_companion.h" ] || { echo "no susanoo_companion.h in $SUSANOO_INCLUDE" >&2; exit 2; }
    "$cc" -std=c11 -Wall -Wextra -Werror -I"$SUSANOO_INCLUDE" -o "$work/abi_auth" "$here/abi_layout_auth.c"
    "$cc" "${cflags[@]}" -o "$work/abi_host" "$here/abi_layout_host.c"
    # compile only (-c): the prototypes and pointer types must agree with the header; nothing is linked
    "$cc" -std=c11 -Wall -Wextra -Werror -I"$SUSANOO_INCLUDE" -c -o "$work/abi_sigs.o" "$here/abi_signatures.c" \
        && ok "abi: the host's prototypes are the authoritative header's" || bad "abi: a prototype differs from the header"
    "$work/abi_auth" > "$work/abi_auth.txt"
    "$work/abi_host" > "$work/abi_host.txt"
    if diff -u "$work/abi_auth.txt" "$work/abi_host.txt" > "$work/abi.diff"; then
        ok "abi: $(wc -l < "$work/abi_host.txt") layout and constant facts match the authoritative header"
    else
        bad "abi: the host's layouts differ from the authoritative header"; cat "$work/abi.diff" >&2
    fi
else
    echo "skip abi: SUSANOO_INCLUDE unset (the authoritative header was not compared)"
fi

# The preload hand-over (the core's optional extension): the status, and the path reaches the core before the game loads.
run preload_handed ext
grep -q "^preload /data/user/0/com.pokedaisy.app/files/susanoo/preload/pokedaisy_companion.rb$" "$work/preload_handed.log" && ok "preload_handed: the path reached the core" || bad "preload_handed: no path in the core"
p=$(grep -n "^preload " "$work/preload_handed.log" | cut -d: -f1); l=$(grep -n "^load path=" "$work/preload_handed.log" | cut -d: -f1)
[ -n "$p" ] && [ -n "$l" ] && [ "$p" -lt "$l" ] && ok "preload_handed: before retro_load_game" || bad "preload_handed: order"
run preload_none ext
grep -qx "preload (none)" "$work/preload_none.log" && ok "preload_none: the core is told there is none" || bad "preload_none: no clear"
run preload_no_setter good
grep -q "^preload " "$work/preload_no_setter.log" && bad "preload_no_setter: a setter was called" || ok "preload_no_setter: nothing handed, the game opens"
run preload_bad_version ext_api0 # the preload extension is version 1 or later
grep -q "^preload /data" "$work/preload_bad_version.log" && bad "preload_bad_version: handed to a core of another version" || ok "preload_bad_version: not handed"
run preload_too_long ext
grep -q "^preload " "$work/preload_too_long.log" && bad "preload_too_long: a long path was handed" || ok "preload_too_long: not handed"

echo "$pass passed, $fail failed"
[ "$fail" -eq 0 ]
