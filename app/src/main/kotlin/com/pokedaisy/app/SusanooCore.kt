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

    /**
     * Loads the core at [core] and the game at [game] (its Game.ini), with the system and save folders. [preload] is the
     * app-owned preload's file (SusanooPreload.stage), or null: handed to the core's preload setter before the game loads,
     * when the core has one ([preloadStatus] says what happened). [dataDir] is the engine's data root (the app's filesDir), so
     * nothing it writes lands in a game's folder ([dataDirStatus]); null leaves the core its own choice. False if the game
     * doesn't open.
     */
    @JvmStatic external fun open(core: String, game: String, system: String, save: String, preload: String?, dataDir: String?): Boolean

    /**
     * The open game's save state size (the core's `retro_serialize_size`), or 0 when there are no states here (no game, a core
     * without states, a size over the host's ceiling). The capability probe; GL thread, between frames.
     */
    @JvmStatic external fun stateSize(): Long

    /**
     * Takes the game's state into the file at [path] (the blob is written natively, compressed and atomically: an existing state
     * is replaced only by a complete one). False when there are no states, the core refuses or the write fails. GL thread.
     */
    @JvmStatic external fun stateSave(path: String): Boolean

    /** Loads the state at [path] into the running game; false when it's damaged, shorter than its own length or too long. GL thread. */
    @JvmStatic external fun stateLoad(path: String): Boolean

    /** The preload hand-over's status of the last [open] (SUSANOO_PRELOAD_*). */
    @JvmStatic external fun preloadStatus(): Int

    /** The engine data directory hand-over's status of the last [open] (SUSANOO_DATA_DIR_*). */
    @JvmStatic external fun dataDirStatus(): Int

    /** The frames due by the clock, then the picture into a [viewW] x [viewH] framebuffer; -1 once the game has closed. */
    @JvmStatic external fun frame(viewW: Int, viewH: Int): Int

    /** Where the last [frame] put the picture in the view: x, y from its top left, width, height (zeros before one). */
    @JvmStatic external fun picture(): IntArray

    /** The core's picture's size (width, height), or null before the first one. */
    @JvmStatic external fun pictureSize(): IntArray?

    /** The picture's pixels as ARGB into [out] (width*height ints); (width, height, count) or null. */
    @JvmStatic external fun picturePixels(out: IntArray): IntArray?

    /** Up to buf.size int16 samples (stereo, interleaved); how many. */
    @JvmStatic external fun audio(buf: ShortArray): Int

    /** The game's sound rate, after [open]; 0 before one. */
    @JvmStatic external fun sampleRate(): Int

    /** The RetroPad bits held: bit = [RetroPad]'s button numbers (libretro's RETRO_DEVICE_ID_JOYPAD_*). Any thread. */
    @JvmStatic external fun input(mask: Int)

    /** Unloads the game and the core (GL thread, context current). */
    @JvmStatic external fun stop()

    /** The companion channel's protocol (1), or 0 when the core has none. See [SusanooChannel]. */
    @JvmStatic external fun companionProtocol(): Int

    /**
     * Reads the newest snapshot newer than [afterSeq] into [buf] with its header, atomically: the JSON's bytes in [buf],
     * and { status, seq, token, battleId, battler, hasBattle (0/1), menu, len } as longs. Null if that can't be had.
     */
    @JvmStatic external fun companionRead(afterSeq: Long, buf: ByteArray): LongArray?

    /** Requested speed in percent (100 = normal, 0 = unlimited). The caller handles audio. */
    @JvmStatic external fun fastForward(percent: Int)

    /** TURBO's buttons: pulsed by the host two game frames on, two off (the GBA engine's cadence). Any thread. */
    @JvmStatic external fun inputTurbo(mask: Int)

    /** ZOOM's level: 0 the whole picture, 1 or 2 the next whole-number scales (clamped; any thread). */
    @JvmStatic external fun zoom(level: Int)

    /** In EXPAND, an even source width can leave a few screen pixels empty; fill that rounding gap. */
    @JvmStatic external fun fitExpandedPicture(expand: Boolean)

    /** Whether the core exports the game requests (SAVE NOW). Hidden when it doesn't. */
    @JvmStatic external fun companionRequestsAvailable(): Boolean

    /** Asks the game for [request] (1 = SAVE): { status, id }. Status 0 is accepted; else the refusal (-40 busy, -42 no game). */
    @JvmStatic external fun companionRequest(request: Int, arg: Int): LongArray?

    /** The answer to request [id]: { status, code }. Status 1 pending, 0 answered (code 0 ok, -1 not now, -2 unsupported, -3 failed, -4 expired), -41 unknown id. */
    @JvmStatic external fun companionRequestResult(id: Long): LongArray?

    /** Submits a pick (kind, index, battler, menu, battle id, token: the snapshot's own). The core's result. */
    @JvmStatic external fun companionSubmit(kind: Int, index: Int, battler: Int, menu: Int, battleId: Long, token: Long): Int
}
