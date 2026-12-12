// pk_susanoo_jni.c - the JNI and GL side of the Susanoo PC backend (SusanooCore.kt). The core's pictures come from
// pk_susanoo.c (XRGB8888, software), go up to a texture on the GL thread, and are blitted onto the view at the largest
// size that keeps the picture's shape, sharp (pk_pc_fit.h). Everything here runs on
// SusanooGameActivity's GL thread, except padMask (any thread).
#include <GLES3/gl32.h>
#include <android/log.h>
#include <sys/system_properties.h>
#include <jni.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include <math.h>

#include "pk_pc_fit.h"
#include "pk_susanoo.h"
#include "pk_susanoo_pace.h"
#include "pk_susanoo_state_file.h"

#define TAG "pokedaisy/susanoo"

static atomic_uint padBits;
/* FAST FORWARD (the pacing) and ZOOM (0 = the whole picture, 1 / 2 = the next whole-number scales; the Kotlin side sends 0 off the field). */
static atomic_int speedPercent = 100; /* 0 is unlimited. */
static int presentedSpeedPercent;
static atomic_int zoomLevel;
static atomic_bool fitExpandedPicture;

static GLuint srcFbo, srcTex, upFbo, upTex;
static unsigned srcW, srcH, upW, upH, refusedW, refusedH;
static int maxTex;
static uint32_t uploaded;       // the core's frame serial last uploaded
static uint8_t *rgba;           // scratch: the picture as RGBA bytes for the texture
static size_t rgbaCap;
static double fps = 60.0, nextFrame;
/* `debug.susanoo.pace`: the steps and pictures a second, for FAST FORWARD's own arithmetic. */
static bool paceOn;
static double paceFrom;
static int paceSteps, paceDraws;
/* The game frames one step carries (`susanoo_fast`): 1 until FAST FORWARD asks for more. */
static atomic_int framesPerStep = 1;
/* FAST FORWARD is set from the view's thread and reaches the guest only in `frame()`: `susanoo_fast` writes the guest's
 * own state (and asks its graphics for the new pace), which is not safe to touch while the guest is stepping. */
static atomic_int fastPending = 0;
static double zoomScale; // eased toward the level's scale
static volatile int lastPic[4]; // x, y from the view's top left, width, height (pictureSize)
static bool opened;
/* The sound's clock (frame()): the stereo frames the time since [audioFrom] wants, less those the steps gave. */
static double audioFrom, audioDebt;

static double now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec / 1e9;
}

static void androidLog(int level, const char *msg) {
    __android_log_print(level >= 2 ? ANDROID_LOG_ERROR : level == 1 ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, TAG, "%s", msg);
}

/** Makes the source texture and its framebuffer once (on the GL thread, with the context current). */
static void makeSource(void) {
    if (srcFbo) return;
    glGenTextures(1, &srcTex);
    glBindTexture(GL_TEXTURE_2D, srcTex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenFramebuffers(1, &srcFbo);
    glBindTexture(GL_TEXTURE_2D, 0);
}

/** The core's newest picture into the source texture, if it's a new one. */
static void upload(void) {
    uint32_t serial = susanoo_frame_serial();
    if (serial == uploaded) return;
    unsigned w = 0, h = 0;
    const uint32_t *px = susanoo_frame(&w, &h);
    if (!px || !w || !h) return;
    size_t n = (size_t) w * h;
    if (n * 4 > rgbaCap) {
        uint8_t *grown = realloc(rgba, n * 4);
        if (!grown) return;
        rgba = grown;
        rgbaCap = n * 4;
    }
    // XRGB8888 (0xXXRRGGBB) into RGBA bytes; the alpha is always opaque.
    for (size_t i = 0; i < n; i++) {
        uint32_t p = px[i];
        rgba[4 * i] = (uint8_t) (p >> 16);
        rgba[4 * i + 1] = (uint8_t) (p >> 8);
        rgba[4 * i + 2] = (uint8_t) p;
        rgba[4 * i + 3] = 255;
    }
    glBindTexture(GL_TEXTURE_2D, srcTex);
    if (w != srcW || h != srcH) {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, (GLsizei) w, (GLsizei) h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        // Adreno can leave the framebuffer unattached if level zero has no storage yet.
        // Attach after allocating the image, and repeat when the core changes resolution.
        glBindFramebuffer(GL_READ_FRAMEBUFFER, srcFbo);
        glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, srcTex, 0);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
        srcW = w;
        srcH = h;
    } else {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, (GLsizei) w, (GLsizei) h, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
    }
    glBindTexture(GL_TEXTURE_2D, 0);
    uploaded = serial;
}

