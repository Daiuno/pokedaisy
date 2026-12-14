/* FF MUSIC STEADY's recorder (pd_ffmusic.h): the app's FfMusicRenderer / M4aSongs / M4aLoopWatch / M4aLoopSplice in C,
 * over a private mGBA session of the same ROM (pk_sound_renderer.c's way: never the player's game, save or video).
 * GPL-3.0 (see NOTICE). */
#include "pd_ffmusic.h"

#include <errno.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#include <mgba/core/blip_buf.h>
#include <mgba/core/config.h>
#include <mgba/core/core.h>
#include <mgba-util/vfs.h>
#include <mgba/internal/arm/arm.h>
#include <mgba/internal/arm/isa-inlines.h>

#include "pk_call.h"

#ifdef _WIN32
#include <windows.h>
#include <direct.h>
typedef CRITICAL_SECTION pd_lock;
static void lock_init(pd_lock* l) { InitializeCriticalSection(l); }
static void lock_on(pd_lock* l) { EnterCriticalSection(l); }
static void lock_off(pd_lock* l) { LeaveCriticalSection(l); }
static void lock_free(pd_lock* l) { DeleteCriticalSection(l); }
static void nap(int ms) { Sleep((DWORD) ms); }
static int make_dir(const char* p) { return _mkdir(p); }
#else
#include <pthread.h>
#include <time.h>
#include <unistd.h>
typedef pthread_mutex_t pd_lock;
static void lock_init(pd_lock* l) { pthread_mutex_init(l, NULL); }
static void lock_on(pd_lock* l) { pthread_mutex_lock(l); }
static void lock_off(pd_lock* l) { pthread_mutex_unlock(l); }
static void lock_free(pd_lock* l) { pthread_mutex_destroy(l); }
static void nap(int ms) {
    struct timespec t = { ms / 1000, (long) (ms % 1000) * 1000000L };
    nanosleep(&t, NULL);
}
static int make_dir(const char* p) { return mkdir(p, 0755); }
#endif

uint32_t pd_ffm_bgm_player(pd_ffm_read_fn read, void* ctx);

#define ROM_BASE 0x08000000u
#define MAX_SONGS 4096
#define ALT (1 << 16)
#define QUEUE 64
#define CAPTURE_SECONDS 100 /* FfMusicCache.CAPTURE_SECONDS */
#define BOOT_FRAMES 300
#define MAX_BOOT_FRAMES 1800
#define START_FRAMES 30
#define SAFE_CALL_FRAMES 60
#define ATTEMPTS 2
#define LOOP_TAIL_SECONDS 3
#define WATCHDOG_FRAMES (60 * (CAPTURE_SECONDS + 5))

/* ---- M4aSongs.locate: m4aSongNumStart by its code, gSongTable from its literal pool ---- */

struct sig {
    const char* pattern;
    int tableLdr, altLdr, viaCall;
    uint32_t headerXor;
    const char* callee;
};
static const struct sig SIGS[] = {
    { "00b581b00004000c6946........00990968........01b001bc0047", 4, -1, 10, 0, "0004400b..4a" },
    { "00b50004074a0849400b401883885900c918890089180a680168101c00f0a2fb", 6, -1, -1, 0, "" },
    { "00b5..4b0004400bc018828853009b18..4a9b000168d058........01bc0047", 2, -1, -1, 0, "" },
    { "00b5..4a03045b0b9b1899884a005218..4992008858..4a416b914202d11968........01bc0047", 2, -1, -1, 0, "" },
    { "000430b5000c002916d0..4d2b685a1c12d02a0000210c3206e00c3213000c3b1b6801315c1c07d08342f6d1"
      "4b005b189b000433eb1802e0..4bc000c31899884a005218..4992008858..4a416b914202d11968........30bc01bc0047",
      0x38, 0x0A, -1, 0, "" },
    { "00b50004..4a..49400b401883885900c918890089180a680168802000064140101c", 6, -1, -1, 0x80000000u, "" },
};

