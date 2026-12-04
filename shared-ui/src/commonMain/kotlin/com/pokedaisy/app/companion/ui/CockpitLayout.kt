package com.pokedaisy.app.companion.ui

/**
 * BATTLE COCKPIT's layout by room (BattleCockpit.kt), pure so [CockpitLayoutTest] can try every companion size: what the
 * page keeps, top to bottom - the foe's card, the moves, the plan, the keys, the FOE TEAM - and how tall each is, in GBA
 * pixels. The moves take what's left. Where it doesn't all fit, the plan goes first, then the FOE TEAM, then the foe's
 * picture, then its threat line, so nothing ever scrolls.
 */
object CockpitLayouts {
    /** Room between two parts. */
    const val GAP = 4f

    data class Layout(
        /** The moves in two columns (a 2 x 2, like the game) or one move a row. */
        val columns: Int,
        /** A move's type, power and verdict line under its name (a narrow pane has only the name, damage and PP). */
        val typeRow: Boolean,
        /** The foe's card with its picture, types and level line; else its name and HP only. */
        val foePicture: Boolean,
        /** The threat line under the foe's card (Speed, its best hit on you). */
        val threat: Boolean,
        val coach: Boolean,
        val team: Boolean,
        val foeH: Float,
        val gridH: Float,
        val coachH: Float,
        val keysH: Float,
        val teamH: Float,
    ) {
        /** Every part's height and the gaps between them. */
        val total: Float get() {
            val parts = listOf(foeH, gridH, keysH) + listOfNotNull(coachH.takeIf { coach }, teamH.takeIf { team })
            return parts.sum() + GAP * (parts.size - 1)
        }
        /** The height of one row of moves. */
        val rowH: Float get() = (gridH - GAP * (rows - 1)) / rows
        val rows: Int get() = if (columns == 2) 2 else 4
    }

    /** The text's sizes in GBA pixels: [line] the main text's line, [small] the secondary text's. */
    data class Text(val line: Float, val small: Float)

    /** Narrower than this, the moves go one a row. */
    const val TWO_COLUMNS_MIN_W = 300f
    /** Narrower than this, a move row drops its type line and the foe its picture (a docked side pane). */
    const val NARROW_W = 260f

    /** The smallest a row of moves may be: two lines in the 2 x 2, the name and its type line, or the name alone. */
    fun minRow(columns: Int, typeRow: Boolean, t: Text): Float = when {
        columns == 2 -> t.line + t.small + 16f
        typeRow -> t.line + t.small + 12f
        else -> t.line + 10f
    }

    /**
     * The page for a pane [w] x [h] GBA pixels. [hasCoach]: BATTLE HINTS on (the plan and threat line are hints);
     * [hasTeam]: a FOE TEAM row to show (a trainer's party, or INFO's key); [short]: a short companion (the RG DS).
     */
    fun layout(w: Float, h: Float, t: Text, hasCoach: Boolean, hasTeam: Boolean, short: Boolean = false): Layout {
        // A pane taller than it's wide (a phone held upright with the companion pulled up, a 4:3 side panel): the moves
        // one a row use the height better than a 2 x 2 of tall cards.
        val tall = h > w * 1.1f
        val columns = if (w >= TWO_COLUMNS_MIN_W && !tall) 2 else 1
        val narrow = w < NARROW_W
        val typeRow = columns == 2 || !narrow
        val keysH = if (short) 24f else 30f
        val coachH = t.small + 6f
        val teamH = if (short) 22f else 26f
        fun foeH(picture: Boolean, threat: Boolean): Float {
            // The picture's card: name, then types and level, then HP; without it, name and HP.
            val card = if (picture) maxOf(40f, t.line + t.small * 2 + 10f) else t.line + t.small + 8f
            return card + if (threat) t.small + 2f else 0f
        }
        val gridMin = minRow(columns, typeRow, t) * (if (columns == 2) 2 else 4) + GAP * ((if (columns == 2) 2 else 4) - 1)
        // Drop in this order until it fits: the plan, the FOE TEAM, the foe's picture, its threat line.
        var coach = hasCoach
        var team = hasTeam
        var picture = !narrow
        var threat = hasCoach
        fun fixed(): Float {
            val parts = listOf(foeH(picture, threat), keysH) + listOfNotNull(coachH.takeIf { coach }, teamH.takeIf { team })
            return parts.sum() + GAP * parts.size
        }
        if (fixed() + gridMin > h) coach = false
        if (fixed() + gridMin > h) team = false
        if (fixed() + gridMin > h) picture = false
        if (fixed() + gridMin > h) threat = false
        val gridH = maxOf(gridMin, h - fixed())
        return Layout(columns, typeRow, picture, threat, coach, team, foeH(picture, threat), gridH, coachH, keysH, teamH)
    }
}
