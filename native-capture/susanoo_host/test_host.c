// test_host.c - drives the Susanoo libretro host (app/src/main/cpp/pk_susanoo.c) against a core, one scenario per process
// (the host is single use per process, as the app's activity is). run.sh builds the cores and runs each scenario.
//
//   test_host <scenario> <core.so> <game dir> <system dir> <save dir>
//
// Exit 0 when every check of the scenario holds; the failures are printed.
#include <dlfcn.h>
#include <pthread.h>
#include <stdio.h>
#include <unistd.h>
#include <stdlib.h>
#include <string.h>

#include "pk_susanoo.h"
#include "pk_susanoo_state_file.h"
#include "pk_susanoo_pace.h"
#include "pk_pc_fit.h"

static int failures;

#define CHECK(cond)                                                                                                       \
    do {                                                                                                                  \
        if (!(cond)) {                                                                                                    \
            fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond);                                               \
            failures++;                                                                                                   \
        }                                                                                                                 \
    } while (0)

static int16_t sound[4096];

/* state_wrong_thread: what a call from a thread that isn't the core's answers. */
static size_t wrongThreadSize;
static bool wrongThreadSaved;
static void *stateFromAnotherThread(void *arg) {
    (void) arg;
    wrongThreadSize = susanoo_state_size();
    uint8_t blob[64];
    size_t len = 0;
    wrongThreadSaved = susanoo_state_save(blob, sizeof blob, &len);
    return NULL;
}