/** [upFbo] at [w] x [h] for the sharp copy (made, or remade when the size changes); false if the GPU refuses it. */
static bool upscaled(unsigned w, unsigned h) {
    if (upFbo && upW == w && upH == h) return true;
    if (refusedW == w && refusedH == h) return false; // refused at this size already: not asked again every frame
    if (!upFbo) {
        glGenFramebuffers(1, &upFbo);
        glGenTextures(1, &upTex);
    }
    glBindTexture(GL_TEXTURE_2D, upTex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, (GLsizei) w, (GLsizei) h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, upFbo);
    glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, upTex, 0);
    bool ok = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, 0);
    if (!ok) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "sharp scaling's %ux%u copy refused: smoothed instead", w, h);
        refusedW = w;
        refusedH = h;
        return false;
    }
    upW = w;
    upH = h;
    return true;
}

/** The picture onto the view: the largest shape-keeping size, hard pixels, smoothed only past a whole-number size. */
static void draw(int viewW, int viewH) {
    GLboolean scissor = glIsEnabled(GL_SCISSOR_TEST);
    glDisable(GL_SCISSOR_TEST);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    glViewport(0, 0, viewW, viewH);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    if (srcFbo && srcW && srcH && viewW > 0 && viewH > 0) {
        if (!maxTex) glGetIntegerv(GL_MAX_TEXTURE_SIZE, &maxTex);
        PkPcFit f = pk_pc_fit_picture((int) srcW, (int) srcH, viewW, viewH, maxTex > 0 ? maxTex : 2048,
                                     atomic_load(&fitExpandedPicture));
        // ZOOM: the scale eased toward the level's, a few frames a step.
        double fitScale = (double) f.w / srcW;
        double target = pk_pc_zoom_scale(fitScale, atomic_load(&zoomLevel));
        if (zoomScale <= 0) zoomScale = fitScale;
        zoomScale += (target - zoomScale) * 0.25;
        if (fabs(zoomScale - target) < 0.01) zoomScale = target;
        if (zoomScale < fitScale) zoomScale = fitScale;
        glBindFramebuffer(GL_READ_FRAMEBUFFER, srcFbo);
        if (zoomScale > fitScale + 0.001) {
            // Zoomed: the middle of the picture over the whole view, at a whole-number scale (hard pixels) or smoothed.
            PkPcCrop c = pk_pc_zoom_crop((int) srcW, (int) srcH, viewW, viewH, zoomScale);
            lastPic[0] = 0;
            lastPic[1] = 0;
            lastPic[2] = viewW;
            lastPic[3] = viewH;
            int exact = zoomScale == (int) zoomScale;
            // The crop's rows are counted from the picture's bottom (pk_pc_zoom_crop), the texture's row 0 holds the picture's
            // top row: the band is taken from the mirrored side, then flipped onto the view as the normal path is.
            int sy = (int) srcH - (c.sy + c.sh);
            glBlitFramebuffer(c.sx, sy, c.sx + c.sw, sy + c.sh, c.dx, c.dy + c.dh, c.dx + c.dw, c.dy,
                              GL_COLOR_BUFFER_BIT, exact ? GL_NEAREST : GL_LINEAR);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
            if (scissor) glEnable(GL_SCISSOR_TEST);
            return;
        }
        lastPic[0] = f.x;
        lastPic[1] = viewH - f.y - f.h;
        lastPic[2] = f.w;
        lastPic[3] = f.h;
        if (f.exact || f.prescale <= 1 || !upscaled(srcW * f.prescale, srcH * f.prescale)) {
            // The picture's rows come from the top (the core's), the texture's from the bottom: the blit flips them.
            glBlitFramebuffer(0, 0, (GLint) srcW, (GLint) srcH, f.x, f.y + f.h, f.x + f.w, f.y, GL_COLOR_BUFFER_BIT,
                              f.exact ? GL_NEAREST : GL_LINEAR);
        } else {
            // Sharp: hard pixels up to the whole-number size, then smoothed down the last step.
            GLint uw = (GLint) (srcW * f.prescale), uh = (GLint) (srcH * f.prescale);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, upFbo);
            glBlitFramebuffer(0, 0, (GLint) srcW, (GLint) srcH, 0, 0, uw, uh, GL_COLOR_BUFFER_BIT, GL_NEAREST);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, upFbo);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
            glBlitFramebuffer(0, 0, uw, uh, f.x, f.y + f.h, f.x + f.w, f.y, GL_COLOR_BUFFER_BIT, GL_LINEAR);
        }
        glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    } else {
        lastPic[0] = lastPic[1] = lastPic[2] = lastPic[3] = 0;
    }
    if (scissor) glEnable(GL_SCISSOR_TEST);
}

