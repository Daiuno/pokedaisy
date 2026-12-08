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

void retro_run(void) {
    frames++;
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

size_t retro_serialize_size(void) {
    note("serialize_size");
    return 1024; // the host must not ask for it: its save states are off
}
bool retro_serialize(void *data, size_t size) { note("serialize"); (void) data; (void) size; return false; }
bool retro_unserialize(const void *data, size_t size) { note("unserialize"); (void) data; (void) size; return false; }
void *retro_get_memory_data(unsigned id) { (void) id; return NULL; }
size_t retro_get_memory_size(unsigned id) { (void) id; return 0; }
void retro_cheat_reset(void) {}
void retro_cheat_set(unsigned index, bool enabled, const char *code) { (void) index; (void) enabled; (void) code; }