static uint16_t u16(const uint8_t* b, size_t i) { return (uint16_t) (b[i] | b[i + 1] << 8); }
static uint32_t u32(const uint8_t* b, size_t i) {
    return (uint32_t) b[i] | (uint32_t) b[i + 1] << 8 | (uint32_t) b[i + 2] << 16 | (uint32_t) b[i + 3] << 24;
}
static int hexv(char c) { return c >= 'a' ? c - 'a' + 10 : c - '0'; }

static bool match_at(const uint8_t* rom, size_t size, size_t at, const char* p) {
    size_t n = strlen(p) / 2;
    if (at + n > size) return false;
    for (size_t k = 0; k < n; k++) {
        int b = rom[at + k];
        if (p[2 * k] != '.' && (b >> 4) != hexv(p[2 * k])) return false;
        if (p[2 * k + 1] != '.' && (b & 15) != hexv(p[2 * k + 1])) return false;
    }
    return true;
}
static long find_pattern(const uint8_t* rom, size_t size, const char* p) {
    size_t n = strlen(p) / 2;
    int first = hexv(p[0]) << 4 | hexv(p[1]); // every signature starts with a whole byte
    for (size_t i = 0; i + n <= size; i += 2)
        if (rom[i] == first && match_at(rom, size, i, p)) return (long) i;
    return -1;
}
static long callee_of(const uint8_t* rom, size_t size, long fn, const struct sig* s) {
    long at = fn + s->viaCall;
    if (at + 4 > (long) size) return -1;
    int hi = u16(rom, (size_t) at), lo = u16(rom, (size_t) at + 2);
    if (hi >> 11 != 0x1E || lo >> 11 != 0x1F) return -1;
    int off = ((int) ((uint32_t) (hi & 0x7FF) << 21) >> 9) | (lo & 0x7FF) << 1;
    long target = at + 4 + off;
    if (target < 0 || !match_at(rom, size, (size_t) target, s->callee)) return -1;
    return target;
}
static bool literal(const uint8_t* rom, size_t size, long fn, int off, uint32_t* out) {
    if (fn + off + 2 > (long) size) return false;
    int ins = u16(rom, (size_t) (fn + off));
    if (ins >> 11 != 9) return false;
    long addr = ((fn + off + 4) & ~3L) + (ins & 0xFF) * 4;
    if (addr + 4 > (long) size) return false;
    *out = u32(rom, (size_t) addr);
    return true;
}

struct song {
    uint32_t header; // ROM offset
    int id;
};

struct songs {
    uint32_t numStart, table, spin;
    struct song* list; // sorted by header
    int count;
};

static int by_header(const void* a, const void* b) {
    uint32_t x = ((const struct song*) a)->header, y = ((const struct song*) b)->header;
    return x < y ? -1 : x > y;
}

static bool locate(const uint8_t* rom, size_t size, struct songs* out) {
    memset(out, 0, sizeof *out);
    long at = -1;
    const struct sig* s = NULL;
    for (size_t i = 0; i < sizeof SIGS / sizeof *SIGS && at < 0; i++) {
        long f = find_pattern(rom, size, SIGS[i].pattern);
        if (f >= 0 && (SIGS[i].viaCall < 0 || callee_of(rom, size, f, &SIGS[i]) >= 0)) {
            at = f;
            s = &SIGS[i];
        }
    }
    if (at < 0) return false;
    uint32_t table;
    if (!literal(rom, size, s->viaCall < 0 ? at : callee_of(rom, size, at, s), s->tableLdr, &table)) return false;
    if (table < ROM_BASE || table - ROM_BASE >= size) return false;
    size_t t = table - ROM_BASE;
    out->list = calloc(2 * MAX_SONGS, sizeof *out->list);
    if (!out->list) return false;
    int n = 0;
    for (; n < MAX_SONGS && t + n * 8 + 8 <= size; n++) {
        uint32_t header = u32(rom, t + n * 8) ^ s->headerXor;
        if (header < ROM_BASE || header - ROM_BASE >= size) break;
        out->list[out->count++] = (struct song) { header - ROM_BASE, n };
    }
    uint32_t alt;
    if (s->altLdr >= 0 && literal(rom, size, at, s->altLdr, &alt) && alt >= ROM_BASE) {
        size_t e = alt - ROM_BASE;
        for (int k = 0; e + 12 <= size && k < MAX_SONGS; k++, e += 12) {
            uint32_t num = u32(rom, e), header = u32(rom, e + 4);
            if (num == 0xFFFFFFFFu || num > 0xFFFF || header < ROM_BASE || header - ROM_BASE >= size) break;
            out->list[out->count++] = (struct song) { header - ROM_BASE, (int) num | ALT };
        }
    }
    // A header listed twice keeps its first id (the main table's, as M4aSongs' map does): a stable sort.
    for (int i = 1; i < out->count; i++) {
        struct song v = out->list[i];
        int j = i - 1;
        while (j >= 0 && out->list[j].header > v.header) {
            out->list[j + 1] = out->list[j];
            j--;
        }
        out->list[j + 1] = v;
    }
    for (size_t i = 0; i + 2 <= size; i += 2)
        if (rom[i] == 0xFE && rom[i + 1] == 0xE7) {
            out->spin = ROM_BASE + (uint32_t) i;
            break;
        }
    out->numStart = ROM_BASE + (uint32_t) at; // even: pk_call runs it as Thumb
    out->table = table;
    return n > 0;
}

