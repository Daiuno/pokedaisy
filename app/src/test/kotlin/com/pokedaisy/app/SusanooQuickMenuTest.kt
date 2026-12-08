package com.pokedaisy.app

import com.pokedaisy.app.companion.QuickAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The QUICK MENU's tiles in a Susanoo game (SusanooQuickMenu): only what runs here, and the menu stays up for it. */
class SusanooQuickMenuTest {
    private val needsEngine = listOf(
        QuickAction.SAVE_STATE, QuickAction.LOAD_STATE, QuickAction.FF, QuickAction.TURBO, QuickAction.PC, QuickAction.HEAL,
        QuickAction.FLY, QuickAction.FLIGHT, QuickAction.FLASH, QuickAction.REPEL, QuickAction.BIKE, QuickAction.ROD,
        QuickAction.WILD, QuickAction.TOUCH_SCREEN, QuickAction.SOFT_RESET,
    )

    @Test fun companionIsTheOnlyTileAndOnlyOnOneScreen() {
        assertTrue(SusanooQuickMenu.offered(QuickAction.COMPANION, oneScreen = true))
        assertFalse(SusanooQuickMenu.offered(QuickAction.COMPANION, oneScreen = false))
        assertEquals(setOf(QuickAction.COMPANION), SusanooQuickMenu.IMPLEMENTED)
    }

    @Test fun engineActionsAreNotOfferedInEitherLayout() {
        for (a in needsEngine) {
            assertFalse("$a one screen", SusanooQuickMenu.offered(a, oneScreen = true))
            assertFalse("$a two screens", SusanooQuickMenu.offered(a, oneScreen = false))
        }
    }

    @Test fun theMenuKeepsItsTilesWhenOthersAreAbsent() {
        // every action the player shows: only the one that runs here is a tile, so the menu is not empty on one screen
        val shown = QuickAction.entries.toSet()
        assertEquals(listOf(QuickAction.COMPANION), SusanooQuickMenu.tiles(shown, oneScreen = true))
    }

    @Test fun noMenuWhenNothingRunsHere() {
        assertTrue(SusanooQuickMenu.tiles(QuickAction.entries.toSet(), oneScreen = false).isEmpty())
        assertTrue(SusanooQuickMenu.tiles(emptySet(), oneScreen = true).isEmpty()) // the player took COMPANION off the menu
    }
}