int main(int argc, char **argv) {
    if (argc != 6) {
        fprintf(stderr, "usage: %s <scenario> <core.so> <game dir> <system dir> <save dir>\n", argv[0]);
        return 2;
    }
    const char *scenario = argv[1], *core = argv[2], *game = argv[3], *sys = argv[4], *sav = argv[5];
    char ini[1024];
    snprintf(ini, sizeof ini, "%s/Game.ini", game);

    if (!strcmp(scenario, "requests_present")) {
        // The game requests, SAVE NOW's: accepted, pending, answered two frames later; busy while one waits; refused codes.
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_companion_requests_available());
        uint64_t id = 0;
        int32_t code = 99;
        CHECK(susanoo_companion_request(SUSANOO_REQUEST_SAVE, 0, &id) == SUSANOO_REQUEST_OK);
        CHECK(id == 1);
        CHECK(susanoo_companion_request(SUSANOO_REQUEST_SAVE, 0, &id) == SUSANOO_REQUEST_BUSY); // one at a time
        CHECK(susanoo_companion_request_result(id, &code) == SUSANOO_REQUEST_PENDING);
        CHECK(code == 99); // nothing written while pending
        CHECK(susanoo_run(0));
        CHECK(susanoo_companion_request_result(id, &code) == SUSANOO_REQUEST_PENDING);
        CHECK(susanoo_run(0));
        CHECK(susanoo_companion_request_result(id, &code) == SUSANOO_REQUEST_ANSWERED);
        CHECK(code == SUSANOO_ANSWER_OK);
        CHECK(susanoo_companion_request_result(id + 7, &code) == SUSANOO_REQUEST_UNKNOWN_ID);
        CHECK(susanoo_companion_request(7u, 0, &id) == SUSANOO_REQUEST_BAD_CODE); // not a request the protocol has
        CHECK(susanoo_companion_request(SUSANOO_REQUEST_SAVE, 0, NULL) == SUSANOO_REQUEST_BAD_ARG);
        CHECK(susanoo_companion_request_result(id, NULL) == SUSANOO_REQUEST_BAD_ARG);
        // a second request after the first is answered goes through
        CHECK(susanoo_companion_request(SUSANOO_REQUEST_SAVE, 0, &id) == SUSANOO_REQUEST_OK);
        CHECK(id == 2);
        susanoo_close();
        // closed: the requests are gone with the game
        CHECK(!susanoo_companion_requests_available());
        CHECK(susanoo_companion_request(SUSANOO_REQUEST_SAVE, 0, &id) == SUSANOO_READ_NO_COMPANION);
    } else if (!strcmp(scenario, "requests_notnow")) {
        // The core's answer is passed through as it is (here: not now).
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        uint64_t id = 0;
        int32_t code = 99;
        CHECK(susanoo_companion_request(SUSANOO_REQUEST_SAVE, 0, &id) == SUSANOO_REQUEST_OK);
        for (int i = 0; i < 2; i++) CHECK(susanoo_run(0));
        CHECK(susanoo_companion_request_result(id, &code) == SUSANOO_REQUEST_ANSWERED);
        CHECK(code == SUSANOO_ANSWER_NOT_NOW);
        susanoo_close();
    } else if (!strcmp(scenario, "requests_absent")) {
        // A core without the request symbols: the feature is hidden; the channel and the game are unaffected.
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(!susanoo_companion_requests_available());
        uint64_t id = 0;
        int32_t code = 0;
        CHECK(susanoo_companion_request(SUSANOO_REQUEST_SAVE, 0, &id) == SUSANOO_READ_NO_COMPANION);
        CHECK(susanoo_companion_request_result(1, &code) == SUSANOO_READ_NO_COMPANION);
        CHECK(susanoo_running());
        CHECK(susanoo_run(0));
        susanoo_close();
    } else if (!strcmp(scenario, "state_file")) {
        // The state file's wrapper (pk_susanoo_state_file.c): opaque bytes in, the same bytes out, and its refusals.
        char path[1024];
        snprintf(path, sizeof path, "%s/ok.state", sys);
        unsigned char blob[4096];
        for (size_t i = 0; i < sizeof blob; i++) blob[i] = (unsigned char) (i * 31 + 7); // opaque: not text, not zeros
        CHECK(susanoo_state_file_write(path, blob, sizeof blob));
        unsigned char back[4096];
        size_t len = 0;
        CHECK(susanoo_state_file_read(path, back, sizeof back, &len));
        CHECK(len == sizeof blob && memcmp(blob, back, len) == 0);
        // an incompressible blob too (the wrapper must not assume it compresses)
        unsigned char rnd[1024];
        unsigned x = 12345;
        for (int i = 0; i < 1024; i++) { x = x * 1103515245u + 12345u; rnd[i] = (unsigned char) (x >> 16); }
        char rp[1024];
        snprintf(rp, sizeof rp, "%s/rnd.state", sys);
        CHECK(susanoo_state_file_write(rp, rnd, sizeof rnd));
        CHECK(susanoo_state_file_read(rp, back, sizeof back, &len) && len == sizeof rnd && memcmp(rnd, back, len) == 0);
        // a buffer smaller than the blob: refused, and nothing written into it
        memset(back, 0xEE, sizeof back);
        CHECK(!susanoo_state_file_read(path, back, sizeof blob - 1, &len));
        CHECK(back[0] == 0xEE);
        // an empty blob and a path that can't be written: false
        char empty[1024];
        snprintf(empty, sizeof empty, "%s/empty.state", sys);
        CHECK(!susanoo_state_file_write(empty, blob, 0));
        CHECK(!susanoo_state_file_read(empty, back, sizeof back, &len));
        char nodir[1024];
        snprintf(nodir, sizeof nodir, "%s/no/such/dir/x.state", sys);
        CHECK(!susanoo_state_file_write(nodir, blob, 16));
    } else if (!strcmp(scenario, "state_file_damage")) {
        // Only a whole state file is read: a wrong magic or version, a truncated stream, bytes after it, a corrupt stream and a
        // length over the buffer are all refused. The test damages the bytes itself.
        char path[1024];
        snprintf(path, sizeof path, "%s/a.state", sav);
        unsigned char blob[512];
        for (size_t i = 0; i < sizeof blob; i++) blob[i] = (unsigned char) (i * 7 + 1);
        CHECK(susanoo_state_file_write(path, blob, sizeof blob));
        FILE *f = fopen(path, "rb");
        CHECK(f != NULL);
        unsigned char file[8192];
        size_t n = f ? fread(file, 1, sizeof file, f) : 0;
        if (f) fclose(f);
        CHECK(n > 32 && n < sizeof file);
        unsigned char back[512];
        size_t len = 0;
#define REWRITE(mutate) do { \
            unsigned char dmg[8192]; memcpy(dmg, file, n); mutate; \
            char tp[1100]; snprintf(tp, sizeof tp, "%s.dmg", path); FILE *g = fopen(tp, "wb"); \
            bool okw = g && fwrite(dmg, 1, n, g) == n; if (g) fclose(g); \
            CHECK(okw && !susanoo_state_file_read(tp, back, sizeof back, &len)); unlink(tp); } while (0)
        REWRITE(dmg[0] = 'X');       // a wrong magic
        REWRITE(dmg[8] = 9);         // a version this host doesn't read
        REWRITE(dmg[16] = 0xFF);     // a length nothing matches (over the buffer)
        REWRITE(dmg[n - 1] ^= 0xFF); // a corrupt stream (its adler32 no longer fits)