static int song_id(const struct songs* s, uint32_t header) {
    int lo = 0, hi = s->count - 1;
    while (lo <= hi) {
        int mid = (lo + hi) / 2;
        if (s->list[mid].header == header) {
            while (mid > 0 && s->list[mid - 1].header == header) mid--;
            return s->list[mid].id;
        }
        if (s->list[mid].header < header) lo = mid + 1;
        else hi = mid - 1;
    }
    return -1;
}

/* ---- the render session ---- */

struct pd_ffm {
    uint8_t* rom;
    size_t size;
    int rate;
    char dir[900];
    struct songs songs;
    pd_lock lock;
    uint32_t queue[QUEUE];
    int queued;
    uint32_t never[256];
    int nevers;
    volatile int stop;
#ifdef _WIN32
    HANDLE thread;
#else
    pthread_t thread;
#endif
    // the render thread's own
    struct mCore* core;
    struct VFile* vf;
    color_t* video;
    int16_t* buf;      // a recording, interleaved
    size_t bufFrames;  // its room, in stereo frames
    int* frameStart;   // each rendered frame's first stereo frame in buf
};

static int core_read(void* ctx, uint32_t addr, void* out, int n) {
    struct mCore* core = ctx;
    uint8_t* o = out;
    for (int i = 0; i < n; i++) o[i] = (uint8_t) core->busRead8(core, addr + (uint32_t) i);
    return 1;
}
static uint32_t core_key(struct mCore* core) { return pd_ffm_live_key(core_read, core); }

static bool session_open(struct pd_ffm* f) {
    f->vf = VFileFromConstMemory(f->rom, f->size);
    if (!f->vf) return false;
    struct mCore* core = mCoreFindVF(f->vf);
    if (!core || !core->init(core)) {
        if (core) core->deinit(core);
        f->vf->close(f->vf);
        f->vf = NULL;
        return false;
    }
    mCoreInitConfig(core, NULL);
    unsigned w, h;
    core->desiredVideoDimensions(core, &w, &h);
    f->video = calloc((size_t) w * h, sizeof(color_t));
    if (!f->video || !core->loadROM(core, f->vf)) {
        mCoreConfigDeinit(&core->config);
        core->deinit(core);
        f->vf->close(f->vf); // a ROM the core refused stays ours
        free(f->video);
        f->video = NULL;
        f->vf = NULL;
        return false;
    }
    core->setVideoBuffer(core, f->video, w);
    core->setAudioBufferSize(core, 2048);
    blip_set_rates(core->getAudioChannel(core, 0), core->frequency(core), f->rate);
    blip_set_rates(core->getAudioChannel(core, 1), core->frequency(core), f->rate);
    core->reset(core);
    f->core = core;
    return true;
}

static void session_close(struct pd_ffm* f) {
    if (!f->core) return;
    mCoreConfigDeinit(&f->core->config);
    f->core->deinit(f->core); // closes the ROM's VFile
    f->core = NULL;
    f->vf = NULL;
    free(f->video);
    f->video = NULL;
}

