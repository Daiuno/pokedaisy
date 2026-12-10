// fake_core.c - a stand-in libretro core for the Susanoo host's tests (native-capture/susanoo_host/run.sh). It draws a
// picture whose first pixel counts the frames, makes sound, reads the pad, and writes what the host asked of it to the file
// named by FAKE_LOG, so the test can check it. Build variants with -D (see run.sh): FAKE_API (the API version it
// reports), FAKE_QUIT_AFTER (asks to close on that frame), FAKE_DUPE (every other frame is a dupe), FAKE_WRITE_SAVE (writes
// a save file into the save directory on the first frame), FAKE_PIXEL_FORMAT (the picture format it asks for).
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "libretro.h"
#include "pk_susanoo.h"

#ifndef FAKE_PIXEL_FORMAT
#define FAKE_PIXEL_FORMAT RETRO_PIXEL_FORMAT_XRGB8888
#endif

#define W 320
#define H 240
#define PITCH (W * 4 + 16) // a pitch past the row, so the host's copy must honour it

static retro_environment_t env;
static retro_video_refresh_t video;
static retro_audio_sample_batch_t audio_batch;
static retro_input_state_t input_state;
static unsigned frames;
static unsigned lastMask = 0xFFFFFFFFu;
static char buf[PITCH * H];
#ifdef FAKE_COMPANION
static void fakePublish(void);
#endif
static FILE *log_;

