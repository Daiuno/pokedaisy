package com.pokedaisy.app

import com.pokedaisy.app.companion.QuickAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The QUICK MENU's tiles in a Susanoo game (SusanooQuickMenu): only what runs here, and the menu stays up for it. */
class SusanooQuickMenuTest {
    private val needsEngine = listOf(
        QuickAction.SAVE_STATE, QuickAction.LOAD_STATE, QuickAction.TURBO, QuickAction.PC, QuickAction.HEAL,
        QuickAction.FLY, QuickAction.FLIGHT, QuickAction.FLASH, QuickAction.REPEL, QuickAction.BIKE, QuickAction.ROD,
        QuickAction.WILD, QuickAction.TOUCH_SCREEN, QuickAction.SOFT_RESET,
    )

    @Test fun companionIsTheOnlyTileAndOnlyOnOneScreen() {
        assertTrue(SusanooQuickMenu.offered(QuickAction.COMPANION, oneScreen = true))
        assertFalse(SusanooQuickMenu.offered(QuickAction.COMPANION, oneScreen = false))
        assertEquals(setOf(QuickAction.COMPANION, QuickAction.FF), SusanooQuickMenu.IMPLEMENTED)
        assertTrue(SusanooQuickMenu.offered(QuickAction.FF, oneScreen = false)) // FF is the host's: on either layout
    }

    @Test fun engineActionsAreNotOfferedInEitherLayout() {
        for (a in needsEngine) {
            assertFalse("$a one screen", SusanooQuickMenu.offered(a, oneScreen = true))
            assertFalse("$a two screens", SusanooQuickMenu.offered(a, oneScreen = false))
        }
    }

    @Test fun theMenuKeepsItsTilesWhenOthersAreAbsent() {
        // every action the player shows: only those that run here are tiles, in the menu's order
        val shown = QuickAction.entries.toSet()
        assertEquals(listOf(QuickAction.FF, QuickAction.COMPANION), SusanooQuickMenu.tiles(shown, oneScreen = true))
        assertEquals(listOf(QuickAction.FF), SusanooQuickMenu.tiles(shown, oneScreen = false))
    }

    @Test fun noMenuWhenNothingRunsHere() {
        assertTrue(SusanooQuickMenu.tiles(setOf(QuickAction.SAVE_STATE, QuickAction.TURBO), oneScreen = false).isEmpty())
        assertTrue(SusanooQuickMenu.tiles(emptySet(), oneScreen = true).isEmpty()) // the player took COMPANION off the menu
    }
}