JNIEXPORT jboolean JNICALL Java_com_pokedaisy_app_SusanooCore_open(JNIEnv *env, jclass cls, jstring jcore, jstring jgame,
                                                                  jstring jsys, jstring jsave, jstring jpreload,
                                                                  jstring jdataDir) {
    (void) cls;
    susanoo_set_log(androidLog);
    const char *core = (*env)->GetStringUTFChars(env, jcore, NULL);
    const char *game = (*env)->GetStringUTFChars(env, jgame, NULL);
    const char *sys = (*env)->GetStringUTFChars(env, jsys, NULL);
    const char *sav = (*env)->GetStringUTFChars(env, jsave, NULL);
    const char *preload = jpreload ? (*env)->GetStringUTFChars(env, jpreload, NULL) : NULL;
    const char *dataDir = jdataDir ? (*env)->GetStringUTFChars(env, jdataDir, NULL) : NULL;
    bool ok = susanoo_open(core, game, sys, sav, preload, dataDir);
    if (dataDir) (*env)->ReleaseStringUTFChars(env, jdataDir, dataDir);
    if (preload) (*env)->ReleaseStringUTFChars(env, jpreload, preload);
    (*env)->ReleaseStringUTFChars(env, jcore, core);
    (*env)->ReleaseStringUTFChars(env, jgame, game);
    (*env)->ReleaseStringUTFChars(env, jsys, sys);
    (*env)->ReleaseStringUTFChars(env, jsave, sav);
    if (ok) {
        unsigned w = 0, h = 0;
        double rate = 0;
        susanoo_av(&w, &h, &fps, &rate);
        nextFrame = 0;
        uploaded = 0;
        opened = true;
    }
    return ok;
}

/** The engine data directory hand-over's status of the last open (SUSANOO_DATA_DIR_*). */
JNIEXPORT jint JNICALL Java_com_pokedaisy_app_SusanooCore_dataDirStatus(JNIEnv *env, jclass cls) {
    (void) env;
    (void) cls;
    return (jint) susanoo_data_dir_status();
}

/*
 * Save states, the app's side: the blob never crosses into Java. The size is the capability probe; a save writes the core's blob
 * straight into its file (the wrapper of pk_susanoo_state_file.h, atomically), and a load reads it into native memory, bounded by
 * the core's current size, and hands it back at its own length. All three are called on the GL thread (the core's), between
 * frames; pk_susanoo.c refuses anything else.
 */

