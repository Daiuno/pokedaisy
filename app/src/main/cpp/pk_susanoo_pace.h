// pk_susanoo_pace.h - how many frames the Susanoo host runs in one screen refresh (pk_susanoo_jni.c's frame): the
// clock's, at most two (so a slow frame never becomes a burst), or FAST FORWARD's, a few at once without waiting. Pure
// maths, no GL and no clock of its own: native-capture/susanoo_host checks it.
#ifndef PK_SUSANOO_PACE_H
#define PK_SUSANOO_PACE_H

#define SUSANOO_MAX_FRAMES_PER_REFRESH 2 /* at the game's own rate */
#define SUSANOO_FF_FRAMES_PER_REFRESH 3  /* Bound the time before the next picture. */

/*
 * Frames due at time [t] (seconds): [next] is the time the next frame is due (0 before the first), advanced by 1/[fps] per
 * frame run. A long stall (over a quarter second) restarts the clock instead of catching up. Returns the frames to run now.
 */
static inline int susanoo_frames_due(double t, double *next, double fps, double speed) {
    if (*next == 0 || t - *next > 0.25) *next = t;
    if (speed == 0) {
        // Unlimited FF runs a short batch, without accumulating clock debt.
        *next = t;
        return SUSANOO_FF_FRAMES_PER_REFRESH;
    }
    fps *= speed;
    const int limit = speed > 1 ? SUSANOO_FF_FRAMES_PER_REFRESH : SUSANOO_MAX_FRAMES_PER_REFRESH;
    // A rate that needs exactly the batch size would otherwise lose whole frames to floating-point
    // rounding at each refresh boundary; half a tick of the accelerated clock keeps the count exact.
    const double tolerance = speed > 1 ? 0.5 / fps : 0.000001;
    int ran = 0;
    while (ran < limit && t + tolerance >= *next) {
        *next += 1.0 / fps;
        ran++;
    }
    return ran;
}

#endif
