// pk_susanoo.c - the libretro host for the Susanoo PC backend (pk_susanoo.h). Pure C: no JNI, no GL, no Android headers.
//
// The core's contract (docs/specs/susanoo-backend.md): it exports the standard libretro entry points below, takes the
// Game.ini as its game (info.path, no data), draws XRGB8888 in software, sends its sound as int16 stereo batches, reads
// the RetroPad from the joypad callback, and keeps its saves in GET_SAVE_DIRECTORY, never beside the game. Save states are the
// core's own blob, opaque here (see susanoo_state_size / _save / _load): nothing in this host parses it.
#include "pk_susanoo.h"

#include <dlfcn.h>
#include <pthread.h>
#include <stddef.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "libretro.h"

// The entry points a core must export (the libretro frontend's list, plus the rest of the standard set a frontend
// calls). A core missing one is refused before anything runs.
static struct {
    unsigned (*api_version)(void);
    void (*get_system_info)(struct retro_system_info *);
    void (*init)(void), (*deinit)(void), (*run)(void), (*reset)(void), (*unload)(void);
    void (*set_env)(retro_environment_t), (*set_video)(retro_video_refresh_t), (*set_audio)(retro_audio_sample_t),
        (*set_audio_batch)(retro_audio_sample_batch_t), (*set_poll)(retro_input_poll_t), (*set_state)(retro_input_state_t);
    bool (*load)(const struct retro_game_info *);
    void (*av)(struct retro_system_av_info *);
    unsigned (*region)(void);
    void (*cheat_reset)(void);
    void (*cheat_set)(unsigned, bool, const char *);
    size_t (*ser_size)(void);
    bool (*ser)(void *, size_t), (*unser)(const void *, size_t);
} core;

#define MAX_SIDE 4096u
#define AUDIO_CAP (48000 * 2) // interleaved int16: a second of stereo at 48 kHz

static susanoo_log_fn logFn;
static void *lib;
static bool used;   // a core was opened in this process: the next game needs a new process
static bool loaded; // retro_init ran and the game loaded
static volatile bool running, quit;
// The core's own thread: the one that ran the first frame (libretro's callbacks and the VM live there, so the state calls must
// come from it, between frames). Set on that frame, cleared with the game.
static pthread_t frameThread;
static bool haveFrameThread;
static char systemDir[512], saveDir[512];
static unsigned baseW, baseH;
static double fps = 60.0, sampleRate = 48000.0;
static volatile uint32_t padMask;
static volatile uint32_t turboMask; // TURBO's buttons: pulsed in susanoo_run
static uint64_t framesRun;          // game frames run: the TURBO pulse's clock

static uint32_t *frame;      // the last picture, w * h XRGB8888 pixels
static unsigned frameW, frameH, frameCap;
static uint32_t serial;

// The companion channel's optional entry points (pk_susanoo.h), from the core's library; null when it has none.
static uint32_t (*companionProtocolFn)(void);
static int32_t (*companionReadFn)(uint64_t, uint8_t *, size_t, SusanooCompanionSnapshot *);
static int32_t (*companionSubmitFn)(const SusanooCompanionPick *);
static int32_t (*companionRequestFn)(uint32_t, int32_t, uint64_t *);
static int32_t (*companionRequestResultFn)(uint64_t, int32_t *);
/* Optional: the largest blob the core takes back (a compressed state's size changes frame to frame). NULL = the size. */
static size_t (*stateLoadLimitFn)(void);
// The host-driven fast-forward (one drawn step in N), when the core has it.
static int32_t (*fastFn)(int32_t);
static int32_t (*audioMoreFn)(uint32_t);
// Companion calls (any thread) hold the read side; closing the core takes the write side, so no call reaches a closed core.
static pthread_rwlock_t companionLock = PTHREAD_RWLOCK_INITIALIZER;

static int16_t audioRing[AUDIO_CAP];
static size_t audioHead, audioLen;

static void defaultLog(int level, const char *msg) {
    fprintf(stderr, "susanoo %s: %s\n", level >= 2 ? "error" : level == 1 ? "warn" : "info", msg);
}