/** The open game's state size (the core's retro_serialize_size), or 0 when there are no states here. GL thread. */
JNIEXPORT jlong JNICALL Java_com_pokedaisy_app_SusanooCore_stateSize(JNIEnv *env, jclass cls) {
    (void) env;
    (void) cls;
    return (jlong) susanoo_state_size();
}

/**
 * Takes the game's state and writes it to [path]; false when the core has no states, refuses, or the file can't be written. An
 * existing state at [path] is only replaced by a complete one. GL thread, between frames.
 */
JNIEXPORT jboolean JNICALL Java_com_pokedaisy_app_SusanooCore_stateSave(JNIEnv *env, jclass cls, jstring jpath) {
    (void) cls;
    size_t size = susanoo_state_size();
    if (size == 0) return JNI_FALSE;
    void *blob = malloc(size);
    if (!blob) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "state save: no memory for %zu bytes", size);
        return JNI_FALSE;
    }
    size_t len = 0;
    bool ok = susanoo_state_save(blob, size, &len);
    const char *path = ok ? (*env)->GetStringUTFChars(env, jpath, NULL) : NULL;
    ok = ok && path && susanoo_state_file_write(path, blob, len);
    if (path) (*env)->ReleaseStringUTFChars(env, jpath, path);
    free(blob);
    return ok ? JNI_TRUE : JNI_FALSE;
}

/** Loads the state at [path] into the running game; false when the file is damaged, too long for this game or refused. GL thread. */
JNIEXPORT jboolean JNICALL Java_com_pokedaisy_app_SusanooCore_stateLoad(JNIEnv *env, jclass cls, jstring jpath) {
    (void) cls;
    size_t cap = susanoo_state_load_cap();
    if (cap == 0) return JNI_FALSE;
    {
        // The blob's own length from the file's header: a buffer that size, not the core's whole limit.
        const char *p = (*env)->GetStringUTFChars(env, jpath, NULL);
        size_t stored = p ? susanoo_state_file_length(p) : 0;
        if (p) (*env)->ReleaseStringUTFChars(env, jpath, p);
        if (stored == 0 || stored > cap) {
            __android_log_print(ANDROID_LOG_WARN, TAG, "state load: a %zu-byte state for at most %zu: refused", stored, cap);
            return JNI_FALSE;
        }
        cap = stored;
    }
    void *blob = malloc(cap);
    if (!blob) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "state load: no memory for %zu bytes", cap);
        return JNI_FALSE;
    }
    size_t len = 0;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    bool ok = path && susanoo_state_file_read(path, blob, cap, &len) && susanoo_state_load(blob, len);
    if (path) (*env)->ReleaseStringUTFChars(env, jpath, path);
    free(blob);
    return ok ? JNI_TRUE : JNI_FALSE;
}

/** The preload hand-over's status of the last open (SUSANOO_PRELOAD_*). */
JNIEXPORT jint JNICALL Java_com_pokedaisy_app_SusanooCore_preloadStatus(JNIEnv *env, jclass cls) {
    (void) env;
    (void) cls;
    return (jint) susanoo_preload_status();
}

/**
 * The sound follows the clock, not the steps: each step mixes one game frame's worth (rate / fps), so steps that fall
 * behind it (a fast-forward step of several game frames, a wide picture on a slow GPU) left the device short and the
 * music stuttered. What the time since the last refresh wants beyond what the steps gave is mixed on top; a step ahead
 * of the clock (a catch-up pair) is taken off the next debt. Bounded both ways, so a pause doesn't come back as a burst.
 */