/* One frame; its sound appended at buf[*pos] (stereo frames), up to [cap]. Returns the frames it made. */
static int frame(struct pd_ffm* f, int16_t* out, size_t cap) {
    struct mCore* core = f->core;
    core->runFrame(core);
    struct blip_t* l = core->getAudioChannel(core, 0);
    struct blip_t* r = core->getAudioChannel(core, 1);
    int avail = blip_samples_avail(l);
    if (!out) {
        int16_t scratch[2 * 4096];
        while (avail > 0) {
            int n = avail > 4096 ? 4096 : avail;
            blip_read_samples(l, scratch, n, 1);
            blip_read_samples(r, scratch + 1, n, 1);
            avail -= n;
        }
        return 0;
    }
    if ((size_t) avail > cap) avail = (int) cap;
    if (avail > 0) {
        blip_read_samples(l, out, avail, 1);
        blip_read_samples(r, out + 1, avail, 1);
    }
    // what didn't fit is dropped
    int16_t scratch[2 * 1024];
    int rest;
    while ((rest = blip_samples_avail(l)) > 0) {
        int n = rest > 1024 ? 1024 : rest;
        blip_read_samples(l, scratch, n, 1);
        blip_read_samples(r, scratch + 1, n, 1);
    }
    return avail;
}

/* Parks the main loop on the ROM's `b .` (pk_sound_renderer.c's pk_api_sound_park_gba): the VBlank IRQ keeps the
 * sound engine going, the game can't change songs. */
static bool park(struct pd_ffm* f) {
    struct mCore* core = f->core;
    struct ARMCore* cpu = (struct ARMCore*) core->cpu;
    if (!f->songs.spin) return false;
    for (int i = 0; i < 5000000; i++) {
        if ((cpu->privilegeMode == MODE_SYSTEM || cpu->privilegeMode == MODE_USER) && !cpu->cpsr.i && !cpu->halted &&
            (core->busRead16(core, 0x04000208) & 1) && (core->busRead16(core, 0x04000200) & 1) &&
            (core->busRead16(core, 0x04000004) & 8)) {
            cpu->gprs[ARM_PC] = (int32_t) (f->songs.spin & ~1u);
            _ARMSetMode(cpu, MODE_THUMB);
            ThumbWritePC(cpu);
            return true;
        }
        core->step(core);
    }
    return false;
}

static bool force_song(struct pd_ffm* f, int id) {
    const uint32_t args[4] = { (uint32_t) (id & 0xFFFF), (id & ALT) ? 1u : 0u, 0, 0 };
    for (int i = 0; i < SAFE_CALL_FRAMES; i++) {
        if (pk_call(f->core, f->songs.numStart & ~1u, args, NULL)) return true;
        frame(f, NULL, 0);
    }
    return false;
}

/* ---- M4aLoopWatch: the BGM's first track jumping back through a GOTO ---- */

struct loopwatch {
    uint32_t* history; // per frame: the first track's place in its main command stream, 0 = unreadable
    int frames, track, firstGoto, start, end;
};
#define TRACK_COUNT 0x08u
#define TRACKS 0x2Cu
#define TRACK_SIZE 0x50u
#define PATTERN_LEVEL 0x02u
#define CMD_PTR 0x40u
#define PATTERN_STACK 0x44u
#define GOTO_SCAN 128

static int ram(uint32_t a) { return (a >= 0x02000000u && a < 0x02040000u) || (a >= 0x03000000u && a < 0x03008000u); }
static int in_rom(uint32_t a, size_t size) { return a >= ROM_BASE && a - ROM_BASE < size; }

static uint32_t main_pos(struct pd_ffm* f, struct loopwatch* w) {
    struct mCore* core = f->core;
    uint32_t bgm = pd_ffm_bgm_player(core_read, core);
    if (!bgm) return 0;
    uint32_t tracks = core->busRead32(core, bgm + TRACKS);
    if (!ram(tracks)) return 0;
    if (w->track < 0) {
        int count = core->busRead8(core, bgm + TRACK_COUNT);
        if (count > 16) count = 16;
        for (int i = 0; i < count && w->track < 0; i++)
            if (core->busRead8(core, tracks + (uint32_t) i * TRACK_SIZE) & 0x80) w->track = i;
        if (w->track < 0) return 0;
    }
    uint32_t t = tracks + (uint32_t) w->track * TRACK_SIZE;
    uint32_t pos = core->busRead8(core, t + PATTERN_LEVEL) == 0 ? core->busRead32(core, t + CMD_PTR)
                                                               : core->busRead32(core, t + PATTERN_STACK);
    return in_rom(pos, f->size) ? pos : 0;
}