static void note(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
static void note(const char *fmt, ...) {
    if (!log_) {
        const char *p = getenv("FAKE_LOG");
        if (!p) return;
        log_ = fopen(p, "a");
        if (!log_) return;
    }
    va_list ap;
    va_start(ap, fmt);
    vfprintf(log_, fmt, ap);
    va_end(ap);
    fputc('\n', log_);
    fflush(log_);
}

unsigned retro_api_version(void) {
#ifdef FAKE_API
    return FAKE_API;
#else
    return RETRO_API_VERSION;
#endif
}

void retro_get_system_info(struct retro_system_info *info) {
    memset(info, 0, sizeof *info);
    info->library_name = "fake";
    info->library_version = "0";
    info->valid_extensions = "ini";
    info->need_fullpath = true;
}

void retro_set_environment(retro_environment_t fn) {
    env = fn;
    // the host must refuse a hardware renderer and a 16-bit picture
    struct retro_hw_render_callback hw = {0};
    note("hw=%d", env(RETRO_ENVIRONMENT_SET_HW_RENDER, &hw) ? 1 : 0);
    enum retro_pixel_format pf = FAKE_PIXEL_FORMAT;
    note("pf=%d", env(RETRO_ENVIRONMENT_SET_PIXEL_FORMAT, &pf) ? 1 : 0);
}

void retro_set_video_refresh(retro_video_refresh_t fn) { video = fn; }
void retro_set_audio_sample(retro_audio_sample_t fn) { (void) fn; }
void retro_set_audio_sample_batch(retro_audio_sample_batch_t fn) { audio_batch = fn; }
void retro_set_input_poll(retro_input_poll_t fn) { (void) fn; }
void retro_set_input_state(retro_input_state_t fn) { input_state = fn; }
void retro_set_controller_port_device(unsigned port, unsigned device) { (void) port; (void) device; }

void retro_init(void) {
    const char *sys = NULL, *sav = NULL;
    env(RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY, &sys);
    env(RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY, &sav);
    note("init sys=%s sav=%s", sys ? sys : "(null)", sav ? sav : "(null)");
}

void retro_deinit(void) {
    note("deinit");
    if (log_) fclose(log_);
    log_ = NULL;
}

void retro_reset(void) {}
unsigned retro_get_region(void) { return RETRO_REGION_NTSC; }

bool retro_load_game(const struct retro_game_info *game) {
    note("load path=%s data=%p", game->path ? game->path : "(null)", (void *) game->data);
    return game->path != NULL;
}

void retro_unload_game(void) { note("unload"); }

#ifdef FAKE_REQUESTS
static void fakeRequestsTick(void);
#endif
void retro_run(void) {
    frames++;
#ifdef FAKE_REQUESTS
    fakeRequestsTick();
#endif
    unsigned mask = input_state ? input_state(0, RETRO_DEVICE_JOYPAD, 0, RETRO_DEVICE_ID_JOYPAD_MASK) : 0;
    if (mask != lastMask) {
        note("mask=%x", mask);
        lastMask = mask;
    }
#ifdef FAKE_WRITE_SAVE
    if (frames == 1) {
        const char *sav = NULL;
        env(RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY, &sav);
        char path[1024];
        snprintf(path, sizeof path, "%s/Save1.rxdata", sav);
        FILE *f = fopen(path, "wb");
        if (f) {
            fputs("save", f);
            fclose(f);
        }
    }
#endif
    for (int y = 0; y < H; y++)
        for (int x = 0; x < W; x++) {
            unsigned v = (x == 0 && y == 0) ? frames : (unsigned) (x ^ y ^ frames);
            memcpy(buf + y * PITCH + x * 4, &v, 4);
        }
#ifdef FAKE_DUPE
    if (frames % 2 == 0) video(NULL, W, H, PITCH); // a dupe: the host keeps the last picture
    else
#endif
    video(buf, W, H, PITCH);
    static int16_t sound[100 * 2];
    for (int i = 0; i < 100; i++) sound[2 * i] = sound[2 * i + 1] = (int16_t) (frames * 10);
    audio_batch(sound, 100);
#ifdef FAKE_QUIT_AFTER
    if (frames == FAKE_QUIT_AFTER) env(RETRO_ENVIRONMENT_SHUTDOWN, NULL);
#endif
#ifdef FAKE_COMPANION
    if (frames % 15 == 0) fakePublish();
#endif
}

void retro_get_system_av_info(struct retro_system_av_info *info) {
    info->geometry.base_width = W;
    info->geometry.base_height = H;
    info->geometry.max_width = W;
    info->geometry.max_height = H;
    info->geometry.aspect_ratio = 4.0f / 3.0f;
    info->timing.fps = 60.0;
    info->timing.sample_rate = 32000.0;
}

/* A core without states (-DFAKE_STATES off, the default): size 0, and the serializer is only ever called on a request. */
/*
 * Save states, opt-in (-DFAKE_STATES): a core that HAS states, whose blob is opaque to the host. It writes a magic and the frame
 * counter, so a load can put the frames back and the test can see it in the picture's first pixel. -DFAKE_STATES_SIZE=<n> makes
 * it ask for another size (a test uses one over the host's ceiling); -DFAKE_SERIALIZE_FAIL makes the serialize fail.
 * Without -DFAKE_STATES the core has none: size 0, as a core without states must report.
 */
#ifdef FAKE_STATES
#ifndef FAKE_STATES_SIZE
#define FAKE_STATES_SIZE 64
#endif
#define FAKE_STATE_MAGIC "FAKESTAT"
#ifdef FAKE_STATES_SETTABLE
static size_t fakeStateSizeNow;
#endif
static size_t fakeStateSize(void) {
#ifdef FAKE_STATES_SETTABLE
    return fakeStateSizeNow; // what the test set (libretro lets a core's size change during a run)
#else
    return (size_t) FAKE_STATES_SIZE;
#endif
}
#ifdef FAKE_STATES_SETTABLE
/* state_size_changes: the test sets what the core reports, as a game's heap growing or shrinking would change it. */
#include <stddef.h>
static size_t fakeStateSizeNow = FAKE_STATES_SIZE;
void fake_states_set_size(size_t n) { fakeStateSizeNow = n; }
#endif
size_t retro_serialize_size(void) {
    note("serialize_size");
    return fakeStateSize();
}
bool retro_serialize(void *data, size_t size) {
    note("serialize");
#ifdef FAKE_SERIALIZE_FAIL
    (void) data;
    (void) size;
    return false;
#else
    if (!data || size != fakeStateSize()) return false;
    memset(data, 0, size);
    memcpy(data, FAKE_STATE_MAGIC, 8);
    memcpy((char *) data + 8, &frames, sizeof(frames) <= size - 8 ? sizeof(frames) : size - 8);
    return true;
#endif
}
bool retro_unserialize(const void *data, size_t size) {
    note("unserialize");
#ifdef FAKE_STATES_SETTABLE
    // A blob of its own saved length is taken while the core's size is at least that (the state's, not the query's, is what
    // counts: libretro hands unserialize the caller's length).
    bool fits = size >= 16 && size <= fakeStateSize();
#else
    bool fits = size == fakeStateSize();
#endif
    if (!data || !fits || memcmp(data, FAKE_STATE_MAGIC, 8) != 0) return false; // another blob: refused
    unsigned f = 0;
    memcpy(&f, (const char *) data + 8, sizeof(f) <= size - 8 ? sizeof(f) : size - 8);
    frames = f;
    return true;
}
#else
size_t retro_serialize_size(void) {
    note("serialize_size");
    return 0; // a core without save states
}
bool retro_serialize(void *data, size_t size) { note("serialize"); (void) data; (void) size; return false; }
bool retro_unserialize(const void *data, size_t size) { note("unserialize"); (void) data; (void) size; return false; }
#endif
void *retro_get_memory_data(unsigned id) { (void) id; return NULL; }
size_t retro_get_memory_size(unsigned id) { (void) id; return 0; }
void retro_cheat_reset(void) {}
void retro_cheat_set(unsigned index, bool enabled, const char *code) { (void) index; (void) enabled; (void) code; }

/*
 * TEST DOUBLE for the companion channel (the expected ABI: susanoo_companion_protocol / _read / _submit, with the field
 * names of pk_susanoo.h). It stands in for the Susanoo core's channel only to exercise the host's plumbing and the
 * pick checks; it is not the core's implementation. One battle (id 77, token 7) whose command menu is open.
 */
#ifdef FAKE_COMPANION
#include <stdint.h>
#define FAKE_TOKEN 7u
#define FAKE_BATTLE 77
static uint64_t snapSeq;
static char snapJson[512];
static size_t snapLen;
static uint32_t snapMenu = SUSANOO_MENU_COMMAND;

static void fakePublish(void) {
    snapSeq++;
    snapLen = (size_t) snprintf(snapJson, sizeof snapJson,
                                "{\"v\":9,\"frame\":%u,\"battle\":{\"menu\":\"command\",\"menuBattler\":0}}", frames);
}

uint32_t susanoo_companion_protocol(void) { return 1; }

int32_t susanoo_companion_read(uint64_t after, uint8_t *buf, size_t cap, SusanooCompanionSnapshot *out) {
    if (snapSeq == 0) return SUSANOO_READ_NONE;
    if (snapSeq <= after) return SUSANOO_READ_UNCHANGED;
    out->seq = snapSeq;
    out->token = FAKE_TOKEN;
    out->battle_id = FAKE_BATTLE;
    out->battler = 0;
    out->has_battle = 1;
    out->menu = snapMenu;
    out->len = snapLen;
    if (cap < snapLen) return SUSANOO_READ_TOO_SMALL;
    memcpy(buf, snapJson, snapLen);
    return SUSANOO_READ_COPIED;
}

int32_t susanoo_companion_submit(const SusanooCompanionPick *pick) {
    if (snapSeq == 0) return SUSANOO_REFUSED_NO_SNAPSHOT;
    if (pick->token != FAKE_TOKEN) return SUSANOO_REFUSED_INCARNATION;  /* the menu incarnation moved on */
    if (pick->battler != 0) return SUSANOO_REFUSED_BATTLER_CHANGED;     /* another battler's menu */
    if (pick->battle_id != FAKE_BATTLE) return SUSANOO_REFUSED_BATTLE_CHANGED;
    if (pick->menu != snapMenu) return SUSANOO_REFUSED_MENU_CHANGED;
    int allowed = (pick->kind == SUSANOO_PICK_ACTION || pick->kind == SUSANOO_PICK_SWITCH) ? snapMenu == SUSANOO_MENU_COMMAND
                  : snapMenu == SUSANOO_MENU_FIGHT;
    if (!allowed) return SUSANOO_REFUSED_WRONG_MENU;
    if (pick->kind == SUSANOO_PICK_ACTION && (pick->index < 0 || pick->index > 3)) return SUSANOO_REFUSED_BAD_INDEX;
    if (pick->kind == SUSANOO_PICK_FIGHT && (pick->index < 0 || pick->index > 3)) return SUSANOO_REFUSED_BAD_INDEX;
    if (pick->kind == SUSANOO_PICK_SWITCH && (pick->index < 0 || pick->index > 5)) return SUSANOO_REFUSED_BAD_INDEX;
    note("pick kind=%u index=%d battler=%d battle=%lld", pick->kind, pick->index, pick->battler, (long long) pick->battle_id);
    return 0;
}
#endif

/*
 * TEST DOUBLE for the core's preload extension (susanoo_libretro_api_version / susanoo_libretro_set_preload, the final
 * names). Built with -DFAKE_LIBRETRO_EXT; FAKE_LIBRETRO_API sets the version it reports (default 1). Its setter writes the
 * path to the log, so the test can check it arrives before retro_load_game.
 */
#ifdef FAKE_LIBRETRO_EXT
#ifndef FAKE_LIBRETRO_API
#define FAKE_LIBRETRO_API 1
#endif
uint32_t susanoo_libretro_api_version(void) { return FAKE_LIBRETRO_API; }
void susanoo_libretro_set_preload(const char *path) { note("preload %s", path ? path : "(none)"); }
#ifndef FAKE_NO_DATA_DIR
void susanoo_libretro_set_data_dir(const char *path) { note("data_dir %s", path ? path : "(none)"); }
#endif
#endif

/*
 * TEST DOUBLE for the game requests (susanoo_companion_request / _request_result, the final names). Built with
 * -DFAKE_REQUESTS; the answer the game gives is FAKE_REQUEST_CODE (default 0 = ok). A request is answered two frames later,
 * as a game does on the field. One request at a time: a second while one is pending is busy.
 */
#ifdef FAKE_REQUESTS
#ifndef FAKE_REQUEST_CODE
#define FAKE_REQUEST_CODE 0
#endif
static uint64_t reqLast = 0;     /* the id given last */
static int reqPending = 0;       /* a request is waiting for the game */
static int reqAge = 0;           /* frames since it was made */
static int32_t reqAnswer = 0;    /* the answer of reqLast, once answered */
static int reqAnswered = 0;

int32_t susanoo_companion_request(uint32_t request, int32_t arg, uint64_t *out_id) {
    (void) arg;
    if (!out_id) return -2;
    if (request != 1u) return -3;
    if (reqPending) return -40;
    reqLast++;
    reqPending = 1;
    reqAge = 0;
    reqAnswered = 0;
    *out_id = reqLast;
    note("request %u id %llu", (unsigned) request, (unsigned long long) reqLast);
    return 0;
}

int32_t susanoo_companion_request_result(uint64_t id, int32_t *out_code) {
    if (!out_code) return -2;
    if (reqPending && id == reqLast) return 1;          /* pending */
    if (reqAnswered && id == reqLast) {
        *out_code = reqAnswer;
        return 0;
    }
    return -41;                                          /* unknown */
}

/* Called by retro_run: the game takes a pending request on the field and answers it after two frames. */
static void fakeRequestsTick(void) {
    if (!reqPending) return;
    if (++reqAge < 2) return;
    reqPending = 0;
    reqAnswered = 1;
    reqAnswer = FAKE_REQUEST_CODE;
}
#endif
