package com.pokedaisy.app

import com.pokedaisy.app.companion.QuickAction

/**
 * The QUICK MENU in a Susanoo game (docs/specs/susanoo-backend.md, "Capabilities"). The menu is the shared one
 * ([com.pokedaisy.app.companion.ui.QuickMenu]); what it offers is this backend's: an action is a tile only when it does
 * something here. Absent engine functions remove their tiles, not the menu: with one screen the COMPANION tile is there
 * even though SAVE STATE, LOAD STATE, FF and the field moves are not.
 *
 * Pure (no Android, no Compose), so the rule is tested without a device.
 */
object SusanooQuickMenu {
    /**
     * The actions this backend runs. COMPANION opens the window; FF is the host's fast forward (a toggle, SusanooCore.fastForward).
     * Neither needs an engine function.
     */
    val IMPLEMENTED: Set<QuickAction> = setOf(QuickAction.COMPANION, QuickAction.FF)

    /** Offered now: implemented, and useful where the game is: COMPANION opens the window, which exists on one screen only. */
    fun offered(action: QuickAction, oneScreen: Boolean): Boolean = action in IMPLEMENTED && when (action) {
        QuickAction.COMPANION -> oneScreen
        QuickAction.FF -> true
        else -> false
    }

    /** The tiles to show: the player's chosen ones ([shown]) that are offered, in the menu's order. */
    fun tiles(shown: Set<QuickAction>, oneScreen: Boolean): List<QuickAction> =
        QuickAction.entries.filter { it in shown && offered(it, oneScreen) }
}