static uint32_t goto_target(struct pd_ffm* f, uint32_t prev, uint32_t now) {
    struct mCore* core = f->core;
    uint8_t b[GOTO_SCAN];
    for (int i = 0; i < GOTO_SCAN; i++) b[i] = (uint8_t) core->busRead8(core, prev + (uint32_t) i);
    for (int i = 0; i + 5 <= GOTO_SCAN; i++) {
        if (b[i] != 0xB2) continue;
        uint32_t p = u32(b, (size_t) i + 1);
        if (in_rom(p, f->size) && p <= now && p < prev + (uint32_t) i) return p;
    }
    return 0;
}

static void watch_frame(struct pd_ffm* f, struct loopwatch* w) {
    int fr = w->frames;
    uint32_t main = main_pos(f, w);
    w->history[w->frames++] = main;
    if (w->end >= 0 || fr == 0) return;
    uint32_t prev = w->history[fr - 1];
    if (!main || !prev || main >= prev) return;
    uint32_t target = goto_target(f, prev, main);
    if (!target) return;
    int crossed = -1;
    for (int i = 0; i < fr; i++)
        if (w->history[i] > target) {
            crossed = i;
            break;
        }
    if (crossed > 0 && w->history[crossed - 1] && w->history[crossed - 1] <= target) {
        w->start = crossed;
        w->end = fr;
    } else if (w->firstGoto >= 0) {
        w->start = w->firstGoto;
        w->end = fr;
    } else {
        w->firstGoto = fr;
    }
}

/* M4aLoopSplice.clip: the loop from a second in, its length tuned to the sample. In stereo frames. */
static bool splice(const int16_t* pcm, int total, int loopStart, int loopEnd, int rate, int* from, int* len) {
    int p0 = loopEnd - loopStart, w = rate / 10, r = rate / 60 * 3;
    if (p0 <= r + w) return false;
    int s = loopStart + rate;
    if (s + p0 + r + w > total) s = total - p0 - r - w;
    if (s < loopStart) return false;
    int best = p0;
    long long bestErr = -1;
    for (int p = p0 - r; p <= p0 + r; p++) {
        long long err = 0;
        for (int i = 0; i < w * 2 && (bestErr < 0 || err < bestErr); i++) {
            long long d = (long long) pcm[s * 2 + i] - pcm[(s + p) * 2 + i];
            err += d * d;
        }
        if (bestErr < 0 || err < bestErr) {
            bestErr = err;
            best = p;
        }
    }
    *from = s;
    *len = best;
    return true;
}

static bool write_clip(struct pd_ffm* f, uint32_t key, const int16_t* intro, int introFrames, const int16_t* loop,
                       int loopFrames) {
    char path[1024], tmp[1040];
    pd_ffm_clip_path(f->dir, key, path, sizeof path);
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    FILE* o = fopen(tmp, "wb");
    if (!o) return false;
    uint8_t head[16] = { 'P', 'D', 'F', 'M' };
    uint32_t v[3] = { (uint32_t) f->rate, (uint32_t) introFrames, (uint32_t) loopFrames };
    memcpy(head + 4, v, 12);
    bool ok = fwrite(head, 1, 16, o) == 16 && fwrite(intro, 4, (size_t) introFrames, o) == (size_t) introFrames &&
              fwrite(loop, 4, (size_t) loopFrames, o) == (size_t) loopFrames;
    if (fclose(o)) ok = false;
    if (ok) {
        remove(path); // Windows' rename won't replace a file
        ok = !rename(tmp, path);
    }
    if (!ok) remove(tmp);
    return ok;
}

static bool clip_there(struct pd_ffm* f, uint32_t key) {
    char path[1024];
    pd_ffm_clip_path(f->dir, key, path, sizeof path);
    struct stat st;
    return !stat(path, &st) && st.st_size > 16;
}

