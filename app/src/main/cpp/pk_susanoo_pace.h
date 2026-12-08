// pk_susanoo_pace.h - how many frames the Susanoo host runs in one screen refresh (pk_susanoo_jni.c's frame): the
// clock's, at most two (so a slow frame never becomes a burst), or FAST FORWARD's, a few at once without waiting. Pure
// maths, no GL and no clock of its own: native-capture/susanoo_host checks it.
#ifndef PK_SUSANOO_PACE_H
#define PK_SUSANOO_PACE_H

#define SUSANOO_MAX_FRAMES_PER_REFRESH 2 /* at the game's own rate */
#define SUSANOO_FF_FRAMES_PER_REFRESH 4  /* FAST FORWARD: about four times the rate, as the refresh allows */

/*
 * Frames due at time [t] (seconds): [next] is the time the next frame is due (0 before the first), advanced by 1/[fps] per
 * frame run. A long stall (over a quarter second) restarts the clock instead of catching up. Returns the frames to run now.
 */
static inline int susanoo_frames_due(double t, double *next, double fps, int fastForward) {
    if (*next == 0 || t - *next > 0.25) *next = t;
    if (fastForward) {
        // Fast forward doesn't wait for the clock, and leaves no debt: when it stops, the game runs at its own rate.
        *next = t;
        return SUSANOO_FF_FRAMES_PER_REFRESH;
    }
    int ran = 0;
    while (ran < SUSANOO_MAX_FRAMES_PER_REFRESH && t >= *next) {
        *next += 1.0 / fps;
        ran++;
    }
    return ran;
}

#endif