static void say(int level, const char *fmt, ...) {
    char buf[512];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof buf, fmt, ap);
    va_end(ap);
    (logFn ? logFn : defaultLog)(level, buf);
}

void susanoo_set_log(susanoo_log_fn fn) { logFn = fn; }

static void coreLog(enum retro_log_level level, const char *fmt, ...) {
    if (level < RETRO_LOG_WARN) return; // the core's debug level traces every call
    char buf[16384];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof buf, fmt, ap);
    va_end(ap);
    for (const char *line = buf; *line;) {
        size_t n = strcspn(line, "\n");
        if (n > 470) n = 470;
        if (n) say(level >= RETRO_LOG_ERROR ? 2 : 1, "core: %.*s", (int) n, line);
        line += n;
        if (*line == '\n') line++;
    }
}

static bool environment(unsigned cmd, void *data) {
    switch (cmd & 0xFFFF) {
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
        ((struct retro_log_callback *) data)->log = coreLog;
        return true;
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        *(const char **) data = systemDir;
        return true;
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
        *(const char **) data = saveDir;
        return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
        return *(enum retro_pixel_format *) data == RETRO_PIXEL_FORMAT_XRGB8888;
    case RETRO_ENVIRONMENT_SET_HW_RENDER:
        return false; // software pictures only
    case RETRO_ENVIRONMENT_GET_CAN_DUPE:
        *(bool *) data = true;
        return true;
    case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE:
        *(int *) data = 3;
        return true;
    case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
        return true; // the joypad callback answers RETRO_DEVICE_ID_JOYPAD_MASK too
    case RETRO_ENVIRONMENT_GET_LANGUAGE:
        *(unsigned *) data = RETRO_LANGUAGE_ENGLISH;
        return true;
    case RETRO_ENVIRONMENT_GET_TARGET_REFRESH_RATE:
        *(float *) data = (float) fps;
        return true;
    case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
    case RETRO_ENVIRONMENT_SET_GEOMETRY:
    case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
    case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
    case RETRO_ENVIRONMENT_SET_VARIABLES:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
    case RETRO_ENVIRONMENT_SET_MESSAGE_EXT:
    case RETRO_ENVIRONMENT_SET_MESSAGE:
        return true; // no options yet: the core's defaults stand
    case RETRO_ENVIRONMENT_GET_VARIABLE:
        ((struct retro_variable *) data)->value = NULL;
        return false;
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
        *(bool *) data = false;
        return true;
    case RETRO_ENVIRONMENT_SHUTDOWN:
        say(0, "the game asked to close");
        quit = true;
        return true;
    default:
        return false;
    }
}

static void video(const void *data, unsigned w, unsigned h, size_t pitch) {
    if (!data) return; // a dupe: the last picture stands
    if (w == 0 || h == 0 || w > MAX_SIDE || h > MAX_SIDE) return;
    size_t n = (size_t) w * h;
    if (n > frameCap) {
        uint32_t *grown = realloc(frame, n * sizeof *grown);
        if (!grown) return;
        frame = grown;
        frameCap = (unsigned) n;
    }
    const uint8_t *src = data;
    for (unsigned y = 0; y < h; y++, src += pitch) memcpy(frame + (size_t) y * w, src, (size_t) w * 4);
    frameW = w;
    frameH = h;
    serial++;
}

/* The picture's size, for a save state's thumbnail: 0 when the core has none yet. */
int32_t susanoo_picture_size(uint32_t *w, uint32_t *h) {
    if (!w || !h || !frame || frameW == 0 || frameH == 0) return 0;
    *w = frameW;
    *h = frameH;
    return 1;
}

/* The picture the core last handed over as ARGB words (w*h of them, `cap` available): its length, or 0. */
int32_t susanoo_picture_pixels(uint32_t *out, size_t cap, uint32_t *w, uint32_t *h) {
    if (!out || !w || !h || !frame || frameW == 0 || frameH == 0) return 0;
    size_t n = (size_t) frameW * (size_t) frameH;
    if (n > cap) return 0;
    for (size_t i = 0; i < n; i++) {
        /* The frontend hands XRGB8888; an Android bitmap wants opaque alpha. */
        out[i] = 0xff000000u | (frame[i] & 0x00ffffffu);
    }
    *w = frameW;
    *h = frameH;
    return (int32_t) n;
}

