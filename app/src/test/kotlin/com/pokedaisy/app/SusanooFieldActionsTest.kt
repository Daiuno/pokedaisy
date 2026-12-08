package com.pokedaisy.app

import com.pokedaisy.app.companion.QuickAction
import com.pokedaisy.app.SusanooSaveNow.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Susanoo field actions over the game requests (SusanooFieldActions, SusanooFieldRequests): codes, offers, notices. */
class SusanooFieldActionsTest {
    private val engineOnly = listOf(QuickAction.FLY, QuickAction.FLIGHT, QuickAction.FLASH, QuickAction.REPEL, QuickAction.BIKE,
        QuickAction.ROD, QuickAction.WILD)

    @Test fun theRequestCodesAreTheCoresOwn() {
        assertEquals(1, SusanooFieldRequests.REQUEST_SAVE)
        assertEquals(2, SusanooFieldRequests.REQUEST_HEAL)
        assertEquals(3, SusanooFieldRequests.REQUEST_PC)
        assertEquals(2, SusanooFieldRequests.code(QuickAction.HEAL))
        assertEquals(3, SusanooFieldRequests.code(QuickAction.PC))
    }

    @Test fun onlyHealAndPcHaveACode() {
        assertEquals(setOf(QuickAction.HEAL, QuickAction.PC), SusanooFieldRequests.OFFERABLE)
        for (a in engineOnly + listOf(QuickAction.SAVE_STATE, QuickAction.TOUCH_SCREEN, QuickAction.COMPANION, QuickAction.FF)) {
            assertNull("$a has no request code", SusanooFieldRequests.code(a))
        }
    }

    @Test fun withTheSymbolsHealAndPcAreOffered() {
        val port = SusanooFieldActions.ByRequests({ true }, { 0 })
        assertTrue(port.offered(QuickAction.HEAL))
        assertTrue(port.offered(QuickAction.PC))
        for (a in engineOnly) assertFalse("$a not offered", port.offered(a))
    }

    @Test fun withoutTheSymbolsNothingIsOffered() {
        val port = SusanooFieldActions.ByRequests({ false }, { 0 })
        assertFalse(port.offered(QuickAction.HEAL))
        assertFalse(port.offered(QuickAction.PC))
        assertEquals(SusanooChannel.NOT_SUPPORTED_BY_CORE, port.submit(QuickAction.HEAL))
    }

    @Test fun theUnsupportedPortOffersNothing() {
        for (a in listOf(QuickAction.HEAL, QuickAction.PC)) {
            assertFalse(SusanooFieldActions.Unsupported.offered(a))
            assertEquals(SusanooChannel.NOT_SUPPORTED_BY_CORE, SusanooFieldActions.Unsupported.submit(a))
        }
    }

    @Test fun submitSendsTheCodeOfTheAction() {
        val sent = ArrayList<Int>()
        val port = SusanooFieldActions.ByRequests({ true }, { sent += it; 0 })
        assertEquals(0, port.submit(QuickAction.HEAL))
        assertEquals(0, port.submit(QuickAction.PC))
        assertEquals(SusanooChannel.NOT_SUPPORTED_BY_CORE, port.submit(QuickAction.FLY)) // no code: nothing is sent
        assertEquals(listOf(2, 3), sent)
    }

    @Test fun theQuickMenuOffersHealAndPcOnlyWithTheRequests() {
        val withRequests: (QuickAction) -> Boolean = { SusanooFieldActions.ByRequests({ true }, { 0 }).offered(it) }
        val without: (QuickAction) -> Boolean = { SusanooFieldActions.Unsupported.offered(it) }
        // the menu's own order (QuickAction's): PC before HEAL
        assertEquals(listOf(QuickAction.PC, QuickAction.HEAL),
            SusanooQuickMenu.tiles(setOf(QuickAction.HEAL, QuickAction.PC), oneScreen = true, field = withRequests))
        assertTrue(SusanooQuickMenu.tiles(setOf(QuickAction.HEAL, QuickAction.PC), oneScreen = true, field = without).isEmpty())
    }

    @Test fun healSaysHealedOnSuccessAndPcIsSilent() {
        assertEquals("Your POKéMON are fully healed.", SusanooFieldRequests.notice(QuickAction.HEAL, Outcome.SAVED))
        assertNull(SusanooFieldRequests.notice(QuickAction.PC, Outcome.SAVED))
    }

    @Test fun theFailuresSayWhy() {
        assertEquals(SusanooFieldRequests.NOT_NOW, SusanooFieldRequests.notice(QuickAction.HEAL, Outcome.NOT_NOW))
        assertEquals(SusanooFieldRequests.NOT_NOW, SusanooFieldRequests.notice(QuickAction.PC, Outcome.NOT_NOW))
        assertEquals(SusanooFieldRequests.CANT_HERE, SusanooFieldRequests.notice(QuickAction.PC, Outcome.CANT_SAVE))
        assertEquals(SusanooFieldRequests.FAILED, SusanooFieldRequests.notice(QuickAction.HEAL, Outcome.FAILED))
    }
}
