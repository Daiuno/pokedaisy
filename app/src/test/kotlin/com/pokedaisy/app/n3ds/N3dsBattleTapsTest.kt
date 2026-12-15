package com.pokedaisy.app.n3ds

import com.pokedaisy.app.companion.data.BATTLE_INPUT_ACTION_SELECT
import com.pokedaisy.app.companion.data.BATTLE_INPUT_MOVE_SELECT
import com.pokedaisy.app.companion.data.BATTLE_INPUT_NONE
import com.pokedaisy.app.companion.data.BATTLE_INPUT_PARTY_OPEN
import org.junit.Assert.assertEquals
import org.junit.Test

/** The battle corner's picks against a simulated battle whose menu drops the first tap while it slides in (as Sun / Moon's
 * did headless): each pick is tapped again until the battle answers. */
class N3dsBattleTapsTest {
    /** A battle on its command menu: a tap on FIGHT opens the moves, one on a move starts the turn, but [drop] taps on
     * each menu are lost first. */
    private class Battle(val layout: N3dsBattleTaps.Layout, var drop: Int) {
        @Volatile var state = BATTLE_INPUT_ACTION_SELECT
        val taps = ArrayList<Pair<Int, Int>>()
        private var dropped = 0
        fun touch(down: Boolean, x: Int, y: Int) {
            if (!down) return
            synchronized(taps) { taps += x to y }
            if (dropped < drop) { dropped++; return }
            dropped = 0
            state = when {
                state == BATTLE_INPUT_ACTION_SELECT && (x to y) == layout.actions[0] -> BATTLE_INPUT_MOVE_SELECT
                state == BATTLE_INPUT_ACTION_SELECT && (x to y) == layout.actions[2] && layout.party != null -> BATTLE_INPUT_PARTY_OPEN
                state == BATTLE_INPUT_PARTY_OPEN && (x to y) == layout.switchPlate -> BATTLE_INPUT_NONE
                state == BATTLE_INPUT_ACTION_SELECT -> BATTLE_INPUT_NONE
                state == BATTLE_INPUT_MOVE_SELECT && (x to y) == layout.cancel -> BATTLE_INPUT_ACTION_SELECT
                state == BATTLE_INPUT_MOVE_SELECT && (x to y) in layout.moves -> BATTLE_INPUT_NONE
                else -> state
            }
        }
    }

    private fun play(drop: Int, layout: N3dsBattleTaps.Layout = N3dsBattleTaps.SM, pick: (N3dsBattleTaps) -> Unit): Battle {
        val b = Battle(layout, drop)
        val taps = N3dsBattleTaps({ b.state }, b::touch, layout)
        pick(taps)
        Thread.sleep(50)
        while (taps.busy) Thread.sleep(20)
        return b
    }

    @Test fun aMoveWhoseTapsWereDroppedIsTappedAgain() {
        val b = play(1) { it.selectMove(2) }
        assertEquals(BATTLE_INPUT_NONE, b.state)
        assertEquals(listOf(N3dsBattleTaps.SM.actions[0], N3dsBattleTaps.SM.actions[0], N3dsBattleTaps.SM.moves[2], N3dsBattleTaps.SM.moves[2]), b.taps)
    }

    @Test fun aTakenTapIsntRepeated() {
        val b = play(0) { it.selectAction(3) }
        assertEquals(BATTLE_INPUT_NONE, b.state)
        assertEquals(listOf(N3dsBattleTaps.SM.actions[3]), b.taps)
    }

    @Test fun aBattleThatNeverAnswersGetsThreeTaps() {
        val b = play(99) { it.selectAction(3) }
        assertEquals(BATTLE_INPUT_ACTION_SELECT, b.state)
        assertEquals(3, b.taps.size)
    }

    @Test fun aSwitchPressesPokemonThePlaceAndSwitch() {
        val xy = N3dsBattleTaps.XY
        val b = play(0, xy) { it.switchTo { 2 } }
        assertEquals(BATTLE_INPUT_NONE, b.state)
        assertEquals(listOf(xy.actions[2], xy.party!![2], xy.switchPlate), b.taps)
    }

    @Test fun aSwitchToTheOneOutOrNobodyPressesNothing() {
        assertEquals(emptyList<Pair<Int, Int>>(), play(0, N3dsBattleTaps.XY) { it.switchTo { 0 } }.taps)
        assertEquals(emptyList<Pair<Int, Int>>(), play(0, N3dsBattleTaps.XY) { it.switchTo { null } }.taps)
    }

    @Test fun sunAndMoonHaveNoSwitchYet() {
        val taps = N3dsBattleTaps({ BATTLE_INPUT_ACTION_SELECT }, { _, _, _ -> }, N3dsBattleTaps.SM)
        assertEquals(false, taps.canSwitch)
        assertEquals(true, N3dsBattleTaps({ BATTLE_INPUT_ACTION_SELECT }, { _, _, _ -> }, N3dsBattleTaps.ORAS).canSwitch)
    }

    /** The party screen's order: the one out first, a switch trading two places (Omega Ruby headless, 2026-12-15). */
    @Test fun thePartyScreensOrderFollowsTheSwitches() {
        val o = N3dsPartyOrder()
        val list = listOf(10, 20, 30, 40)
        o.update(list, 10)
        assertEquals(list, o.order)
        o.update(list, 30)
        assertEquals(listOf(30, 20, 10, 40), o.order)
        o.update(list, 20)
        assertEquals(listOf(20, 30, 10, 40), o.order)
        assertEquals(2, o.slotOf(10))
        // A state loaded mid-battle with the third one out: it goes first.
        val fresh = N3dsPartyOrder()
        fresh.update(list, 30)
        assertEquals(listOf(30, 20, 10, 40), fresh.order)
        // Another battle's party starts over.
        o.update(listOf(50, 60), 50)
        assertEquals(listOf(50, 60), o.order)
    }
}
