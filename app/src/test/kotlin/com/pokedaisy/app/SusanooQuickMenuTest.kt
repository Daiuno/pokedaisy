package com.pokedaisy.app

import com.pokedaisy.app.companion.QuickAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The QUICK MENU's tiles in a Susanoo game (SusanooQuickMenu): only what runs here, and the menu stays up for it. */
class SusanooQuickMenuTest {
    private val needsEngine = listOf(
        QuickAction.PC, QuickAction.HEAL, QuickAction.FLY, QuickAction.FLIGHT, QuickAction.FLASH, QuickAction.REPEL,
        QuickAction.BIKE, QuickAction.ROD, QuickAction.WILD, QuickAction.TOUCH_SCREEN, QuickAction.SOFT_RESET,
    )

    @Test fun theHostItselfRunsCompanionFastForwardAndTurbo() {
        assertTrue(SusanooQuickMenu.offered(QuickAction.COMPANION, oneScreen = true))
        assertFalse(SusanooQuickMenu.offered(QuickAction.COMPANION, oneScreen = false))
        assertTrue(SusanooQuickMenu.offered(QuickAction.FF, oneScreen = false))
        assertTrue(SusanooQuickMenu.offered(QuickAction.TURBO, oneScreen = false))
        assertEquals(
            setOf(QuickAction.COMPANION, QuickAction.FF, QuickAction.TURBO),
            SusanooQuickMenu.IMPLEMENTED,
        )
    }

    @Test fun engineActionsAreNotOffered() {
        for (a in needsEngine) {
            assertFalse("$a one screen", SusanooQuickMenu.offered(a, oneScreen = true))
            assertFalse("$a two screens", SusanooQuickMenu.offered(a, oneScreen = false))
        }
    }

    @Test fun noSaveStateTiles() {
        // A state is the emulated memory, not a save the game wrote: a PC game's saves are its own files (the companion's
        // SAVES tab), so neither tile is offered, with one screen or two.
        assertFalse(SusanooCapabilities.SAVE_STATES)
        for (a in listOf(QuickAction.SAVE_STATE, QuickAction.LOAD_STATE)) {
            assertFalse("$a one screen", SusanooQuickMenu.offered(a, oneScreen = true))
            assertFalse("$a two screens", SusanooQuickMenu.offered(a, oneScreen = false))
        }
    }

    @Test fun fieldActionsFollowTheirPort() {
        val takesBike: (QuickAction) -> Boolean = { it == QuickAction.BIKE }
        assertTrue(SusanooQuickMenu.offered(QuickAction.BIKE, oneScreen = false, field = takesBike))
        assertFalse(SusanooQuickMenu.offered(QuickAction.HEAL, oneScreen = false, field = takesBike))
        // the port nobody implements yet offers nothing
        assertFalse(SusanooQuickMenu.offered(QuickAction.BIKE, oneScreen = false, field = SusanooFieldActions.Unsupported::offered))
        assertEquals(SusanooChannel.NOT_SUPPORTED_BY_CORE, SusanooFieldActions.Unsupported.submit(QuickAction.BIKE))
    }

    @Test fun theMenuKeepsItsTilesWhenOthersAreAbsent() {
        val shown = QuickAction.entries.toSet()
        // The menu's own order (QuickAction.entries): FF and TURBO, with COMPANION last on one screen.
        val expected = buildList {
            if (SusanooCapabilities.SAVE_STATES) addAll(listOf(QuickAction.SAVE_STATE, QuickAction.LOAD_STATE))
            addAll(listOf(QuickAction.FF, QuickAction.TURBO))
        }
        assertEquals(expected + QuickAction.COMPANION, SusanooQuickMenu.tiles(shown, oneScreen = true))
        assertEquals(expected, SusanooQuickMenu.tiles(shown, oneScreen = false))
    }

    @Test fun noMenuWhenNothingRunsHere() {
        assertTrue(SusanooQuickMenu.tiles(setOf(QuickAction.HEAL, QuickAction.SOFT_RESET), oneScreen = false).isEmpty())
        assertTrue(SusanooQuickMenu.tiles(emptySet(), oneScreen = true).isEmpty()) // the player took every tile off
    }
}