static void pushSamples(const int16_t *s, size_t n) {
    for (size_t i = 0; i < n; i++) {
        if (audioLen == AUDIO_CAP) { // the device fell behind: drop the oldest
            audioHead = (audioHead + 1) % AUDIO_CAP;
            audioLen--;
        }
        audioRing[(audioHead + audioLen) % AUDIO_CAP] = s[i];
        audioLen++;
    }
}

static void audioOne(int16_t l, int16_t r) {
    int16_t s[2] = {l, r};
    pushSamples(s, 2);
}

static size_t audioBatch(const int16_t *d, size_t frames) {
    pushSamples(d, frames * 2);
    return frames;
}

static void poll(void) {}

static int16_t inputState(unsigned port, unsigned device, unsigned index, unsigned id) {
    (void) index;
    if (port != 0 || device != RETRO_DEVICE_JOYPAD) return 0;
    uint32_t mask = padMask;
    if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t) mask;
    return id < 32 ? (int16_t) ((mask >> id) & 1) : 0;
}

// Releases what [susanoo_open] took, in the order a core needs: unload, deinit, then the library.
static void teardown(void) {
    if (loaded) {
        core.unload();
        core.deinit();
    }
    loaded = false;
    running = false;
    if (lib) dlclose(lib);
    lib = NULL;
}

static int preloadStatus = SUSANOO_PRELOAD_NOT_REQUESTED;
static int dataDirStatus = SUSANOO_DATA_DIR_NOT_REQUESTED;
/* The core's extension version, read once per load: -2 not asked yet, -1 no extension. */
static int extVersion = -2;

int susanoo_preload_status(void) { return preloadStatus; }

int susanoo_data_dir_status(void) { return dataDirStatus; }

/* susanoo_libretro_api_version() of the loaded core: 1 for the extension, -1 when it has none. */
static int extensionVersion(void) {
    if (extVersion == -2) {
        uint32_t (*version)(void) = (uint32_t (*)(void)) dlsym(lib, "susanoo_libretro_api_version");
        extVersion = version ? (int) version() : -1;
    }
    return extVersion;
}

/*
 * The preload hand-over (pk_susanoo.h): only through the core's own extension, and only before retro_load_game. A missing or
 * unknown extension never fails the open; it is reported by the status.
 */
static void handPreload(const char *path) {
    void (*setPreload)(const char *) = (void (*)(const char *)) dlsym(lib, "susanoo_libretro_set_preload");
    int version = extensionVersion();
    if (!path) {
        if (version >= 1 && setPreload) setPreload(NULL); // clear: only a core that speaks the extension
        preloadStatus = SUSANOO_PRELOAD_NOT_REQUESTED;
        return;
    }
    if (strlen(path) >= SUSANOO_PRELOAD_PATH_MAX) {
        say(1, "preload: the path is too long: the game runs without its companion");
        preloadStatus = SUSANOO_PRELOAD_PATH_TOO_LONG;
        return;
    }
    if (version < 0 || !setPreload) {
        say(1, "preload: this core exports no preload setter: the game runs without its companion");
        preloadStatus = SUSANOO_PRELOAD_NO_SETTER;
        return;
    }
    if (version < 1) {
        say(1, "preload: the core speaks another preload extension version: the game runs without its companion");
        preloadStatus = SUSANOO_PRELOAD_BAD_VERSION;
        return;
    }
    setPreload(path);
    preloadStatus = SUSANOO_PRELOAD_HANDED;
    say(0, "preload: handed to the core before the game loads");
}

/*
 * The engine's data directory (pk_susanoo.h): the app's own folder, so what the engine writes (its path cache, its data)
 * never lands in a game's. Optional, like the preload: without the setter the game still opens and plays, and the notice says
 * the engine may write elsewhere.
 */