static void topUpAudio(double t, int ran) {
    unsigned w = 0, h = 0;
    double f = 0, rate = 0;
    susanoo_av(&w, &h, &f, &rate);
    if (rate <= 0 || f <= 0) return;
    if (audioFrom == 0 || t - audioFrom > 0.25) {
        audioFrom = t;
        audioDebt = 0;
        return;
    }
    audioDebt += (t - audioFrom) * rate - ran * (rate / f);
    audioFrom = t;
    if (audioDebt < -rate / 10) audioDebt = -rate / 10;
    if (audioDebt > rate / 4) audioDebt = rate / 4;
    // Whole 5 ms pieces, so the mixer isn't called for a handful of samples every refresh.
    unsigned piece = (unsigned) (rate / 200);
    if (audioDebt >= piece) {
        unsigned n = (unsigned) audioDebt / piece * piece;
        int32_t got = susanoo_audio_more(n);
        if (got > 0) audioDebt -= got;
        else if (got < 0) audioDebt = 0; // a core without it: the steps' own sound only
    }
}

/**
 * One screen refresh: the frames due by the clock (at most two, so a slow frame never turns into a burst), then the
 * picture. Returns the frames run, or -1 once the game has asked to close.
 */
JNIEXPORT jint JNICALL Java_com_pokedaisy_app_SusanooCore_frame(JNIEnv *env, jclass cls, jint viewW, jint viewH) {
    (void) env;
    (void) cls;
    if (!opened || !susanoo_running()) return -1;
    // FAST FORWARD asked for a batch: the guest learns it here, between steps.
    if (atomic_exchange(&fastPending, 0)) {
        int ratio = atomic_load(&framesPerStep);
        if (susanoo_fast(ratio) < 0 && ratio > 1) {
            // A core without the batch: the host paces several steps a refresh instead (the sound then runs ahead).
            atomic_store(&framesPerStep, 1);
            atomic_store(&speedPercent, 100 * ratio);
        }
    }
    double t = now();
    int rate = atomic_load(&speedPercent);
    if (presentedSpeedPercent != rate) {
        presentedSpeedPercent = rate;
        nextFrame = t;
    }
    int ran = susanoo_frames_due(t, &nextFrame, fps, rate / 100.0);
    // A batched step (FAST FORWARD) is several game frames already: one a refresh, never a catch-up pair, so the sound
    // and the picture come between every step. Behind the clock it runs slower rather than in bursts.
    if (ran > 1 && atomic_load(&framesPerStep) > 1) {
        ran = 1;
        nextFrame = t + 1.0 / fps;
    }
    if (!paceOn && now() - paceFrom > 3.0) {
        // Read once every few seconds: a property read per refresh would be a syscall per frame.
        char value[PROP_VALUE_MAX];
        paceOn = __system_property_get("debug.susanoo.pace", value) > 0;
        paceFrom = now();
        paceSteps = paceDraws = 0;
    }
    bool quit = false;
    for (int i = 0; i < ran && !quit; i++) {
        if (!susanoo_run((uint32_t) atomic_load(&padBits))) quit = true;
    }
    if (quit) return -1;
    topUpAudio(t, ran);
    if (paceOn) {
        paceSteps += ran;
        paceDraws += ran > 0 ? 1 : 0;
        double since = now() - paceFrom;
        if (since >= 2.0) {
            int every = atomic_load(&framesPerStep);
            __android_log_print(ANDROID_LOG_INFO, TAG,
                                "pace steps/s=%.1f draws/s=%.1f rate=%d%% every=%d game/s=%.1f",
                                paceSteps / since, paceDraws / since, rate, every,
                                paceSteps * every / since);
            paceFrom = now();
            paceSteps = paceDraws = 0;
        }
    }
    makeSource();
    upload();
    draw(viewW, viewH);
    return ran;
}

/** The core's picture's size, { width, height }, or null before the first one. */
JNIEXPORT jintArray JNICALL Java_com_pokedaisy_app_SusanooCore_pictureSize(JNIEnv *env, jclass cls) {
    (void) cls;
    uint32_t w = 0, h = 0;
    if (!susanoo_picture_size(&w, &h)) return NULL;
    jint v[2] = {(jint) w, (jint) h};
    jintArray out = (*env)->NewIntArray(env, 2);
    if (out) (*env)->SetIntArrayRegion(env, out, 0, 2, v);
    return out;
}

