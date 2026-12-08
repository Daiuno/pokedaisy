// pk_susanoo.h - the libretro host for the Susanoo PC backend (docs/specs/susanoo-backend.md), with no JNI and no GL:
// the core's life, its picture, its sound and the pad. pk_susanoo_jni.c draws it and hands it to the app; a desktop
// test drives it directly (native-capture/susanoo_host).
//
// One game per process: a Ruby VM is single use, so the first susanoo_open decides, and a second one in the same process
// is refused (the activity runs in its own process and that process ends with its game).
#ifndef PK_SUSANOO_H
#define PK_SUSANOO_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/** Log lines go here (level 0 info, 1 warning, 2 error); the default writes to stderr. */
typedef void (*susanoo_log_fn)(int level, const char *msg);
void susanoo_set_log(susanoo_log_fn fn);

/**
 * Loads the libretro core at [corePath] and the game at [gamePath] (its Game.ini), with [systemDir] and [saveDir] as the
 * core's GET_SYSTEM_DIRECTORY and GET_SAVE_DIRECTORY. False if the core is missing a symbol, the API differs, it won't
 * load the game, or this process already had its game. Pixels: XRGB8888 only, no hardware rendering.
 */
bool susanoo_open(const char *corePath, const char *gamePath, const char *systemDir, const char *saveDir);

/** True while a game is loaded and the core hasn't asked to close. */
bool susanoo_running(void);

/** Runs one frame with [padMask] held (bit = RETRO_DEVICE_ID_JOYPAD_*). False once the core asked to close. */
bool susanoo_run(uint32_t padMask);

/** Frames the core's video callback gave (0 before the first): the picture is [susanoo_frame]'s. */
uint32_t susanoo_frame_serial(void);

/** The last picture, XRGB8888 (0xXXRRGGBB), rows from the top, [w] x [h]; null before a frame. Valid until the next run. */
const uint32_t *susanoo_frame(unsigned *w, unsigned *h);

/** The core's base size and frame rate and sound rate, after a successful open. */
void susanoo_av(unsigned *w, unsigned *h, double *fps, double *sampleRate);

/** Copies up to [samples] queued int16 samples (interleaved stereo) into [dst]; how many (even). */
size_t susanoo_audio_read(int16_t *dst, size_t samples);

/**
 * Save states are not supported yet: always 0, and the core's serializer is never called (the old resume and quick states
 * of the mkxp-z backend are never touched by this one).
 */
size_t susanoo_serialize_size(void);

/** retro_unload_game, retro_deinit, then the library is closed. Safe to call without a game. */
void susanoo_close(void);

#endif
