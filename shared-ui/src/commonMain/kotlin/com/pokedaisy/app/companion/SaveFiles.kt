package com.pokedaisy.app.companion

import com.pokedaisy.app.companion.i18n.tr

/**
 * The bridge for a PC game's SAVES tab: the game's own save files and the host's backups, the game's own save routine
 * (the companion channel's request 1) and the host's restore-then-restart. Implemented by the game's activity
 * (SusanooGameActivity), so the companion module stays independent of the backend.
 *
 * A save state is not one of these: a state is a snapshot of the emulated memory, while this is the file the game itself
 * writes and reads through its own menus. Nothing here loads a state, and nothing here touches game memory.
 */
interface SaveFiles {
    /**
     * One thing a LOAD can bring back: a save file in the game's save folder, or a host backup (restored whole).
     * [savedAtMillis] is the file's write time (a backup's newest file), [sizeBytes] its size (a backup's files together).
     */
    data class Row(
        /** What [requestLoad] names: a file's name inside the save folder, or `backup:<stamp>` for a host backup. */
        val id: String,
        /** The game's own file name ("File A.rxdata"), or a backup's stamp as the host writes it. */
        val name: String,
        val savedAtMillis: Long,
        val sizeBytes: Long,
        val kind: Kind,
        /** The file this session's own save last wrote, tagged in the list. */
        val current: Boolean = false,
        /** A host backup's game saves (1 for a file). */
        val files: Int = 1,
        /** How LOAD can bring this row back, as the game and the host can honestly do it. */
        val load: Load = Load.NONE,
    ) {
        enum class Kind {
            /** A save file at the top of the game's save folder: one of its slots. */
            GAME,

            /** A save file the game keeps as a backup of its own (Essentials' `Backup000.rxdata` and the like). */
            OWN_BACKUP,

            /** The host's copy of the whole save folder, from before a restore or a restart. */
            HOST_BACKUP,
        }

        /**
         * What LOAD does with a row. [SLOT] is the game loading the file itself, through the routine its own load screen
         * uses: those bytes are the ones played, and no file is written. [RESTART] is the game's Continue on a new start
         * reading these bytes: a host backup makes the folder equal to it (the newest of its saves is what Continue picks),
         * and a single-save game's only file is what it picks. [NONE] is a file the game has no way to load - it is listed
         * and read, never promised as a continue.
         */
        enum class Load { SLOT, RESTART, NONE }
    }

    /** Why the game would refuse to save right now, in the words its own gate gives (the preload's `field_block`). */
    enum class Blocked { BATTLE, MENU, MESSAGE, BUSY, OFF_THE_MAP, NO_ROUTINE }

    /** One SAVE's or LOAD's verdict: only a save file that really changed counts as saved. */
    sealed class Result {
        /** [name] is the save file the game wrote. */
        data class Saved(val name: String) : Result()

        /** [name] is the save file the game loaded into the running session: its own load, those bytes. */
        data class Loaded(val name: String) : Result()

        /** The game said no (or nothing changed): [why] what its own gate names, null when it only said "not now". */
        data class Refused(val why: Blocked?) : Result()

        /** The game said it saved but no save file changed, or the request failed. */
        object Failed : Result()

        /** A LOAD that didn't come out: the game's own load raised, or it never answered. */
        object LoadFailed : Result()

        /** The game won't load this file: it no longer names it as one of its saves, or its load refused the data. */
        object NotLoadable : Result()

        /** This game can't be asked to save (no routine, no core request, not started). */
        object Unavailable : Result()
    }

    /**
     * The saves to show, newest first and grouped the way the screen draws them: the game's own files, its own backups,
     * then the host's backups. Blocking (it stats files): call it off the UI thread.
     */
    fun list(): List<Row>

    /** Bumped when the list or the last verdict changed (a save written, a restore started). */
    val revision: Long? get() = null

    /** Why saving is refused now, from the game's own gate; null when it may save or hasn't said. */
    val blocked: Blocked?

    /** The file the game names as its own when the list holds it (SAVE writes it; a hint, as its slots may differ). */
    val savingTo: String?

    /** A save is being written now. */
    val saving: Boolean

    /** A save is being loaded (or a backup is being restored) now. */
    val loading: Boolean

    /** The last SAVE's or LOAD's verdict; null before the first. */
    val last: Result?

    /** Ask the game to save through its own routine, on the game's thread. */
    fun requestSave()

    /**
     * Load [id] the way its row says ([Row.load]): the game's own load of one of its slots (those bytes in the running
     * session, no file written), or a host backup restored and the game started again from it. A row the game can't load
     * answers [Result.NotLoadable] and touches nothing.
     */
    fun requestLoad(id: String)

    companion object {
        /** The game's own reason word as the tab names it; null for no reason (or one we don't know). */
        fun blockedOf(reason: String?): Blocked? = when (reason) {
            "battle" -> Blocked.BATTLE
            "menu" -> Blocked.MENU
            "message" -> Blocked.MESSAGE
            "busy" -> Blocked.BUSY
            "scene" -> Blocked.OFF_THE_MAP
            "routine" -> Blocked.NO_ROUTINE
            else -> null
        }

        /**
         * Why saving is refused, in the player's words: the tab's line under SAVE and the notice a refused SAVE NOW shows. The
         * game answers with the very reason its own gate gives, so the greyed button and the refusal say the same thing.
         */
        fun blockedText(why: Blocked): String = when (why) {
            Blocked.BATTLE -> tr("CAN'T SAVE IN A BATTLE")
            Blocked.MENU -> tr("CAN'T SAVE WHILE A MENU IS OPEN")
            Blocked.MESSAGE -> tr("CAN'T SAVE WHILE A MESSAGE IS SHOWING")
            Blocked.BUSY -> tr("NOT NOW: TRY AGAIN")
            Blocked.OFF_THE_MAP -> tr("GO TO THE MAP TO SAVE")
            Blocked.NO_ROUTINE -> tr("THIS GAME CAN'T SAVE")
        }
    }
}
