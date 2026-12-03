// Starting a DS game through TWiLight Menu++ (installed on the console): settings.ini is set to autorun it, then the app
// jumps to TWiLight. pd_twl.c (core) has the text edits.
#ifndef PD_CTR_TWL_H
#define PD_CTR_TWL_H

#include <stdbool.h>
#include <stddef.h>

// At start: puts AUTORUNGAME back if a launch left it changed.
void twl_restore(void);
// Sets up [path] ("sdmc:/...") and jumps to TWiLight Menu++. true = the jump was made (the app must now close); false =
// not done, [why] says so for the player.
bool twl_launch(const char* path, char* why, size_t whyLen);

#endif
