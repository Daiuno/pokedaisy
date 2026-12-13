package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.pokedaisy.app.companion.data.BATTLE_INPUT_BUSY
import com.pokedaisy.app.companion.data.BATTLE_INPUT_PARTY_OPEN
import com.pokedaisy.app.companion.data.GameField

/** Two screens, a DS battle's bag / party: the touch screen comes up over the companion and goes again after. */
class DsBottomBattleTest {
    @Test fun theGamesPartyTakesTheDisplayAndGivesItBack() {
        val d = DsBottomBattle()
        assertNull(d.next(screenUp = false, showingCompanion = true))   // the action menu
        assertEquals(false, d.next(screenUp = true, showingCompanion = true))   // POKEMON: the touch screen
        assertNull(d.next(screenUp = true, showingCompanion = false))   // still up: nothing every sample
        assertEquals(true, d.next(screenUp = false, showingCompanion = false))   // closed: the companion back
    }

    @Test fun aPlayerOnTheTouchScreenIsLeftThere() {
        val d = DsBottomBattle()
        assertNull(d.next(screenUp = true, showingCompanion = false))
        assertNull(d.next(screenUp = false, showingCompanion = false))
    }

    @Test fun thePlayersOwnSwitchWhileItsUpStays() {
        val d = DsBottomBattle()
        assertEquals(false, d.next(screenUp = true, showingCompanion = true))
        assertNull(d.next(screenUp = true, showingCompanion = true))   // they went back to the companion: left alone
        assertNull(d.next(screenUp = false, showingCompanion = true))   // and it's already showing
    }

    // Platinum headless, a level-up with four moves known: the YES / NO read TOUCH, the forget list TOUCH + TOUCH_FADES, with
    // a gap of about a second between them in which neither reads.
    @Test fun aMoveLearningPromptIsTheTouchScreensAndBridgesItsGaps() {
        val yesNo = GameField.BATTLE or GameField.TOUCH
        val list = yesNo or GameField.TOUCH_FADES
        assertTrue(DsBottomBattle.asksOnTouchScreen(yesNo, BATTLE_INPUT_BUSY))
        assertTrue(DsBottomBattle.asksOnTouchScreen(list, BATTLE_INPUT_BUSY))
        val d = DsBottomBattle()
        assertTrue(d.wantsTouchScreen(screenUp = false, prompt = true, nowMs = 10_000))
        assertTrue(d.wantsTouchScreen(screenUp = false, prompt = false, nowMs = 11_000))
        assertFalse(d.wantsTouchScreen(screenUp = false, prompt = false, nowMs = 12_001))
    }

    @Test fun theCommandsMovesPartyAndFieldAreNotPrompts() {
        assertFalse(DsBottomBattle.asksOnTouchScreen(GameField.BATTLE or GameField.TOUCH or GameField.TOUCH_BATTLE_MENU, BATTLE_INPUT_BUSY))
        assertFalse(DsBottomBattle.asksOnTouchScreen(GameField.BATTLE, BATTLE_INPUT_BUSY))
        assertFalse(DsBottomBattle.asksOnTouchScreen(GameField.TOUCH, BATTLE_INPUT_BUSY))
        // The party the companion steers is read by its own state, so its touch bit doesn't pull the display over.
        assertFalse(DsBottomBattle.asksOnTouchScreen(GameField.BATTLE or GameField.TOUCH or GameField.TOUCH_FADES, BATTLE_INPUT_PARTY_OPEN))
    }

    @Test fun noPromptNoHold() {
        assertFalse(DsBottomBattle().wantsTouchScreen(screenUp = false, prompt = false, nowMs = 0))
    }
}
