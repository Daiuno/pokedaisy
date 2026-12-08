package com.pokedaisy.app

/**
 * The ids the shared quick menu's checks use (docs/specs/susanoo-backend.md, "Quick menu checks"), for a PC game that names its
 * moves and items with the engine's symbols (`"sym":"FLY"`, `"sym":"REPEL"`, encoded by the preload in channel mode). Pure: the
 * reader maps with it and the tests check the table.
 *
 * They are the Gen 3 / Gen 4 numbers the companion already carries, because that is what `quickBlocked` compares against
 * (`FLY_MOVE`, `GBA_REPEL_KINDS`, `KeyItems.BIKES` / `RODS`). A symbol with no mapping stays unmapped: the row keeps its place
 * id and the quick menu doesn't block on it.
 */
object PcGameIds {
    /** Moves: `FLY_MOVE` and `FLASH_MOVE` of the shared checks. */
    private val MOVES = mapOf("FLY" to 19, "FLASH" to 148)

    /** Items: the repel kinds (`GBA_REPEL_KINDS`: 86 REPEL, 83 SUPERREPEL, 84 MAXREPEL). */
    private const val REPEL = 86
    private const val SUPER_REPEL = 83
    private const val MAX_REPEL = 84

    /** Bikes (`KeyItems.BIKES` for an Essentials game: 360 BICYCLE, 259 MACH BIKE, 272 ACRO BIKE; Reborn's RACE BIKE rides the
     * machine's slot). */
    private const val BICYCLE = 360
    private const val MACH_BIKE = 259
    private const val ACRO_BIKE = 272

    /** Rods (`KeyItems.RODS`: 264 SUPER, 263 GOOD, 262 OLD). */
    private const val SUPER_ROD = 264
    private const val GOOD_ROD = 263
    private const val OLD_ROD = 262

    private val ITEMS = mapOf(
        "REPEL" to REPEL, "SUPERREPEL" to SUPER_REPEL, "MAXREPEL" to MAX_REPEL,
        "BICYCLE" to BICYCLE, "MACHBIKE" to MACH_BIKE, "ACROBIKE" to ACRO_BIKE, "RACEBIKE" to MACH_BIKE,
        "OLDROD" to OLD_ROD, "GOODROD" to GOOD_ROD, "SUPERROD" to SUPER_ROD,
    )

    /** The move's id for [sym] (as the preload sends it: `FLY`), or null when the shared checks don't know that move. */
    fun move(sym: String?): Int? = sym?.uppercase()?.let { MOVES[it] }

    /** The item's id for [sym] (as the preload sends it: `REPEL`), or null when the shared checks don't know that item. */
    fun item(sym: String?): Int? = sym?.uppercase()?.let { ITEMS[it] }

    /** A move row's id: the engine's where [sym] is one the checks know, else its [place] in the list (as before the symbols). */
    fun moveId(sym: String?, place: Int): Int = move(sym) ?: place

    /** An item row's id: the engine's where [sym] is one the checks know, else [synthetic] (the pocket's place). */
    fun itemId(sym: String?, synthetic: Int): Int = item(sym) ?: synthetic

    /**
     * Whether a snapshot's JSON names its moves or items with the engine's symbols at all (the preload does in channel mode; an
     * older one names none). When none is named, the quick menu can't judge moves or items for a PC game and leaves those checks
     * to the game ([com.pokedaisy.app.companion.data.SnapshotView.gameIdsKnown]).
     */
    fun named(json: String): Boolean = SYM_IN_JSON.containsMatchIn(json)

    /** `"sym":"FLY"`: the preload's encoder writes a compact JSON, so a symbol is exactly this (no spaces needed). */
    private val SYM_IN_JSON = Regex("\"sym\"\\s*:\\s*\"[^\"\\\\]+\"")
}