static void handDataDir(const char *path) {
    void (*setDataDir)(const char *) = (void (*)(const char *)) dlsym(lib, "susanoo_libretro_set_data_dir");
    int version = extensionVersion();
    if (!path) return; // nothing named: the core's own choice stands
    if (strlen(path) >= SUSANOO_PRELOAD_PATH_MAX) {
        say(1, "data dir: the path is too long: the engine's files go where it decides (not into the game's folder, if it can)");
        dataDirStatus = SUSANOO_DATA_DIR_PATH_TOO_LONG;
        return;
    }
    if (version < 0 || !setDataDir) {
        say(1, "data dir: this core exports no data directory setter: its files may be written under the game's folder");
        dataDirStatus = SUSANOO_DATA_DIR_NO_SETTER;
        return;
    }
    if (version < 2) {
        say(1, "data dir: this core is older than the data directory extension: its files go where it decides");
        dataDirStatus = SUSANOO_DATA_DIR_BAD_VERSION;
        return;
    }
    setDataDir(path);
    dataDirStatus = SUSANOO_DATA_DIR_HANDED;
    say(0, "data dir: %s, handed to the core before the game loads", path);
}

bool susanoo_open(const char *corePath, const char *gamePath, const char *sysDir, const char *sav, const char *preloadPath,
                  const char *dataDir) {
    preloadStatus = SUSANOO_PRELOAD_NOT_REQUESTED;
    dataDirStatus = SUSANOO_DATA_DIR_NOT_REQUESTED;
    extVersion = -2;
    if (used) {
        say(2, "a game already ran in this process: the Ruby VM is single use, the process must end first");
        return false;
    }
    used = true; // any attempt counts, so a failed core doesn't leave a second try in this process
    if (!corePath || !gamePath || !sysDir || !sav) return false;
    snprintf(systemDir, sizeof systemDir, "%s", sysDir);
    snprintf(saveDir, sizeof saveDir, "%s", sav);

    lib = dlopen(corePath, RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        say(2, "core: cannot open it");
        return false;
    }
#define SYM(field, name)                                                                                              \
    if (!(*(void **) &core.field = dlsym(lib, name))) {                                                                \
        say(2, "core: missing " name);                                                                                 \
        dlclose(lib);                                                                                                  \
        lib = NULL;                                                                                                    \
        return false;                                                                                                  \
    }
    SYM(api_version, "retro_api_version") SYM(get_system_info, "retro_get_system_info")
    SYM(init, "retro_init") SYM(deinit, "retro_deinit") SYM(run, "retro_run") SYM(reset, "retro_reset")
    SYM(unload, "retro_unload_game") SYM(set_env, "retro_set_environment") SYM(set_video, "retro_set_video_refresh")
    SYM(set_audio, "retro_set_audio_sample") SYM(set_audio_batch, "retro_set_audio_sample_batch")
    SYM(set_poll, "retro_set_input_poll") SYM(set_state, "retro_set_input_state") SYM(load, "retro_load_game")
    SYM(av, "retro_get_system_av_info") SYM(region, "retro_get_region") SYM(cheat_reset, "retro_cheat_reset")
    SYM(cheat_set, "retro_cheat_set") SYM(ser_size, "retro_serialize_size") SYM(ser, "retro_serialize")
    SYM(unser, "retro_unserialize")
#undef SYM
    if (core.api_version() != RETRO_API_VERSION) {
        say(2, "core: a different libretro API version");
        dlclose(lib);
        lib = NULL;
        return false;
    }
    struct retro_system_info info = {0};
    core.get_system_info(&info);
    say(0, "core %s %s", info.library_name ? info.library_name : "?", info.library_version ? info.library_version : "?");

    stateLoadLimitFn = (size_t (*)(void)) dlsym(lib, "susanoo_libretro_state_load_limit");
    fastFn = (int32_t (*)(int32_t)) dlsym(lib, "susanoo_libretro_fast");
    audioMoreFn = (int32_t (*)(uint32_t)) dlsym(lib, "susanoo_libretro_audio_more");
    pthread_rwlock_wrlock(&companionLock);
    companionProtocolFn = (uint32_t (*)(void)) dlsym(lib, "susanoo_companion_protocol");
    companionReadFn = (int32_t (*)(uint64_t, uint8_t *, size_t, SusanooCompanionSnapshot *)) dlsym(lib, "susanoo_companion_read");
    companionSubmitFn = (int32_t (*)(const SusanooCompanionPick *)) dlsym(lib, "susanoo_companion_submit");
    if (!companionProtocolFn || !companionReadFn || !companionSubmitFn) { // all three, or none
        companionProtocolFn = NULL;
        companionReadFn = NULL;
        companionSubmitFn = NULL;
    }
    // The game requests: both or neither, resolved on their own (a core may have the channel without them).
    companionRequestFn = (int32_t (*)(uint32_t, int32_t, uint64_t *)) dlsym(lib, "susanoo_companion_request");
    companionRequestResultFn = (int32_t (*)(uint64_t, int32_t *)) dlsym(lib, "susanoo_companion_request_result");
    if (!companionRequestFn || !companionRequestResultFn) {
        companionRequestFn = NULL;
        companionRequestResultFn = NULL;
    }
    pthread_rwlock_unlock(&companionLock);

    core.set_env(environment);
    core.set_video(video);
    core.set_audio(audioOne);
    core.set_audio_batch(audioBatch);
    core.set_poll(poll);
    core.set_state(inputState);
    core.init();
    loaded = true;

    handPreload(preloadPath);
    handDataDir(dataDir);

    struct retro_game_info game = {gamePath, NULL, 0, NULL};
    if (!core.load(&game)) {
        say(2, "the core didn't load the game");
        teardown();
        return false;
    }
    struct retro_system_av_info av;
    memset(&av, 0, sizeof av);
    core.av(&av);
    baseW = av.geometry.base_width;
    baseH = av.geometry.base_height;
    fps = av.timing.fps > 1 ? av.timing.fps : 60.0;
    sampleRate = av.timing.sample_rate > 0 ? av.timing.sample_rate : 48000.0;
    say(0, "loaded the game: %ux%u, %.2f fps, %.0f Hz", baseW, baseH, fps, sampleRate);
    running = true;
    return true;
}