static void never(struct pd_ffm* f, uint32_t key) {
    lock_on(&f->lock);
    if (f->nevers < (int) (sizeof f->never / sizeof *f->never)) f->never[f->nevers++] = key;
    lock_off(&f->lock);
}

enum { REC_CACHED, REC_ENDED, REC_FAILED, REC_STOPPED };

/* FfMusicRenderer.record: the song alone from its first note until its loop is seen (or CAPTURE_SECONDS), cut. */
static int record(struct pd_ffm* f, int id) {
    for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
        if (!force_song(f, id)) return REC_ENDED;
        uint32_t key = 0;
        for (int i = 0; i < START_FRAMES && !key; i++) {
            frame(f, NULL, 0);
            key = core_key(f->core);
        }
        if (!key) return REC_ENDED;
        if (clip_there(f, key)) return REC_CACHED;
        struct loopwatch w = { NULL, 0, -1, -1, -1, -1 };
        uint32_t* history = malloc(sizeof(uint32_t) * (WATCHDOG_FRAMES + 1));
        if (!history) return REC_FAILED;
        w.history = history;
        size_t pos = 0, stopAt = f->bufFrames;
        int frames = 0;
        bool spoiled = false, ended = false;
        while (pos < stopAt && frames < WATCHDOG_FRAMES && !f->stop) {
            f->frameStart[frames++] = (int) pos;
            pos += (size_t) frame(f, f->buf + pos * 2, f->bufFrames - pos);
            uint32_t now = core_key(f->core);
            if (now != key) {
                ended = !now;
                spoiled = true;
                break;
            }
            watch_frame(f, &w);
            if (w.end >= 0 && stopAt == f->bufFrames) {
                size_t tail = pos + (size_t) f->rate * LOOP_TAIL_SECONDS;
                stopAt = tail < f->bufFrames ? tail : f->bufFrames;
            }
        }
        free(history);
        if (f->stop) return REC_STOPPED;
        if (ended) return REC_ENDED;
        if (spoiled) continue;
        if (w.end >= 0) {
            int from, len;
            if (splice(f->buf, (int) pos, f->frameStart[w.start], f->frameStart[w.end], f->rate, &from, &len)) {
                if (!write_clip(f, key, f->buf, from, f->buf + (size_t) from * 2, len)) return REC_FAILED;
                fprintf(stderr, "FF music: recorded song %d as song_%07x, a %.1f s loop\n", id & 0xFFFF, (unsigned) key,
                        (double) len / f->rate);
                return REC_CACHED;
            }
        }
        if (pos >= f->bufFrames) { // no loop seen: kept whole, looped from its top
            if (!write_clip(f, key, f->buf, 0, f->buf, (int) pos)) return REC_FAILED;
            fprintf(stderr, "FF music: recorded song %d as song_%07x, no loop seen\n", id & 0xFFFF, (unsigned) key);
            return REC_CACHED;
        }
    }
    return REC_FAILED;
}

static void run(struct pd_ffm* f) {
    if (!session_open(f)) {
        fprintf(stderr, "FF music: the render session didn't start\n");
        return;
    }
    // Boot past the logos (the sound engine set up), then wait for the game's own music, then park.
    for (int i = 0; i < BOOT_FRAMES && !f->stop; i++) frame(f, NULL, 0);
    for (int i = BOOT_FRAMES; i < MAX_BOOT_FRAMES && !f->stop && !core_key(f->core); i++) frame(f, NULL, 0);
    if (!park(f)) fprintf(stderr, "FF music: couldn't park the render session\n");
    while (!f->stop) {
        uint32_t key = 0;
        bool got = false;
        lock_on(&f->lock);
        if (f->queued) {
            key = f->queue[0];
            memmove(f->queue, f->queue + 1, sizeof(uint32_t) * (size_t) --f->queued);
            got = true;
        }
        lock_off(&f->lock);
        if (!got) {
            nap(20);
            continue;
        }
        if (clip_there(f, key)) continue;
        int id = song_id(&f->songs, key);
        int r = id < 0 ? REC_ENDED : record(f, id);
        if (r == REC_ENDED || r == REC_FAILED) {
            if (id >= 0)
                fprintf(stderr, "FF music: song %d %s - played sped up\n", id & 0xFFFF,
                        r == REC_ENDED ? "ends by itself or didn't start" : "kept getting interrupted");
            never(f, key);
        }
    }
    session_close(f);
}

