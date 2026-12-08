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

/*
 * The companion channel (docs/specs/susanoo-backend.md, "The companion channel"). The core exports it from its own library
 * (susanoo_companion_protocol / _read / _submit); the host resolves them after the core loads, optionally: a core without
 * them still plays, with no companion. The layouts below are the host's copy of the core's ABI. They must match the core's
 * header (crates/susanoo-app/include/susanoo_companion.h, or its successor) field for field; they are not checked against it
 * yet (see the spec's open issues).
 */

/* The header that comes with a snapshot: read atomically with its JSON. menu: SUSANOO_MENU_*. */
typedef struct SusanooCompanionSnapshot {
    uint64_t seq;        /* the snapshot's sequence number; a reader passes the last one it kept */
    uint64_t token;      /* the run's token: a pick names it */
    int64_t battle_id;   /* the battle's id, when has_battle is 1 */
    int32_t battler;     /* the battler whose menu is open (the snapshot's menuBattler), -1 none */
    uint32_t has_battle; /* 1 when the snapshot shows a battle */
    uint32_t menu;       /* SUSANOO_MENU_*: the menu the panel was shown, 0 between menus */
    size_t len;          /* the JSON's length in the caller's buffer */
} SusanooCompanionSnapshot;

/* A typed pick. Every field is the snapshot's the panel read, not the newest one. kind: SUSANOO_PICK_*. */
typedef struct SusanooCompanionPick {
    uint32_t kind;
    int32_t index;
    int32_t battler;
    uint32_t menu;
    int64_t battle_id;
    uint64_t token;
} SusanooCompanionPick;

#define SUSANOO_PICK_ACTION 0u /* command menu: 0 FIGHT, 1 BAG, 2 POKEMON, 3 RUN */
#define SUSANOO_PICK_FIGHT 1u  /* fight menu: move 0..3 */
#define SUSANOO_PICK_SWITCH 2u /* party slot 0..5 */
#define SUSANOO_PICK_BACK 3u   /* fight menu: back to the command menu */

#define SUSANOO_MENU_NONE 0u
#define SUSANOO_MENU_COMMAND 1u
#define SUSANOO_MENU_FIGHT 2u
#define SUSANOO_MENU_PARTY 3u
#define SUSANOO_MENU_BAG 4u

/* Results of the read (the core's): copied, unchanged, too small (the size needed in *len), none, or a host error. */
#define SUSANOO_READ_COPIED 0
#define SUSANOO_READ_UNCHANGED 1
#define SUSANOO_READ_TOO_SMALL 2
#define SUSANOO_READ_NONE (-1)
#define SUSANOO_READ_NO_COMPANION (-50) /* the core exports no companion channel */

/* The protocol the core speaks (1), or 0 when it has no companion channel. */
uint32_t susanoo_companion_protocol(void);

/*
 * Reads the newest snapshot if it is newer than after_seq: its JSON into buf (cap bytes; buf may be null with cap 0 to ask the
 * size), its header into *out. Returns a SUSANOO_READ_* value. Safe from any thread while a game is open.
 */
int32_t susanoo_companion_read(uint64_t after_seq, uint8_t *buf, size_t cap, SusanooCompanionSnapshot *out);

/* Submits a pick; returns the core's result (0 accepted, a negative refusal), or SUSANOO_READ_NO_COMPANION. */
int32_t susanoo_companion_submit(const SusanooCompanionPick *pick);

#endif
