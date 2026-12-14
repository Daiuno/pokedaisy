package com.pokedaisy.app.companion.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [StaleBattlers]: a Game Boy battle's first moments still hold the last battle's foe in wEnemyMon. */
class StaleBattlersTest {
    private val pika = Mon(25, 12, 30, 30, 0L, IntArray(4), IntArray(4))
    private fun battler(species: Int, level: Int) = BattleMon(species, level, 0, 0, 10, 10, 0L, IntArray(4), IntArray(4))
    private val none = battler(0, 0)
    private fun mons(foe: BattleMon, player: BattleMon = battler(25, 12)) = listOf(player, foe, none, none)
    private val oldFoe = byteArrayOf(19, 3, 1)
    private val newFoe = byteArrayOf(16, 5, 2)

    @Test fun theLastBattlesFoeIsHiddenUntilTheNewOneIsIn() {
        val s = StaleBattlers()
        assertTrue(s.fresh(true, 1000, oldFoe, mons(battler(19, 3)), listOf(pika)))
        assertTrue(s.fresh(false, 1500, ByteArray(0), mons(none), listOf(pika)))
        assertFalse(s.fresh(true, 2000, oldFoe, mons(battler(19, 3)), listOf(pika)))
        assertTrue(s.fresh(true, 2030, newFoe, mons(battler(16, 5)), listOf(pika)))
        // Once fresh, the battle stays shown.
        assertTrue(s.fresh(true, 2060, oldFoe, mons(battler(19, 3)), listOf(pika)))
    }

    @Test fun aPlayerBattlerNotInThePartyWaits() {
        val s = StaleBattlers()
        assertFalse(s.fresh(true, 100, newFoe, mons(battler(16, 5), player = battler(4, 9)), listOf(pika)))
        assertTrue(s.fresh(true, 130, newFoe, mons(battler(16, 5)), listOf(pika)))
    }

    @Test fun theSameBytesAtTheSameTimeAreNotStale() {
        val s = StaleBattlers()
        assertTrue(s.fresh(true, 1000, oldFoe, mons(battler(19, 3)), listOf(pika)))
        s.fresh(false, 1000, ByteArray(0), mons(none), listOf(pika))
        assertTrue(s.fresh(true, 1000, oldFoe, mons(battler(19, 3)), listOf(pika)))
    }

    @Test fun itGivesUpAfterTenSeconds() {
        val s = StaleBattlers()
        s.fresh(true, 1000, oldFoe, mons(battler(19, 3)), listOf(pika))
        s.fresh(false, 1100, ByteArray(0), mons(none), listOf(pika))
        assertFalse(s.fresh(true, 1200, oldFoe, mons(battler(19, 3)), listOf(pika)))
        assertTrue(s.fresh(true, 1900, oldFoe, mons(battler(19, 3)), listOf(pika)))
    }
}