#ifdef _WIN32
static DWORD WINAPI thread_main(LPVOID p) {
    run(p);
    return 0;
}
#else
static void* thread_main(void* p) {
    run(p);
    return NULL;
}
#endif

static void make_dirs(const char* dir) {
    char p[900];
    snprintf(p, sizeof p, "%s", dir);
    for (char* s = p + 1; *s; s++)
        if (*s == '/' || *s == '\\') {
            char c = *s;
            *s = 0;
            make_dir(p);
            *s = c;
        }
    make_dir(p);
}

struct pd_ffm* pd_ffm_open(const void* rom, size_t size, int rate, const char* dir) {
    if (!rom || size < 0x200 || size > (64u << 20) || rate < 8000 || !dir || !*dir) return NULL;
    struct pd_ffm* f = calloc(1, sizeof *f);
    if (!f) return NULL;
    f->rom = malloc(size);
    if (!f->rom) {
        free(f);
        return NULL;
    }
    memcpy(f->rom, rom, size);
    f->size = size;
    f->rate = rate;
    snprintf(f->dir, sizeof f->dir, "%s", dir);
    if (!locate(f->rom, size, &f->songs)) {
        free(f->songs.list);
        free(f->rom);
        free(f);
        return NULL;
    }
    f->bufFrames = (size_t) rate * CAPTURE_SECONDS;
    f->buf = malloc(f->bufFrames * 4);
    f->frameStart = malloc(sizeof(int) * (WATCHDOG_FRAMES + 1));
    if (!f->buf || !f->frameStart) {
        free(f->buf);
        free(f->frameStart);
        free(f->songs.list);
        free(f->rom);
        free(f);
        return NULL;
    }
    make_dirs(dir);
    lock_init(&f->lock);
#ifdef _WIN32
    f->thread = CreateThread(NULL, 0, thread_main, f, 0, NULL);
    bool started = f->thread != NULL;
#else
    bool started = !pthread_create(&f->thread, NULL, thread_main, f);
#endif
    if (!started) {
        lock_free(&f->lock);
        free(f->buf);
        free(f->frameStart);
        free(f->songs.list);
        free(f->rom);
        free(f);
        return NULL;
    }
    return f;
}

void pd_ffm_close(struct pd_ffm* f) {
    if (!f) return;
    f->stop = 1;
#ifdef _WIN32
    WaitForSingleObject(f->thread, INFINITE);
    CloseHandle(f->thread);
#else
    pthread_join(f->thread, NULL);
#endif
    lock_free(&f->lock);
    free(f->buf);
    free(f->frameStart);
    free(f->songs.list);
    free(f->rom);
    free(f);
}

void pd_ffm_request(struct pd_ffm* f, uint32_t header) {
    if (!f || !header) return;
    lock_on(&f->lock);
    // Out of its old place (if asked before), the oldest ask dropped when full, then first in line: the song heard now.
    int n = 0;
    for (int i = 0; i < f->queued; i++)
        if (f->queue[i] != header) f->queue[n++] = f->queue[i];
    if (n == QUEUE) n--;
    memmove(f->queue + 1, f->queue, sizeof(uint32_t) * (size_t) n);
    f->queue[0] = header;
    f->queued = n + 1;
    lock_off(&f->lock);
}

uint32_t pd_ffm_header_of(struct pd_ffm* f, int id) {
    for (int i = 0; f && i < f->songs.count; i++)
        if (f->songs.list[i].id == id) return f->songs.list[i].header;
    return 0;
}

int pd_ffm_state(struct pd_ffm* f, uint32_t header) {
    if (!f || !header) return -1;
    if (clip_there(f, header)) return 1;
    int r = 0;
    lock_on(&f->lock);
    for (int i = 0; i < f->nevers; i++)
        if (f->never[i] == header) r = -1;
    lock_off(&f->lock);
    if (!r && song_id(&f->songs, header) < 0) r = -1;
    return r;
}