bool susanoo_running(void) { return running && !quit; }

void susanoo_set_turbo(uint32_t mask) { turboMask = mask; }

bool susanoo_run(uint32_t mask) {
    if (!running || quit) return false;
    if (!haveFrameThread) { // the first frame names the core's thread
        frameThread = pthread_self();
        haveFrameThread = true;
    }
    padMask = mask;
    // TURBO: pulsed per game frame, 2 on / 2 off, as the GBA engine pulses it (a held button would be one edge).
    uint32_t pulsed = turboMask && susanoo_turbo_pulse(framesRun) ? turboMask : 0;
    framesRun++;
    padMask |= pulsed;
    core.run();
    return !quit;
}

uint32_t susanoo_frame_serial(void) { return serial; }

const uint32_t *susanoo_frame(unsigned *w, unsigned *h) {
    if (w) *w = frameW;
    if (h) *h = frameH;
    return frame;
}

void susanoo_av(unsigned *w, unsigned *h, double *f, double *rate) {
    if (w) *w = baseW;
    if (h) *h = baseH;
    if (f) *f = fps;
    if (rate) *rate = sampleRate;
}

size_t susanoo_audio_read(int16_t *dst, size_t samples) {
    size_t n = audioLen < samples ? audioLen : samples;
    n &= ~(size_t) 1; // whole stereo frames
    for (size_t i = 0; i < n; i++) dst[i] = audioRing[(audioHead + i) % AUDIO_CAP];
    audioHead = (audioHead + n) % AUDIO_CAP;
    audioLen -= n;
    return n;
}

/* Replaces the "never called, always 0" probe: the core's own size, under the rules pk_susanoo.h lists. */
size_t susanoo_serialize_size(void) { return susanoo_state_size(); }

/* The checks every state call makes, in order: a game running, the core's thread, the lock that keeps close and the companion's
 * reads away. The caller unlocks. None of them changes the game. */
