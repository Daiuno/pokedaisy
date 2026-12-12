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
bool susanoo_open(const char *corePath, const char *gamePath, const char *systemDir, const char *saveDir,
                  const char *preloadPath, const char *dataDir);

/*
 * The preload hand-over (docs/specs/susanoo-backend.md, "The preload"). The core may export two optional entry points,
 * which the host resolves after it loads the core: susanoo_libretro_api_version() (1 for this extension) and
 * susanoo_libretro_set_preload(path). Before retro_load_game the host hands over preloadPath (an app-owned file; NULL means
 * none, and the core is told so only when it speaks the extension). A game still opens whatever the status, with no
 * companion when the hand-over didn't happen. Its status, set by the last susanoo_open:
 */
#define SUSANOO_PRELOAD_NOT_REQUESTED 0  /* no preload named */
#define SUSANOO_PRELOAD_HANDED 1         /* the core's setter took the path, before the game loaded */
#define SUSANOO_PRELOAD_NO_SETTER 2      /* a preload named, but the core exports no setter: game only */
#define SUSANOO_PRELOAD_BAD_VERSION 3    /* the core's extension version is not 1: game only */
#define SUSANOO_PRELOAD_PATH_TOO_LONG 4  /* the path is over SUSANOO_PRELOAD_PATH_MAX: not handed, game only */
#define SUSANOO_PRELOAD_PATH_MAX 1024
int susanoo_preload_status(void);

/*
 * The engine's data directory (docs/specs/susanoo-backend.md, "The engine's data directory"). The core may export
 * susanoo_libretro_set_data_dir(path) beside susanoo_libretro_api_version(); the host resolves it the same optional way and
 * calls it before retro_load_game with an app-owned folder (the app's filesDir), so nothing the engine writes (its path cache,
 * its data) lands in a game's folder. Its status, set by the last susanoo_open:
 */
#define SUSANOO_DATA_DIR_NOT_REQUESTED 0 /* no folder named */
#define SUSANOO_DATA_DIR_HANDED 1        /* the core took it, before the game loaded */
#define SUSANOO_DATA_DIR_NO_SETTER 2     /* the core exports no data directory setter: its files go where it decides */
#define SUSANOO_DATA_DIR_BAD_VERSION 3   /* the core's extension version is not 1 */
#define SUSANOO_DATA_DIR_PATH_TOO_LONG 4 /* the path is over SUSANOO_PRELOAD_PATH_MAX: not handed */
int susanoo_data_dir_status(void);

/**
 * The TURBO buttons' mask (PokeDaisy's TURBO A): pulsed on the host, two game frames on and two off, exactly as the GBA
 * engine pulses GbaInput.turboMask (EmulatorEngine: (frame / 2) % 2 == 0) - a steady hold would give the game one press
 * edge and nothing more. The app sends what it holds as turbo only while that button is actually held, as GbaInput's
 * turboLatch does.
 */
void susanoo_set_turbo(uint32_t mask);

/** The pulse for game frame [frame] (0 based): 1 on frames 0, 1, 4, 5..., 0 on 2, 3, 6, 7... */
static inline int susanoo_turbo_pulse(unsigned long long frame) { return (int) ((frame / 2) % 2 == 0); }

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

/*
 * Real save states, as libretro gives them: the core's own retro_serialize_size / retro_serialize / retro_unserialize, called
 * through the host. The blob is OPAQUE to the host: it is never parsed, trimmed or given a format of its own, so whatever a core
 * writes is what comes back to it, byte for byte. The app's UI does not offer states yet (SusanooCapabilities.SAVE_STATES is
 * false): this is the native bridge only, and nothing outside these calls takes a state.
 *
 * Rules (a refused call returns false / 0, logs why, and touches nothing):
 * - a game has to be open and running;
 * - the call must come from the core's own thread, the one that ran the first frame (libretro's callbacks live there; a call from
 *   another thread would race the VM). It is made between frames, under the lock susanoo_close takes;
 * - the core's size is what counts: 0 (a core without states) is refused, and so is a size over SUSANOO_STATE_MAX.
 */
#define SUSANOO_STATE_MAX (1024u * 1024u * 1024u) /* the largest blob the host accepts, in bytes */