/** The picture's pixels, ARGB, into `out` (its length must hold width*height); { width, height, count } or null. */
JNIEXPORT jintArray JNICALL Java_com_pokedaisy_app_SusanooCore_picturePixels(JNIEnv *env, jclass cls, jintArray out) {
    (void) cls;
    if (!out) return NULL;
    jsize cap = (*env)->GetArrayLength(env, out);
    jint *buf = (*env)->GetIntArrayElements(env, out, NULL);
    if (!buf) return NULL;
    uint32_t w = 0, h = 0;
    int32_t n = susanoo_picture_pixels((uint32_t *) buf, (size_t) cap, &w, &h);
    (*env)->ReleaseIntArrayElements(env, out, buf, 0);
    if (n <= 0) return NULL;
    jint v[3] = {(jint) w, (jint) h, (jint) n};
    jintArray meta = (*env)->NewIntArray(env, 3);
    if (meta) (*env)->SetIntArrayRegion(env, meta, 0, 3, v);
    return meta;
}

/** The core's picture in the view: x, y from the top left, width, height in pixels; zeros before the first one. */
JNIEXPORT jintArray JNICALL Java_com_pokedaisy_app_SusanooCore_picture(JNIEnv *env, jclass cls) {
    (void) cls;
    jint pic[4] = {lastPic[0], lastPic[1], lastPic[2], lastPic[3]};
    jintArray out = (*env)->NewIntArray(env, 4);
    if (out) (*env)->SetIntArrayRegion(env, out, 0, 4, pic);
    return out;
}

/** Up to buf.length int16 samples (stereo, interleaved); how many. */
JNIEXPORT jint JNICALL Java_com_pokedaisy_app_SusanooCore_audio(JNIEnv *env, jclass cls, jshortArray buf) {
    (void) cls;
    jsize cap = (*env)->GetArrayLength(env, buf);
    if (cap <= 0) return 0;
    jshort *out = (*env)->GetShortArrayElements(env, buf, NULL);
    size_t n = susanoo_audio_read((int16_t *) out, (size_t) cap);
    (*env)->ReleaseShortArrayElements(env, buf, out, 0);
    return (jint) n;
}

/** The sound rate of the open game (0 before one). */
JNIEXPORT jint JNICALL Java_com_pokedaisy_app_SusanooCore_sampleRate(JNIEnv *env, jclass cls) {
    (void) env;
    (void) cls;
    unsigned w = 0, h = 0;
    double f = 0, rate = 0;
    if (!opened) return 0;
    susanoo_av(&w, &h, &f, &rate);
    return (jint) rate;
}

/**
 * FAST FORWARD on or off (any thread). The game runs `percent / 100` frames inside each host step (the core holds the
 * collector off for the batch: its root scan rides on the frame boundary — 3 of 3 battle soaks clean at three frames a
 * step), while the host keeps stepping at the game's own rate. So the picture comes at 40 a second as always and every
 * step's sound is one game frame's worth of real time: the music plays on at its own pitch and speed while the world
 * moves faster. 0 (unlimited) is the most frames a step takes, five. Back at 100 the core is told 1, so the game runs one
 * frame a step again — without that, FF's batch stayed on and the game kept running fast with FF off.
 */
JNIEXPORT void JNICALL Java_com_pokedaisy_app_SusanooCore_fastForward(JNIEnv *env, jclass cls, jint percent) {
    (void) env;
    (void) cls;
    int rate = percent == 0 ? 500 : percent < 100 ? 100 : percent > 1000 ? 1000 : percent;
    int ratio = (rate + 50) / 100;
    if (ratio < 1) ratio = 1;
    if (ratio > 5) ratio = 5;
    atomic_store(&framesPerStep, ratio);
    // The host's own pace stays the game's rate: the batch is the speed-up.
    atomic_store(&speedPercent, 100);
    // The guest is told by `frame()`, on the thread that steps it (`susanoo_fast` writes the guest's state).
    atomic_store(&fastPending, 1);
}

