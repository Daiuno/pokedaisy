// TWiLight Menu++'s settings.ini, edited as text so a DS game can be started through it (autorun). Pure C: the 3DS side
// (ctr/twl.c) reads and writes the file and makes the jump; the tests run the transforms on the host.
#ifndef PD_TWL_H
#define PD_TWL_H

#include <stddef.h>

// "sdmc:/roms/nds/X.nds" -> "sd:/roms/nds/X.nds" (TWiLight's own form). false if [path] doesn't start with "sdmc:/".
int pd_twl_rom_path(const char* path, char* out, size_t cap);

// [ini] with [SRLOADER] set to start [romPath] ("sd:/...") by itself: AUTORUNGAME = 1, ROM_PATH, PREVIOUS_USED_DEVICE = 0,
// LAUNCH_TYPE = 1. Every other line stays as it was; a missing key is added at the end of the section. [oldAuto] gets the
// old AUTORUNGAME value ("" = the key wasn't there). Returns the output's length, -1 if [cap] is too small.
int pd_twl_launch_ini(const char* ini, const char* romPath, char* out, size_t cap, char* oldAuto, size_t oldCap);

// [ini] with AUTORUNGAME put back to [oldAuto] ("" = 0).
int pd_twl_restore_ini(const char* ini, const char* oldAuto, char* out, size_t cap);

#endif