/**
 * The open game's state size (the core's retro_serialize_size), or 0 when there are no states to take here: no game running, a
 * core without states, a size over SUSANOO_STATE_MAX, or a call from a thread that isn't the core's.
 */
size_t susanoo_state_size(void);

/** The old name of [susanoo_state_size] (the quick menu's capability probe); same rules. */
size_t susanoo_serialize_size(void);

/**
 * The game's state into [buf] (at most [cap] bytes), its length into [outLen]: false and nothing written when the game has no
 * states, the buffer is too small, the core refuses, or the call isn't the core's thread. The core's own thread, between frames.
 */
bool susanoo_state_save(void *buf, size_t cap, size_t *outLen);

/**
 * The state in [buf] back into the game, at its own [len] (the length susanoo_state_save returned): the blob is opaque, so the
 * core gets exactly the bytes it wrote. A core's size may change during a run (retro_serialize_size is not promised constant),
 * so [len] at most the current size is accepted; more than the core says it can take now is refused, never trimmed. False on a
 * refusal or when the core doesn't take it. The core's thread, between frames.
 */
bool susanoo_state_load(const void *buf, size_t len);

/**
 * The most bytes [susanoo_state_load] takes now: the core's optional susanoo_libretro_state_load_limit when it is larger than the
 * current size (a compressed state is not the same length every frame), capped at SUSANOO_STATE_MAX; 0 without states.
 */
size_t susanoo_state_load_cap(void);

/** retro_unload_game, retro_deinit, then the library is closed. Safe to call without a game. */
void susanoo_close(void);

/*
 * The companion channel (docs/specs/susanoo-backend.md, "The companion channel"). The core exports it from its own library:
 * susanoo_companion_protocol / _read / _submit, all three or none; the host resolves them after the core loads, and a core
 * without them still plays, with no companion.
 *
 * These layouts are the host's copy of the FINAL ABI: crates/susanoo-app/include/susanoo_companion.h at Susanoo commit
 * ae934bc. Field order, sizes and values are checked against that header by native-capture/susanoo_host/run.sh (set
 * SUSANOO_INCLUDE to the header's directory) and at compile time for 64-bit (static asserts in pk_susanoo.c): the
 * snapshot is 48 bytes and the pick 32 on 64-bit. On a 32-bit build the companion is not used (it returns
 * SUSANOO_READ_NO_COMPANION).
 */

/* The header that comes with a snapshot, written with its JSON by one read. */
typedef struct SusanooCompanionSnapshot {
    uint64_t seq;        /* sequence number: pass it as after_seq for the next read */
    uint64_t token;      /* the menu incarnation: a pick must name it */
    int64_t battle_id;   /* meaningful only when has_battle is 1 */
    size_t len;          /* the JSON's length in bytes */
    int32_t battler;     /* the battler whose menu this is, or SUSANOO_NO_BATTLER */
    uint32_t has_battle; /* 1 when the snapshot shows a battle */
    uint32_t menu;       /* SUSANOO_MENU_* */
} SusanooCompanionSnapshot;

