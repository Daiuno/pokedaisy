package com.pokedaisy.app

import com.pokedaisy.app.companion.QuickAction

/**
 * The QUICK MENU in a Susanoo game (docs/specs/susanoo-backend.md, "Capabilities"). The menu is the shared one
 * ([com.pokedaisy.app.companion.ui.QuickMenu]); what it offers is this backend's: an action is a tile only when it does
 * something here. Absent engine functions remove their tiles, not the menu: with one screen the COMPANION tile is there
 * even though the field moves are not. SAVE STATE / LOAD STATE are the WASM core's own frame snapshots ([SusanooStates]),
 * one slot; a game's own saves stay its own feature (the SAVES list and SAVE NOW).
 *
 * Pure (no Android, no Compose), so the rule is tested without a device.
 */
object SusanooQuickMenu {
    /**
     * The field actions a core may later take through the channel ([SusanooFieldActions]); offered only when the port says so.
     */
    val FIELD_ACTIONS: Set<QuickAction> = setOf(
        QuickAction.HEAL, QuickAction.PC, QuickAction.FLY, QuickAction.FLIGHT, QuickAction.FLASH, QuickAction.REPEL,
        QuickAction.BIKE, QuickAction.ROD, QuickAction.WILD,
    )

    /**
     * The actions this backend runs itself: COMPANION opens the window; FF is the host's fast forward; TURBO holds A on the
     * pad (PokeDaisy's TURBO A latch). None needs an engine function.
     */
    val IMPLEMENTED: Set<QuickAction> = setOf(
        QuickAction.COMPANION, QuickAction.FF, QuickAction.TURBO,
        // The WASM core's own states (SusanooStates, the core's frame snapshot).
        QuickAction.SAVE_STATE, QuickAction.LOAD_STATE,
    )

    /**
     * Offered now: [oneScreen] is a one-screen device (COMPANION's window exists there), [field] the field actions the port
     * takes. RESTART GAME is not a tile: it is the companion SETTINGS' button, which asks first (it ends the process and
     * starts a new game).
     */
    fun offered(
        action: QuickAction,
        oneScreen: Boolean,
        field: (QuickAction) -> Boolean = { false },
    ): Boolean = when (action) {
        QuickAction.COMPANION -> oneScreen
        QuickAction.FF, QuickAction.TURBO -> true
        // States are the WASM core's (`retro_serialize_size` is 0 without one).
        QuickAction.SAVE_STATE, QuickAction.LOAD_STATE -> SusanooCapabilities.SAVE_STATES
        else -> action in FIELD_ACTIONS && field(action)
    }

    /** The tiles to show: the player's chosen ones ([shown]) that are offered, in the menu's order. */
    fun tiles(
        shown: Set<QuickAction>,
        oneScreen: Boolean,
        field: (QuickAction) -> Boolean = { false },
    ): List<QuickAction> = QuickAction.entries.filter { it in shown && offered(it, oneScreen, field) }
}

/**
 * TURBO A on the Susanoo backend (the QUICK MENU's TURBO tile): PokeDaisy's own semantics, mirrored from
 * [com.pokedaisy.app.GbaInput.turboLatch] and `EmulatorEngine`'s pulse - while TURBO A is ON and A is HELD, A leaves the steady
 * mask and is pulsed two game frames on, two off (~15 Hz at 60 fps). It is not auto-fire: with A not held, nothing is sent.
 * [split] is the whole rule, pure, so the pattern is tested without a device.
 */
object SusanooTurbo {
    /** The bit of A on the RetroPad ([RetroPad.A]). */
    const val A = 1 shl RetroPad.A

    /**
     * The masks for [held] (keys, stick and touch, as RetroPad bits) with TURBO A [on]: (steady, pulsed). A is in
     * [pulsed] only while it is held with TURBO on, and never in both.
     */
    fun split(held: Int, on: Boolean): Pair<Int, Int> {
        if (!on || held and A == 0) return held to 0
        return (held and A.inv()) to A
    }
}
