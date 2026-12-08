package com.pokedaisy.app

/**
 * The Susanoo PC backend's native side (`cpp/pk_susanoo.c`, `cpp/pk_susanoo_jni.c`): the libretro host for the Susanoo core
 * ([SusanooBackend]). Used only by [SusanooGameActivity], in its own process (`:susanoo`), which ends with its game: the
 * core's Ruby VM is single use. [open] and everything after run on that activity's GL thread; [input] from any thread.
 */
object SusanooCore {
    init {
        System.loadLibrary("pokedaisy")
    }

    /** Loads the core at [core] and the game at [game] (its Game.ini), with the system and save folders. False if it refuses. */
    @JvmStatic external fun open(core: String, game: String, system: String, save: String): Boolean

    /** The frames due by the clock, then the picture into a [viewW] x [viewH] framebuffer; -1 once the game has closed. */
    @JvmStatic external fun frame(viewW: Int, viewH: Int): Int

    /** Where the last [frame] put the picture in the view: x, y from its top left, width, height (zeros before one). */
    @JvmStatic external fun picture(): IntArray

    /** Up to buf.size int16 samples (stereo, interleaved); how many. */
    @JvmStatic external fun audio(buf: ShortArray): Int

    /** The game's sound rate, after [open]; 0 before one. */
    @JvmStatic external fun sampleRate(): Int

    /** The RetroPad bits held: bit = [PcCore]'s button numbers (libretro's RETRO_DEVICE_ID_JOYPAD_*). Any thread. */
    @JvmStatic external fun input(mask: Int)

    /** Unloads the game and the core (GL thread, context current). */
    @JvmStatic external fun stop()
}
