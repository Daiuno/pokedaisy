#ifndef PD_SPRITE_PACK_H
#define PD_SPRITE_PACK_H

#include <stdbool.h>
#include <stddef.h>

// SPRITE PACK: a zip of the makeover's graphics (the app's SpritePack.kt), checked and kept under destRoot.
struct sprite_pack_result {
  int added, kept, refused;
  char made[33];
  char why[160];
  bool ok;
};

// Reads zipPath, checks its manifest and every .bin it carries against it, and installs the known graphics under
// destRoot (rom-art/look's layout). Never leaves a partial file; an unknown path or bad CRC is refused.
bool sprite_pack_install(const char* zipPath, const char* destRoot, struct sprite_pack_result* out);

#endif