static bool stateGuard(const char *what) {
    if (!running || quit || !loaded) {
        say(1, "state %s: no game running", what);
        return false;
    }
    if (!haveFrameThread) {
        say(1, "state %s: no frame yet, the core's thread is unknown", what);
        return false;
    }
    if (!pthread_equal(pthread_self(), frameThread)) {
        say(1, "state %s: not the core's thread (the game's frames run on another)", what);
        return false;
    }
    return true;
}

size_t susanoo_state_size(void) {
    if (!stateGuard("size")) return 0;
    pthread_rwlock_rdlock(&companionLock);
    size_t n = core.ser_size ? core.ser_size() : 0;
    pthread_rwlock_unlock(&companionLock);
    if (n == 0) return 0; // a core without states
    if (n > SUSANOO_STATE_MAX) {
        say(1, "state size: the core asks %zu bytes, over the host's %u: no states here", n, (unsigned) SUSANOO_STATE_MAX);
        return 0;
    }
    return n;
}

bool susanoo_state_save(void *buf, size_t cap, size_t *outLen) {
    if (!buf || !outLen) return false;
    if (!stateGuard("save")) return false;
    size_t size = susanoo_state_size();
    if (size == 0) return false;
    if (cap < size) {
        say(1, "state save: %zu bytes of buffer for a %zu-byte state: refused", cap, size);
        return false;
    }
    pthread_rwlock_wrlock(&companionLock);
    bool ok = core.ser && core.ser(buf, size);
    pthread_rwlock_unlock(&companionLock);
    if (!ok) {
        say(1, "state save: the core didn't take the state");
        return false;
    }
    *outLen = size;
    return true;
}

size_t susanoo_state_load_cap(void) {
    size_t size = susanoo_state_size();
    if (size == 0) return 0;
    if (stateLoadLimitFn) {
        pthread_rwlock_rdlock(&companionLock);
        size_t limit = stateLoadLimitFn();
        pthread_rwlock_unlock(&companionLock);
        if (limit > size) size = limit;
    }
    return size > SUSANOO_STATE_MAX ? SUSANOO_STATE_MAX : size;
}

bool susanoo_state_load(const void *buf, size_t len) {
    if (!buf) return false;
    if (!stateGuard("load")) return false;
    size_t size = susanoo_state_load_cap();
    if (size == 0) return false;
    // The blob is opaque and its length is the core's own: libretro lets retro_serialize_size change during a run (a game's heap
    // grows, or shrinks back), so a state made while the size was larger is still offered, at ITS length, to a core whose size is
    // now that much or more. Never the other way round: more bytes than the core says it can take now is a refusal, not a trim.
    if (len > size) {
        say(1, "state load: %zu bytes for a %zu-byte state: refused", len, size);
        return false;
    }
    pthread_rwlock_wrlock(&companionLock);
    bool ok = core.unser && core.unser(buf, len);
    pthread_rwlock_unlock(&companionLock);
    if (!ok) say(1, "state load: the core didn't take the state");
    return ok;
}

void susanoo_close(void) {
    pthread_rwlock_wrlock(&companionLock);
    companionProtocolFn = NULL;
    companionReadFn = NULL;
    companionSubmitFn = NULL;
    companionRequestFn = NULL;
    companionRequestResultFn = NULL;
    pthread_rwlock_unlock(&companionLock);
    teardown();
    audioHead = audioLen = 0;
    serial = 0;
    stateLoadLimitFn = NULL;
    fastFn = NULL;
    audioMoreFn = NULL;
    frameW = frameH = 0;
    quit = false;
    padMask = 0;
    turboMask = 0;
    framesRun = 0;
    haveFrameThread = false;
}