/* A typed pick: what the panel chose, in the snapshot it chose from. */
typedef struct SusanooCompanionPick {
    uint32_t kind;     /* SUSANOO_PICK_* */
    int32_t index;     /* the kind's index (0 for BACK) */
    int32_t battler;   /* as the snapshot said, or SUSANOO_NO_BATTLER */
    uint32_t menu;     /* as the snapshot said: SUSANOO_MENU_COMMAND..BAG */
    int64_t battle_id; /* as the snapshot said */
    uint64_t token;    /* as the snapshot said */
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

#define SUSANOO_NO_BATTLER (-1)

/* susanoo_companion_read results (the core's), and the host's own error. */
#define SUSANOO_READ_COPIED 0      /* buf holds the JSON; the header is the context of exactly those bytes */
#define SUSANOO_READ_UNCHANGED 1   /* nothing newer than after_seq */
#define SUSANOO_READ_TOO_SMALL 2   /* the size needed is in out->len; nothing copied */
#define SUSANOO_READ_NONE (-1)     /* the game has published no snapshot yet */
#define SUSANOO_READ_NO_COMPANION (-50) /* host: the core exports no channel (or this is a 32-bit build) */

/* susanoo_companion_submit refusals (the core's), by name. 0 is accepted. */
#define SUSANOO_SUBMIT_ACCEPTED 0
#define SUSANOO_REFUSED_NO_SNAPSHOT (-20)
#define SUSANOO_REFUSED_STALE (-21)
#define SUSANOO_REFUSED_NO_BATTLE (-22)
#define SUSANOO_REFUSED_BATTLE_CHANGED (-23)
#define SUSANOO_REFUSED_MENU_CHANGED (-24)
#define SUSANOO_REFUSED_WRONG_MENU (-25)
#define SUSANOO_REFUSED_BAD_INDEX (-26)
#define SUSANOO_REFUSED_PROTOCOL (-27)
#define SUSANOO_REFUSED_INCARNATION (-31)
#define SUSANOO_REFUSED_BATTLER_CHANGED (-32)

/*
 * Game requests (SAVE NOW): the core's susanoo_companion_request / susanoo_companion_request_result, resolved separately from
 * the channel's three (a core without them still has its channel). A request is taken by the game on the field; its answer is
 * polled by id. Feature hidden when absent: susanoo_companion_requests_available() is false.
 */
#define SUSANOO_REQUEST_SAVE 1u

/* susanoo_companion_request: 0 accepted (*out_id set); the refusals below. */
#define SUSANOO_REQUEST_OK 0
#define SUSANOO_REQUEST_BAD_ARG (-2)
#define SUSANOO_REQUEST_BAD_CODE (-3)
#define SUSANOO_REQUEST_BUSY (-40)
#define SUSANOO_REQUEST_NO_GAME (-42)

/* susanoo_companion_request_result: 1 pending; 0 answered (*out_code set to one of the below); -41 unknown id. */
#define SUSANOO_REQUEST_PENDING 1
#define SUSANOO_REQUEST_ANSWERED 0
#define SUSANOO_REQUEST_UNKNOWN_ID (-41)
#define SUSANOO_ANSWER_OK 0
#define SUSANOO_ANSWER_NOT_NOW (-1)
#define SUSANOO_ANSWER_UNSUPPORTED (-2)
#define SUSANOO_ANSWER_FAILED (-3)
#define SUSANOO_ANSWER_EXPIRED (-4)

/* The picture the core last handed over, for a save state's thumbnail: its size, then its ARGB words. 0 when the core
 * has no picture yet, or the caller's buffer is smaller than it. */
int32_t susanoo_picture_size(uint32_t *w, uint32_t *h);
int32_t susanoo_picture_pixels(uint32_t *out, size_t cap, uint32_t *w, uint32_t *h);

/* A host-driven fast-forward: draw one step in [present_every], running the rest without a picture (0 turns it off). The
 * game's own loop, its input and its clock still run every step; only the picture is thinned out. -1 when the core has no
 * such export. */
int32_t susanoo_fast(int32_t present_every);

/* More sound than the steps gave: `frames` stereo frames mixed now and queued (the core's susanoo_libretro_audio_more),
 * when the steps fell behind the clock. -1 when the core has no such export; on the frame thread only. */
int32_t susanoo_audio_more(uint32_t frames);

/* Whether the core exports both request symbols (resolved when the core loads). */
bool susanoo_companion_requests_available(void);

/* The core's request calls, through the host (any thread while a game is open); SUSANOO_READ_NO_COMPANION when absent. */
int32_t susanoo_companion_request(uint32_t request, int32_t arg, uint64_t *outId);
int32_t susanoo_companion_request_result(uint64_t id, int32_t *outCode);

/* The protocol this host speaks (SUSANOO_PROTOCOL); the core reports its own with susanoo_companion_protocol(), 0 when it has none. */
#define SUSANOO_PROTOCOL 1u
uint32_t susanoo_companion_protocol(void);

/*
 * Reads the newest snapshot if it is newer than after_seq: its JSON into buf (cap bytes; buf may be null with cap 0 to ask the
 * size), its header into *out. Returns a SUSANOO_READ_* value. Safe from any thread while a game is open.
 */
int32_t susanoo_companion_read(uint64_t after_seq, uint8_t *buf, size_t cap, SusanooCompanionSnapshot *out);

/* Submits a pick; returns the core's result (SUSANOO_SUBMIT_ACCEPTED or a refusal above), or SUSANOO_READ_NO_COMPANION. */
int32_t susanoo_companion_submit(const SusanooCompanionPick *pick);

#endif