/** TURBO's buttons (A): pulsed two game frames on, two off, as the GBA engine pulses it. Any thread. */
JNIEXPORT void JNICALL Java_com_pokedaisy_app_SusanooCore_inputTurbo(JNIEnv *env, jclass cls, jint mask) {
    (void) env;
    (void) cls;
    susanoo_set_turbo((uint32_t) mask);
}

/** Whether to absorb EXPAND's rounding at the screen edges (any thread). */
JNIEXPORT void JNICALL Java_com_pokedaisy_app_SusanooCore_fitExpandedPicture(JNIEnv *env, jclass cls, jboolean expand) {
    (void) env;
    (void) cls;
    atomic_store(&fitExpandedPicture, expand != JNI_FALSE);
}

/** ZOOM's level: 0 the whole picture, 1 or 2 the next whole-number scales (any thread; clamped to the levels). */
JNIEXPORT void JNICALL Java_com_pokedaisy_app_SusanooCore_zoom(JNIEnv *env, jclass cls, jint level) {
    (void) env;
    (void) cls;
    atomic_store(&zoomLevel, level < 0 ? 0 : level > PK_PC_ZOOM_LEVELS ? PK_PC_ZOOM_LEVELS : level);
}

/** The RetroPad bits held (bit = RETRO_DEVICE_ID_JOYPAD_*); any thread. */
JNIEXPORT void JNICALL Java_com_pokedaisy_app_SusanooCore_input(JNIEnv *env, jclass cls, jint mask) {
    (void) env;
    (void) cls;
    atomic_store(&padBits, (unsigned) mask);
}

/** Closes the game (the GL thread, context current): the core unloads, deinits, and the GL objects go. */
JNIEXPORT void JNICALL Java_com_pokedaisy_app_SusanooCore_stop(JNIEnv *env, jclass cls) {
    (void) env;
    (void) cls;
    susanoo_close();
    if (srcFbo) glDeleteFramebuffers(1, &srcFbo);
    if (srcTex) glDeleteTextures(1, &srcTex);
    if (upFbo) glDeleteFramebuffers(1, &upFbo);
    if (upTex) glDeleteTextures(1, &upTex);
    srcFbo = srcTex = upFbo = upTex = 0;
    srcW = srcH = upW = upH = refusedW = refusedH = 0;
    uploaded = 0;
    free(rgba);
    rgba = NULL;
    rgbaCap = 0;
    opened = false;
    atomic_store(&padBits, 0);
    atomic_store(&speedPercent, 100);
    atomic_store(&framesPerStep, 1);
    atomic_store(&fastPending, 1); // the next frame tells the guest one a step again
    audioFrom = audioDebt = 0;
    atomic_store(&zoomLevel, 0);
    atomic_store(&fitExpandedPicture, false);
    zoomScale = 0;
    lastPic[0] = lastPic[1] = lastPic[2] = lastPic[3] = 0;
}

/** The core's companion protocol (1), or 0 when the core has no companion channel (or no game is open). */
JNIEXPORT jint JNICALL Java_com_pokedaisy_app_SusanooCore_companionProtocol(JNIEnv *env, jclass cls) {
    (void) env;
    (void) cls;
    return (jint) susanoo_companion_protocol();
}

/**
 * Reads the newest snapshot newer than [afterSeq] into [buf] (its JSON) with its header, atomically (the core's read).
 * Returns { status, seq, token, battleId, battler, hasBattle, menu, len } as longs (SUSANOO_READ_* status); null if the
 * array can't be made. Any thread while a game is open.
 */