/* The ABI's layout (the final header, ae934bc), on 64-bit: a 32-bit build has no companion (see pk_susanoo.h). */
#if UINTPTR_MAX == UINT64_MAX
_Static_assert(sizeof(SusanooCompanionSnapshot) == 48, "snapshot is 48 bytes on 64-bit");
_Static_assert(offsetof(SusanooCompanionSnapshot, seq) == 0, "snapshot.seq");
_Static_assert(offsetof(SusanooCompanionSnapshot, token) == 8, "snapshot.token");
_Static_assert(offsetof(SusanooCompanionSnapshot, battle_id) == 16, "snapshot.battle_id");
_Static_assert(offsetof(SusanooCompanionSnapshot, len) == 24, "snapshot.len");
_Static_assert(offsetof(SusanooCompanionSnapshot, battler) == 32, "snapshot.battler");
_Static_assert(offsetof(SusanooCompanionSnapshot, has_battle) == 36, "snapshot.has_battle");
_Static_assert(offsetof(SusanooCompanionSnapshot, menu) == 40, "snapshot.menu");
_Static_assert(sizeof(SusanooCompanionPick) == 32, "pick is 32 bytes on 64-bit");
_Static_assert(offsetof(SusanooCompanionPick, kind) == 0, "pick.kind");
_Static_assert(offsetof(SusanooCompanionPick, index) == 4, "pick.index");
_Static_assert(offsetof(SusanooCompanionPick, battler) == 8, "pick.battler");
_Static_assert(offsetof(SusanooCompanionPick, menu) == 12, "pick.menu");
_Static_assert(offsetof(SusanooCompanionPick, battle_id) == 16, "pick.battle_id");
_Static_assert(offsetof(SusanooCompanionPick, token) == 24, "pick.token");
#define COMPANION_ON_THIS_ABI 1
#else
#define COMPANION_ON_THIS_ABI 0
#endif

uint32_t susanoo_companion_protocol(void) {
    uint32_t p = 0;
    pthread_rwlock_rdlock(&companionLock);
    if (COMPANION_ON_THIS_ABI && companionProtocolFn) p = companionProtocolFn();
    pthread_rwlock_unlock(&companionLock);
    return p;
}

int32_t susanoo_companion_read(uint64_t after, uint8_t *buf, size_t cap, SusanooCompanionSnapshot *out) {
    int32_t r = SUSANOO_READ_NO_COMPANION;
    pthread_rwlock_rdlock(&companionLock);
    if (COMPANION_ON_THIS_ABI && companionReadFn && out) r = companionReadFn(after, buf, cap, out);
    pthread_rwlock_unlock(&companionLock);
    return r;
}

bool susanoo_companion_requests_available(void) {
    bool yes = false;
    pthread_rwlock_rdlock(&companionLock);
    yes = companionRequestFn != NULL && companionRequestResultFn != NULL;
    pthread_rwlock_unlock(&companionLock);
    return yes;
}

int32_t susanoo_audio_more(uint32_t frames) {
    if (!audioMoreFn || !running || quit) return -1;
    return audioMoreFn(frames);
}

int32_t susanoo_fast(int32_t present_every) {
    if (!fastFn) return -1;
    return fastFn(present_every);
}

int32_t susanoo_companion_request(uint32_t request, int32_t arg, uint64_t *outId) {
    if (!outId) return SUSANOO_REQUEST_BAD_ARG; // the core's answer to a null pointer, given here too
    int32_t r = SUSANOO_READ_NO_COMPANION;
    pthread_rwlock_rdlock(&companionLock);
    if (COMPANION_ON_THIS_ABI && companionRequestFn) r = companionRequestFn(request, arg, outId);
    pthread_rwlock_unlock(&companionLock);
    return r;
}

int32_t susanoo_companion_request_result(uint64_t id, int32_t *outCode) {
    if (!outCode) return SUSANOO_REQUEST_BAD_ARG;
    int32_t r = SUSANOO_READ_NO_COMPANION;
    pthread_rwlock_rdlock(&companionLock);
    if (COMPANION_ON_THIS_ABI && companionRequestResultFn) r = companionRequestResultFn(id, outCode);
    pthread_rwlock_unlock(&companionLock);
    return r;
}

int32_t susanoo_companion_submit(const SusanooCompanionPick *pick) {
    int32_t r = SUSANOO_READ_NO_COMPANION;
    pthread_rwlock_rdlock(&companionLock);
    if (COMPANION_ON_THIS_ABI && companionSubmitFn && pick) r = companionSubmitFn(pick);
    pthread_rwlock_unlock(&companionLock);
    return r;
}