#undef REWRITE
        // a truncated file: every prefix that cuts the stream is refused
        for (size_t cut = 24; cut < n; cut += (n - 24) / 5 + 1) {
            char tp[1100];
            snprintf(tp, sizeof tp, "%s.cut", path);
            FILE *g = fopen(tp, "wb");
            bool okw = g && fwrite(file, 1, cut, g) == cut;
            if (g) fclose(g);
            CHECK(okw && !susanoo_state_file_read(tp, back, sizeof back, &len));
            unlink(tp);
        }
        // bytes after the stream (a damaged file, not a bigger blob)
        {
            char tp[1100];
            snprintf(tp, sizeof tp, "%s.trail", path);
            FILE *g = fopen(tp, "wb");
            bool okw = g && fwrite(file, 1, n, g) == n && fwrite("JUNK", 1, 4, g) == 4;
            if (g) fclose(g);
            CHECK(okw && !susanoo_state_file_read(tp, back, sizeof back, &len));
            unlink(tp);
        }
        // and the good file still reads
        CHECK(susanoo_state_file_read(path, back, sizeof back, &len) && len == sizeof blob && memcmp(blob, back, len) == 0);
    } else if (!strcmp(scenario, "state_file_keeps_old")) {
        // A failed save never replaces or removes the state that is there: the write goes to a temporary and is renamed in.
        char path[1024];
        snprintf(path, sizeof path, "%s/keep.state", sav);
        unsigned char old[256];
        memset(old, 0x11, sizeof old);
        CHECK(susanoo_state_file_write(path, old, sizeof old));
        unsigned char back[256];
        size_t len = 0;
        CHECK(susanoo_state_file_read(path, back, sizeof back, &len) && back[0] == 0x11);
        // a write that can't publish (a path under a file, so its temporary can't be made) leaves the old file alone
        char blocked[1024];
        snprintf(blocked, sizeof blocked, "%s/keep.state/x.state", sav);
        unsigned char next[256];
        memset(next, 0x22, sizeof next);
        CHECK(!susanoo_state_file_write(blocked, next, sizeof next));
        CHECK(susanoo_state_file_read(path, back, sizeof back, &len) && back[0] == 0x11);
    } else if (!strcmp(scenario, "state_ok")) {
        // A core with states: the blob comes back opaque, and a load puts the game where the save was (the fake's frame counter).
        CHECK(susanoo_state_size() == 0); // no game yet
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_state_size() == 0); // opened, but no frame yet: the core's thread is unknown, so nothing is offered
        uint8_t blob[128];
        size_t len = 0;
        CHECK(!susanoo_state_save(blob, sizeof blob, &len)); // no frame yet: the core's thread is unknown
        for (int i = 0; i < 3; i++) CHECK(susanoo_run(0));
        CHECK(susanoo_state_size() == 64);
        memset(blob, 0xAA, sizeof blob);
        CHECK(susanoo_state_save(blob, sizeof blob, &len));
        CHECK(len == 64);
        CHECK(blob[0] != 0xAA); // the core wrote it
        uint8_t copy[64];
        memcpy(copy, blob, sizeof copy);
        for (int i = 0; i < 5; i++) CHECK(susanoo_run(0)); // frame 8
        unsigned w = 0, h = 0;
        CHECK(susanoo_frame(&w, &h)[0] == 8);
        CHECK(susanoo_state_load(copy, sizeof copy)); // back to frame 3
        CHECK(susanoo_run(0));
        CHECK(susanoo_frame(&w, &h)[0] == 4); // 3 restored, then one more
        susanoo_close();
        CHECK(susanoo_state_size() == 0); // closed: nothing to take
    } else if (!strcmp(scenario, "state_refusals")) {
        // Every refusal is a false / 0 with nothing written, and the game keeps running.
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        for (int i = 0; i < 3; i++) CHECK(susanoo_run(0));
        size_t size = susanoo_state_size();
        CHECK(size == 64);
        uint8_t blob[64];
        size_t len = 12345;
        memset(blob, 0x5A, sizeof blob);
        CHECK(!susanoo_state_save(blob, size - 1, &len)); // a buffer one byte short
        CHECK(len == 12345); // nothing written, not even the length
        CHECK(blob[0] == 0x5A); // and the buffer untouched
        CHECK(!susanoo_state_save(NULL, size, &len));
        CHECK(!susanoo_state_save(blob, size, NULL));
        CHECK(susanoo_state_save(blob, size, &len));
        CHECK(!susanoo_state_load(blob, size - 1)); // the blob is opaque: only the core's size is a state it can take
        CHECK(!susanoo_state_load(blob, size + 1));
        CHECK(!susanoo_state_load(NULL, size));
        uint8_t other[64];
        memset(other, 0, sizeof other); // not the core's blob: the core itself refuses it
        CHECK(!susanoo_state_load(other, size));
        CHECK(susanoo_state_load(blob, size));
        CHECK(susanoo_running());
        CHECK(susanoo_run(0)); // the game goes on after every refusal
        susanoo_close();
    } else if (!strcmp(scenario, "state_size_changes")) {
        // libretro doesn't promise a constant retro_serialize_size: a state saved while the core asked for more is still offered
        // at ITS length while the core asks for that much or more, and refused (not trimmed) when the core asks for less.
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        void *lib = dlopen(core, RTLD_NOW | RTLD_LOCAL); // the fake's own size hook, not a libretro entry point
        void (*setSize)(size_t) = lib ? (void (*)(size_t)) dlsym(lib, "fake_states_set_size") : NULL;
        CHECK(setSize != NULL);
        for (int i = 0; i < 3; i++) CHECK(susanoo_run(0));
        CHECK(susanoo_state_size() == 64);
        uint8_t blob[64];
        size_t len = 0;
        CHECK(susanoo_state_save(blob, sizeof blob, &len) && len == 64);
        if (setSize) setSize(128);
        CHECK(susanoo_state_size() == 128); // the query grew
        CHECK(susanoo_state_load(blob, len)); // the older state, at its own length
        if (setSize) setSize(32);
        CHECK(susanoo_state_size() == 32); // the query shrank under the state
        CHECK(!susanoo_state_load(blob, len)); // refused, never trimmed
        if (lib) dlclose(lib);
        susanoo_close();
    } else if (!strcmp(scenario, "state_wrong_thread")) {
        // The state calls belong to the core's thread: another one is refused while the game keeps running.
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        for (int i = 0; i < 3; i++) CHECK(susanoo_run(0));
        pthread_t th;
        CHECK(pthread_create(&th, NULL, stateFromAnotherThread, NULL) == 0);
        pthread_join(th, NULL);
        CHECK(wrongThreadSize == 0);   // the size refused: 0
        CHECK(!wrongThreadSaved);      // and the save refused
        uint8_t blob[64]; // the core's own thread still can
        size_t len = 0;
        CHECK(susanoo_state_save(blob, sizeof blob, &len) && len == 64);
        susanoo_close();
    } else if (!strcmp(scenario, "state_zero")) {
        // A core without states: nothing to take, and the calls say so.
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        for (int i = 0; i < 3; i++) CHECK(susanoo_run(0));
        CHECK(susanoo_state_size() == 0);
        uint8_t blob[64];
        size_t len = 0;
        CHECK(!susanoo_state_save(blob, sizeof blob, &len));
        CHECK(!susanoo_state_load(blob, 0));
        CHECK(susanoo_running());
        CHECK(susanoo_run(0));
        susanoo_close();
    } else if (!strcmp(scenario, "state_over")) {
        // A core asking for more than the host's ceiling: no states, and the calls refuse without allocating anything.
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        for (int i = 0; i < 3; i++) CHECK(susanoo_run(0));
        CHECK(susanoo_state_size() == 0);
        uint8_t blob[8];
        size_t len = 0;
        CHECK(!susanoo_state_save(blob, sizeof blob, &len));
        CHECK(susanoo_running());
        susanoo_close();
    } else if (!strcmp(scenario, "state_serialize_fail")) {
        // The core's own serialize fails: the save is a false (and the length isn't written).
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        for (int i = 0; i < 3; i++) CHECK(susanoo_run(0));
        CHECK(susanoo_state_size() == 64);
        uint8_t blob[64];
        size_t len = 777;
        CHECK(!susanoo_state_save(blob, sizeof blob, &len));
        CHECK(len == 777);
        CHECK(susanoo_running());
        susanoo_close();
    } else if (!strcmp(scenario, "turbo")) {
        // TURBO A: a held A reaches the core as pulses (2 frames on, 2 off), never as one steady hold.
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        susanoo_set_turbo(1u << 0); // A
        for (int i = 0; i < 6; i++) CHECK(susanoo_run(0));
        susanoo_set_turbo(0);
        CHECK(susanoo_run(0));
        susanoo_close();
    } else if (!strcmp(scenario, "pace_and_zoom")) {
        // Pure maths, no core: the pacing (the clock's, FAST FORWARD's) and the zoom crop the picture takes.
        double next = 0;
        CHECK(susanoo_frames_due(1.0, &next, 60.0, 1.0) == 1);      // the first refresh: the frame due now
        CHECK(susanoo_frames_due(1.0, &next, 60.0, 1.0) == 0);      // nothing else due in the same instant
        CHECK(susanoo_frames_due(1.02, &next, 60.0, 1.0) == 1);     // one frame came due in 20 ms
        double ff = 0;
        CHECK(susanoo_frames_due(5.0, &ff, 60.0, 0.0) == SUSANOO_FF_FRAMES_PER_REFRESH); // FF: no waiting
        CHECK(susanoo_frames_due(5.0, &ff, 60.0, 0.0) == SUSANOO_FF_FRAMES_PER_REFRESH); // the same instant again
        // FF off: the clock restarts at once (no debt from FF), one frame, not a burst
        CHECK(susanoo_frames_due(5.001, &ff, 60.0, 1.0) == 1);
        double clock = 5.0;
        CHECK(susanoo_frames_due(5.0, &clock, 60.0, 1.0) == 1);     // the frame due at 5.0
        CHECK(susanoo_frames_due(5.0, &clock, 60.0, 1.0) == 0);     // then none until the next
        CHECK(susanoo_frames_due(20.0, &clock, 60.0, 1.0) == 1);    // a stall of 15 s: restarts, runs one, no catch-up burst
        double x3 = 0;
        int perSecond = 0;
        for (int i = 0; i < 60; i++) perSecond += susanoo_frames_due(9.0 + i / 60.0, &x3, 60.0, 3.0);
        CHECK(perSecond >= 178 && perSecond <= 182);                 // 3x: three game frames a refresh, steady state 180
        double half = 0;
        int perHalf = 0;
        for (int i = 0; i < 60; i++) perHalf += susanoo_frames_due(9.0 + i / 60.0, &half, 60.0, 1.5);
        CHECK(perHalf >= 89 && perHalf <= 91);                       // and 1.5x one and a half
        // zoom: the scale steps past the fit to the next whole number, each level, clamped to the picture
        CHECK(pk_pc_zoom_scale(2.81, 0) == 2.81);
        CHECK(pk_pc_zoom_scale(2.81, 1) == 3.0);
        CHECK(pk_pc_zoom_scale(2.81, 2) == 4.0);
        PkPcCrop c = pk_pc_zoom_crop(320, 240, 1920, 1080, 3.0);
        CHECK(c.sw <= 320 && c.sh <= 240 && c.sx >= 0 && c.sy >= 0);   // a crop inside the picture
        CHECK(c.sx + c.sw <= 320 && c.sy + c.sh <= 240);
        CHECK(c.dw == c.sw * 3 && c.dh == c.sh * 3);                  // whole-number scale: hard pixels
        CHECK(abs((c.dx + c.dw / 2) - 1920 / 2) <= 1); // centred
        printf("%s: ok\n", scenario);
        return failures ? 1 : 0;
    } else if (!strcmp(scenario, "missing_file")) {
        CHECK(!susanoo_open("/nonexistent/libsusanoo_libretro.so", ini, sys, sav, NULL, NULL));
        CHECK(!susanoo_running());
    } else if (!strcmp(scenario, "missing_symbol") || !strcmp(scenario, "api_mismatch")) {
        CHECK(!susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(!susanoo_running());
        // a core that failed to open still uses up this process's one game
        CHECK(!susanoo_open(core, ini, sys, sav, NULL, NULL));
    } else if (!strcmp(scenario, "open_run")) {
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_running());
        unsigned w = 0, h = 0;
        double fps = 0, rate = 0;
        susanoo_av(&w, &h, &fps, &rate);
        CHECK(w == 320 && h == 240);
        CHECK(fps == 60.0);
        CHECK(rate == 32000.0);
        CHECK(susanoo_serialize_size() == 0); // no emulator save states: the size is zero by design
        CHECK(susanoo_frame_serial() == 0);
        CHECK(susanoo_frame(NULL, NULL) == NULL);
        for (int i = 0; i < 3; i++) CHECK(susanoo_run(0x0141)); // B (bit 0), LEFT (6), A (8)
        CHECK(susanoo_running());
        CHECK(susanoo_frame_serial() == 3);
        unsigned fw = 0, fh = 0;
        const uint32_t *pic = susanoo_frame(&fw, &fh);
        CHECK(pic != NULL && fw == 320 && fh == 240);
        // the core writes its frame count into the first pixel (its own pitch, honoured by the host's copy)
        CHECK(pic && pic[0] == 3);
        CHECK(pic && pic[1] == (1u ^ 0 ^ 3)); // x = 1, y = 0 on frame 3
        CHECK(pic && pic[320 + 2] == (unsigned) (2 ^ 1 ^ 3)); // x = 2, y = 1
        // 100 stereo frames a run, the core's level rising each run: 1st run 10, 3rd 30
        size_t got = susanoo_audio_read(sound, 4096);
        CHECK(got == 600);
        CHECK(sound[0] == 10 && sound[1] == 10);
        CHECK(sound[2 * 100] == 20 && sound[2 * 200] == 30);
        CHECK(susanoo_audio_read(sound, 4096) == 0);
        susanoo_close();
        CHECK(!susanoo_running());
    } else if (!strcmp(scenario, "run_one")) {
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_run(0));
        susanoo_close();
    } else if (!strcmp(scenario, "quit")) {
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_run(0));
        CHECK(!susanoo_run(0)); // the core asked to close on frame 2
        CHECK(!susanoo_running());
        CHECK(!susanoo_run(0));
        susanoo_close();
    } else if (!strcmp(scenario, "dupe")) {
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        for (int i = 0; i < 4; i++) CHECK(susanoo_run(0));
        CHECK(susanoo_frame_serial() == 2); // frames 2 and 4 were dupes: the picture stayed
        susanoo_close();
    } else if (!strcmp(scenario, "single_use")) {
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_run(0));
        susanoo_close();
        CHECK(!susanoo_open(core, ini, sys, sav, NULL, NULL)); // the process ends with its game
        CHECK(!susanoo_running());
    } else if (!strcmp(scenario, "close_without_game")) {
        susanoo_close();
        susanoo_close();
        CHECK(!susanoo_running());
    } else if (!strcmp(scenario, "pixel_format")) {
        // the core asked for RGB565 (the log says so): the open still works, the host refused the format
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_run(0));
        susanoo_close();
    } else if (!strcmp(scenario, "companion_protocol")) {
        CHECK(susanoo_companion_protocol() == 0); // no game open: no channel
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_companion_protocol() == 1);
        for (int i = 0; i < 16; i++) CHECK(susanoo_run(0));
        susanoo_close();
        CHECK(susanoo_companion_protocol() == 0); // closed: nothing
    } else if (!strcmp(scenario, "companion_read")) {
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        SusanooCompanionSnapshot snap;
        uint8_t buf[1024];
        CHECK(susanoo_companion_read(0, buf, sizeof buf, &snap) == SUSANOO_READ_NONE); // no frame yet
        for (int i = 0; i < 16; i++) CHECK(susanoo_run(0)); // snapshot 1 at frame 15
        CHECK(susanoo_companion_read(0, buf, 4, &snap) == SUSANOO_READ_TOO_SMALL);
        CHECK(snap.len > 4); // the size needed is reported, nothing copied
        CHECK(susanoo_companion_read(0, buf, sizeof buf, &snap) == SUSANOO_READ_COPIED);
        CHECK(snap.seq == 1 && snap.token == 7 && snap.battle_id == 77);
        CHECK(snap.has_battle == 1 && snap.menu == SUSANOO_MENU_COMMAND && snap.battler == 0);
        CHECK(snap.len > 0 && memcmp(buf, "{\"v\":9", 6) == 0);
        CHECK(susanoo_companion_read(1, buf, sizeof buf, &snap) == SUSANOO_READ_UNCHANGED);
        for (int i = 0; i < 15; i++) CHECK(susanoo_run(0)); // snapshot 2 at frame 30
        CHECK(susanoo_companion_read(1, buf, sizeof buf, &snap) == SUSANOO_READ_COPIED && snap.seq == 2);
        susanoo_close();
    } else if (!strcmp(scenario, "companion_submit")) {
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        for (int i = 0; i < 16; i++) CHECK(susanoo_run(0));
        SusanooCompanionPick pick = {SUSANOO_PICK_ACTION, 2, 0, SUSANOO_MENU_COMMAND, 77, 7};
        CHECK(susanoo_companion_submit(&pick) == 0);          /* the presented context: accepted */
        pick.battle_id = 99;
        CHECK(susanoo_companion_submit(&pick) == SUSANOO_REFUSED_BATTLE_CHANGED); /* another battle: refused */
        pick.battle_id = 77;
        pick.menu = SUSANOO_MENU_FIGHT;
        CHECK(susanoo_companion_submit(&pick) == SUSANOO_REFUSED_MENU_CHANGED); /* the menu moved on */
        pick.menu = SUSANOO_MENU_COMMAND;
        pick.token = 8;
        CHECK(susanoo_companion_submit(&pick) == SUSANOO_REFUSED_INCARNATION); /* the menu incarnation moved on */
        pick.token = 7;
        pick.battler = 1;
        CHECK(susanoo_companion_submit(&pick) == SUSANOO_REFUSED_BATTLER_CHANGED); /* another battler's menu */
        pick.battler = 0;
        pick.token = 7;
        pick.index = 9;
        CHECK(susanoo_companion_submit(&pick) == SUSANOO_REFUSED_BAD_INDEX); /* index out of range */
        SusanooCompanionPick fight = {SUSANOO_PICK_FIGHT, 1, 0, SUSANOO_MENU_COMMAND, 77, 7};
        CHECK(susanoo_companion_submit(&fight) == SUSANOO_REFUSED_WRONG_MENU); /* a move from the command menu */
        susanoo_close();
    } else if (!strcmp(scenario, "companion_absent")) {
        CHECK(susanoo_open(core, ini, sys, sav, NULL, NULL));
        CHECK(susanoo_companion_protocol() == 0);
        SusanooCompanionSnapshot snap;
        uint8_t buf[16];
        CHECK(susanoo_companion_read(0, buf, sizeof buf, &snap) == SUSANOO_READ_NO_COMPANION);
        SusanooCompanionPick pick = {SUSANOO_PICK_ACTION, 0, 0, SUSANOO_MENU_COMMAND, 1, 1};
        CHECK(susanoo_companion_submit(&pick) == SUSANOO_READ_NO_COMPANION);
        susanoo_close();
    } else if (!strncmp(scenario, "preload_", 8)) {
        // The preload hand-over: the status, and that the game opens and plays whatever it is.
        const char *path = "/data/user/0/com.pokedaisy.app/files/susanoo/preload/pokedaisy_companion.rb";
        char longPath[1100];
        memset(longPath, 'a', sizeof longPath - 1);
        longPath[0] = '/';
        longPath[sizeof longPath - 1] = 0;
        const char *use = NULL;
        int expect = SUSANOO_PRELOAD_NOT_REQUESTED;
        if (!strcmp(scenario, "preload_handed")) { use = path; expect = SUSANOO_PRELOAD_HANDED; }
        else if (!strcmp(scenario, "preload_none")) { use = NULL; expect = SUSANOO_PRELOAD_NOT_REQUESTED; }
        else if (!strcmp(scenario, "preload_no_setter")) { use = path; expect = SUSANOO_PRELOAD_NO_SETTER; }
        else if (!strcmp(scenario, "preload_bad_version")) { use = path; expect = SUSANOO_PRELOAD_BAD_VERSION; }
        else if (!strcmp(scenario, "preload_too_long")) { use = longPath; expect = SUSANOO_PRELOAD_PATH_TOO_LONG; }
        else { fprintf(stderr, "unknown scenario %s\n", scenario); return 2; }
        CHECK(susanoo_open(core, ini, sys, sav, use, NULL));
        CHECK(susanoo_preload_status() == expect);
        CHECK(susanoo_running());
        CHECK(susanoo_run(0)); // the game plays with or without its companion
        susanoo_close();
    } else if (!strncmp(scenario, "data_", 5)) {
        // The engine's data directory hand-over: the status, and the game opening whatever it is.
        const char *path = "/data/user/0/com.pokedaisy.app/files";
        char longPath[1100];
        memset(longPath, 'a', sizeof longPath - 1);
        longPath[0] = '/';
        longPath[sizeof longPath - 1] = 0;
        const char *use = path;
        int expect = SUSANOO_DATA_DIR_HANDED;
        if (!strcmp(scenario, "data_none")) { use = NULL; expect = SUSANOO_DATA_DIR_NOT_REQUESTED; }
        else if (!strcmp(scenario, "data_no_setter")) expect = SUSANOO_DATA_DIR_NO_SETTER;
        else if (!strcmp(scenario, "data_bad_version")) expect = SUSANOO_DATA_DIR_BAD_VERSION;
        else if (!strcmp(scenario, "data_too_long")) { use = longPath; expect = SUSANOO_DATA_DIR_PATH_TOO_LONG; }
        else if (strcmp(scenario, "data_handed")) { fprintf(stderr, "unknown scenario %s\n", scenario); return 2; }
        CHECK(susanoo_open(core, ini, sys, sav, NULL, use));
        CHECK(susanoo_data_dir_status() == expect);
        CHECK(susanoo_running());
        CHECK(susanoo_run(0));
        susanoo_close();
    } else {
        fprintf(stderr, "unknown scenario %s\n", scenario);
        return 2;
    }
    if (failures) fprintf(stderr, "%s: %d check(s) failed\n", scenario, failures);
    else printf("%s: ok\n", scenario);
    return failures ? 1 : 0;
}
