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
    /** The actions with no request code: PokeDaisy's own overlay, a cheat-shaped toggle, and the GBA/DS reset. */
    private val withoutCode = listOf(QuickAction.FLIGHT, QuickAction.WILD, QuickAction.SOFT_RESET, QuickAction.TOUCH_SCREEN)

    @Test fun theRequestCodesAreTheCoresOwn() {
        assertEquals(1, SusanooFieldRequests.REQUEST_SAVE)
        assertEquals(2, SusanooFieldRequests.REQUEST_HEAL)
        assertEquals(3, SusanooFieldRequests.REQUEST_PC)
        assertEquals(4, SusanooFieldRequests.REQUEST_FLY)
        assertEquals(5, SusanooFieldRequests.REQUEST_FLASH)
        assertEquals(6, SusanooFieldRequests.REQUEST_REPEL)
        assertEquals(7, SusanooFieldRequests.REQUEST_BIKE)
        assertEquals(8, SusanooFieldRequests.REQUEST_ROD)
        assertEquals(9, SusanooFieldRequests.REQUEST_WILD)
        assertEquals(mapOf(
            QuickAction.HEAL to 2, QuickAction.PC to 3, QuickAction.FLY to 4, QuickAction.FLASH to 5,
            QuickAction.REPEL to 6, QuickAction.BIKE to 7, QuickAction.ROD to 8,
        ), SusanooFieldRequests.OFFERABLE.associateWith { SusanooFieldRequests.code(it) })
    }

    @Test fun wildFlightAndSoftResetHaveNoCode() {
        for (a in withoutCode + listOf(QuickAction.SAVE_STATE, QuickAction.COMPANION, QuickAction.FF)) {
            assertNull("$a has no request code", SusanooFieldRequests.code(a))
        }
        // WILD's code exists in the core, but there is no safe Essentials equivalent: the host doesn't offer it
        assertFalse(QuickAction.WILD in SusanooFieldRequests.OFFERABLE)
        assertFalse(QuickAction.FLIGHT in SusanooFieldRequests.OFFERABLE)
        assertFalse(QuickAction.SOFT_RESET in SusanooFieldRequests.OFFERABLE)
    }

    @Test fun withTheSymbolsTheOfferableActionsAreOffered() {
        val port = SusanooFieldActions.ByRequests({ true }, { 0 })
        for (a in SusanooFieldRequests.OFFERABLE) assertTrue("$a offered", port.offered(a))
        for (a in withoutCode) assertFalse("$a not offered", port.offered(a))
    }

    @Test fun anActionTheGameRefusedIsNotOfferedAgain() {
        // what the activity does after an answer of -2: the action joins the refused set, and the port stops offering it
        val refused = HashSet<QuickAction>()
        val port = SusanooFieldActions.ByRequests({ it !in refused }, { 0 })
        assertTrue(port.offered(QuickAction.FLY))
        refused += QuickAction.FLY
        assertFalse(port.offered(QuickAction.FLY))
        assertTrue(port.offered(QuickAction.BIKE))
        assertEquals(SusanooChannel.NOT_SUPPORTED_BY_CORE, port.submit(QuickAction.FLY))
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
        for (a in SusanooFieldRequests.OFFERABLE) assertEquals(0, port.submit(a))
        assertEquals(SusanooChannel.NOT_SUPPORTED_BY_CORE, port.submit(QuickAction.WILD)) // no code: nothing is sent
        assertEquals(listOf(2, 3, 4, 5, 6, 7, 8), sent)
    }

    @Test fun theLogNamesTheRequestAndItsOutcomeIsNeutral() {
        assertEquals("SAVE", SusanooFieldRequests.name(1))
        assertEquals("HEAL", SusanooFieldRequests.name(2))
        assertEquals("PC", SusanooFieldRequests.name(3))
        assertEquals("FLY", SusanooFieldRequests.name(4))
        assertEquals("FLASH", SusanooFieldRequests.name(5))
        assertEquals("REPEL", SusanooFieldRequests.name(6))
        assertEquals("BIKE", SusanooFieldRequests.name(7))
        assertEquals("ROD", SusanooFieldRequests.name(8))
        assertEquals("WILD", SusanooFieldRequests.name(9))
        assertEquals("REQUEST 42", SusanooFieldRequests.name(42))
        // the outcome is the request's, not the save's: OK, never "SAVED", for every request
        assertEquals("OK", SusanooSaveNow.label(SusanooSaveNow.Outcome.OK))
        assertEquals("NOT_NOW", SusanooSaveNow.label(SusanooSaveNow.Outcome.NOT_NOW))
        assertEquals("UNSUPPORTED", SusanooSaveNow.label(SusanooSaveNow.Outcome.UNSUPPORTED))
        assertEquals("FAILED", SusanooSaveNow.label(SusanooSaveNow.Outcome.FAILED))
    }

    @Test fun everyRequestTakesNoArgumentHere() {
        // FLY would name a destination in its argument; this host passes 0 and the game picks through its own map
        for (a in SusanooFieldRequests.OFFERABLE) assertEquals(0, SusanooFieldRequests.arg(a))
    }

    @Test fun theQuickMenuOffersTheFieldActionsOnlyWithTheRequests() {
        val withRequests: (QuickAction) -> Boolean = { SusanooFieldActions.ByRequests({ true }, { 0 }).offered(it) }
        val without: (QuickAction) -> Boolean = { SusanooFieldActions.Unsupported.offered(it) }
        val chosen = setOf(QuickAction.HEAL, QuickAction.PC, QuickAction.FLY, QuickAction.FLASH, QuickAction.REPEL,
            QuickAction.BIKE, QuickAction.ROD, QuickAction.WILD, QuickAction.FLIGHT)
        // the menu's own order (QuickAction's); WILD and FLIGHT stay off
        assertEquals(listOf(QuickAction.PC, QuickAction.HEAL, QuickAction.FLY, QuickAction.FLASH, QuickAction.REPEL,
            QuickAction.BIKE, QuickAction.ROD), SusanooQuickMenu.tiles(chosen, oneScreen = true, field = withRequests))
        assertTrue(SusanooQuickMenu.tiles(chosen, oneScreen = true, field = without).isEmpty())
    }

    @Test fun healSaysHealedOnSuccessAndTheGamesOwnScreensAreSilent() {
        assertEquals("Your POKéMON are fully healed.", SusanooFieldRequests.notice(QuickAction.HEAL, Outcome.OK))
        // PC, FLY, FLASH, REPEL, BIKE and ROD do it in the game's own screen or message: the host adds nothing
        for (a in listOf(QuickAction.PC, QuickAction.FLY, QuickAction.FLASH, QuickAction.REPEL, QuickAction.BIKE, QuickAction.ROD)) {
            assertNull("$a silent", SusanooFieldRequests.notice(a, Outcome.OK))
        }
    }

    @Test fun theFailuresSayWhy() {
        assertEquals(SusanooFieldRequests.NOT_NOW, SusanooFieldRequests.notice(QuickAction.HEAL, Outcome.NOT_NOW))
        assertEquals(SusanooFieldRequests.NOT_NOW, SusanooFieldRequests.notice(QuickAction.PC, Outcome.NOT_NOW))
        assertEquals(SusanooFieldRequests.CANT_HERE, SusanooFieldRequests.notice(QuickAction.PC, Outcome.UNSUPPORTED))
        assertEquals(SusanooFieldRequests.FAILED, SusanooFieldRequests.notice(QuickAction.HEAL, Outcome.FAILED))
    }
}