JNIEXPORT jlongArray JNICALL Java_com_pokedaisy_app_SusanooCore_companionRead(JNIEnv *env, jclass cls, jlong afterSeq,
                                                                             jbyteArray buf) {
    (void) cls;
    jlong out[8] = {SUSANOO_READ_NO_COMPANION, 0, 0, 0, -1, 0, 0, 0};
    SusanooCompanionSnapshot snap;
    memset(&snap, 0, sizeof snap);
    jsize cap = buf ? (*env)->GetArrayLength(env, buf) : 0;
    jbyte *data = cap > 0 ? (*env)->GetByteArrayElements(env, buf, NULL) : NULL;
    int32_t status = susanoo_companion_read((uint64_t) afterSeq, (uint8_t *) data, (size_t) cap, &snap);
    if (data) (*env)->ReleaseByteArrayElements(env, buf, data, 0);
    out[0] = status;
    out[1] = (jlong) snap.seq;
    out[2] = (jlong) snap.token;
    out[3] = (jlong) snap.battle_id;
    out[4] = snap.battler;
    out[5] = snap.has_battle ? 1 : 0;
    out[6] = (jlong) snap.menu;
    out[7] = (jlong) snap.len;
    jlongArray arr = (*env)->NewLongArray(env, 8);
    if (arr) (*env)->SetLongArrayRegion(env, arr, 0, 8, out);
    return arr;
}

/** Whether the core exports the game requests (SAVE NOW): the feature is shown only then. */
JNIEXPORT jboolean JNICALL Java_com_pokedaisy_app_SusanooCore_companionRequestsAvailable(JNIEnv *env, jclass cls) {
    (void) env;
    (void) cls;
    return susanoo_companion_requests_available() ? JNI_TRUE : JNI_FALSE;
}

/** Asks the game for [request] (SUSANOO_REQUEST_*): { status, id }; status 0 accepted (id set), else the refusal. Null if the array can't be made. */
JNIEXPORT jlongArray JNICALL Java_com_pokedaisy_app_SusanooCore_companionRequest(JNIEnv *env, jclass cls, jint request, jint arg) {
    (void) cls;
    jlong out[2] = {SUSANOO_READ_NO_COMPANION, 0};
    uint64_t id = 0;
    out[0] = susanoo_companion_request((uint32_t) request, (int32_t) arg, &id);
    out[1] = (jlong) id;
    jlongArray arr = (*env)->NewLongArray(env, 2);
    if (arr) (*env)->SetLongArrayRegion(env, arr, 0, 2, out);
    return arr;
}

/** The answer of request [id]: { status, code }; status 1 pending, 0 answered (code: SUSANOO_ANSWER_*), -41 unknown id. */
JNIEXPORT jlongArray JNICALL Java_com_pokedaisy_app_SusanooCore_companionRequestResult(JNIEnv *env, jclass cls, jlong id) {
    (void) cls;
    jlong out[2] = {SUSANOO_READ_NO_COMPANION, 0};
    int32_t code = 0;
    out[0] = susanoo_companion_request_result((uint64_t) id, &code);
    out[1] = code;
    jlongArray arr = (*env)->NewLongArray(env, 2);
    if (arr) (*env)->SetLongArrayRegion(env, arr, 0, 2, out);
    return arr;
}

/** Submits a pick (the snapshot's own kind, index, battler, menu, battle id and token). The core's result. */
JNIEXPORT jint JNICALL Java_com_pokedaisy_app_SusanooCore_companionSubmit(JNIEnv *env, jclass cls, jint kind, jint index,
                                                                         jint battler, jint menu, jlong battleId, jlong token) {
    (void) env;
    (void) cls;
    SusanooCompanionPick pick;
    memset(&pick, 0, sizeof pick);
    pick.kind = (uint32_t) kind;
    pick.index = index;
    pick.battler = battler;
    pick.menu = (uint32_t) menu;
    pick.battle_id = battleId;
    pick.token = (uint64_t) token;
    return (jint) susanoo_companion_submit(&pick);
}
