package com.pokedaisy.app.companion

import com.pokedaisy.app.Prefs
import com.pokedaisy.app.companion.data.BATTLE_INPUT_ACTION_SELECT
import com.pokedaisy.app.companion.data.BATTLE_INPUT_BUSY
import com.pokedaisy.app.companion.data.BATTLE_INPUT_MOVE_SELECT
import com.pokedaisy.app.companion.data.BATTLE_INPUT_NONE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameBattleUndoTest {
    private fun undo(on: Boolean = true) = GameBattleUndo(Prefs(PrefsCompanionSettingsTest.Store())).also { it.set(on) }

    /** One turn: the battle runs, then the action menu opens and the host writes the turn's state. */
    private fun GameBattleUndo.turn(slots: MutableList<Int>, allowed: Boolean = true) {
        onState(BATTLE_INPUT_BUSY, allowed)
        onState(BATTLE_INPUT_ACTION_SELECT, allowed)
        service { slots += it; true }
    }

    @Test
    fun countsTurnsAndGoesBackOneAtATime() {
        val u = undo()
        val written = mutableListOf<Int>()
        u.turn(written)
        assertEquals(0, u.turns, "At the first turn's menu there is nothing before it.")
        // Moving between the battle's menus is the same turn.
        u.onState(BATTLE_INPUT_MOVE_SELECT, true); u.service { error("not a new turn") }
        u.onState(BATTLE_INPUT_ACTION_SELECT, true); u.service { error("not a new turn") }
        u.turn(written)
        u.turn(written)
        assertEquals(listOf(0, 1, 2), written)
        assertEquals(2, u.turns)
        // At turn 3's menu, UNDO goes to turn 2's start.
        assertEquals(1, u.take())
        assertTrue(u.afterLoad())
        u.onState(BATTLE_INPUT_ACTION_SELECT, true); u.service { error("the loaded turn isn't a new one") }
        assertEquals(1, u.turns)
        assertEquals(0, u.take())
        assertTrue(u.afterLoad())
        u.onState(BATTLE_INPUT_ACTION_SELECT, true)
        assertEquals(0, u.turns)
        assertNull(u.take())
    }

    @Test
    fun midTurnUndoReturnsToThatTurnsStartAndTheRingKeepsThree() {
        val u = undo()
        val written = mutableListOf<Int>()
        repeat(5) { u.turn(written) }
        assertEquals(listOf(0, 1, 2, 0, 1), written)
        assertEquals(GameBattleUndo.MAX_TURNS - 1, u.turns)
        u.onState(BATTLE_INPUT_BUSY, true)
        assertEquals(GameBattleUndo.MAX_TURNS, u.turns)
        assertEquals(1, u.take(), "Mid-turn, UNDO loads the turn just picked.")
    }

    @Test
    fun anotherLoadTheBattlesEndAndDisallowedBattlesEmptyTheRing() {
        val u = undo()
        val written = mutableListOf<Int>()
        repeat(2) { u.turn(written) }
        assertFalse(u.afterLoad(), "Someone else's load")
        assertEquals(0, u.turns)
        repeat(2) { u.turn(written) }
        u.onState(BATTLE_INPUT_NONE, true)
        assertEquals(0, u.turns)
        repeat(2) { u.turn(written) }
        u.onState(BATTLE_INPUT_BUSY, false)
        assertEquals(0, u.turns)
        u.turn(written, allowed = false)
        assertEquals(0, u.turns)
    }

    @Test
    fun offOrAFailedCaptureNeverCounts() {
        val off = undo(on = false)
        off.turn(mutableListOf()); off.turn(mutableListOf())
        assertEquals(0, off.turns)
        val u = undo()
        u.onState(BATTLE_INPUT_BUSY, true); u.onState(BATTLE_INPUT_ACTION_SELECT, true)
        u.service { false }
        u.onState(BATTLE_INPUT_BUSY, true)
        assertEquals(0, u.turns)
    }

    @Test
    fun aFailedLoadKeepsThePickedTurn() {
        val u = undo()
        val written = mutableListOf<Int>()
        repeat(3) { u.turn(written) }
        assertEquals(1, u.take())
        u.loadFailed()
        assertEquals(2, u.turns)
        assertEquals(1, u.take())
    }
}
