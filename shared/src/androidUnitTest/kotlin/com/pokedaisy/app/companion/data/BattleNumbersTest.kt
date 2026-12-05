package com.pokedaisy.app.companion.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The Battle Cockpit's numbers: hits to faint the foe, who moves first, the BEST move. Worked out by hand with Gen 3's formula. */
class BattleNumbersTest {
    private var prior = activeGame
    @Before fun setUp() { prior = activeGame; activeGame = GameKind.FIRERED }
    @After fun tearDown() { activeGame = prior }

    private fun mon(
        types: List<String>, stats: List<Int>?, hp: Int = 100, maxHp: Int = 100, stages: List<Int>? = null, status: String = "",
        moves: List<MoveView> = emptyList(),
    ) = MonView(1, "X", 50, hp, maxHp, status, types, null, moves = moves, battleStats = stats, statStages = stages)

    // Power 40 Normal vs Normal, Lv50, Attack = Defense = 100: ((22 * 40 * 100 / 100) / 50 + 2) = 19, x1.5 = 28 max, 23 min.
    private val tackle = MoveView("T", "Normal", 35, 40, vs = listOf(MoveVsFoe("F", "1x", 100)), id = 33)

    @Test
    fun `hits to faint the foe from the HP it has left`() {
        val you = mon(listOf("Normal"), listOf(100, 100, 100, 100, 100))
        // 100 HP: 4 hits at 28, 5 at 23.
        val d = damageRange(you, mon(listOf("Normal"), listOf(100, 100, 100, 100, 100)), tackle)!!
        assertEquals(4, d.hitsMin)
        assertEquals(5, d.hitsMax)
        assertEquals("4HKO?", d.hitsLabel)
        // 46 HP: 2 hits whatever the rolls (2 x 23 = 46).
        assertEquals("2HKO", damageRange(you, mon(listOf("Normal"), listOf(100, 100, 100, 100, 100), hp = 46), tackle)!!.hitsLabel)
        // One hit: the label already says KO.
        assertNull(damageRange(you, mon(listOf("Normal"), listOf(100, 100, 100, 100, 100), hp = 20), tackle)!!.hitsLabel)
        // Past 4 hits: nothing.
        assertNull(damageRange(you, mon(listOf("Normal"), listOf(100, 100, 100, 100, 100), hp = 200, maxHp = 200), tackle)!!.hitsLabel)
    }

    @Test
    fun `who moves first by Speed, its stage and paralysis`() {
        val you = mon(listOf("Normal"), listOf(100, 100, 80, 100, 100))
        val foe = mon(listOf("Normal"), listOf(100, 100, 60, 100, 100))
        assertEquals(TurnOrder.YOU_FIRST, turnOrder(you, foe))
        // -1 Speed: 80 x 2 / 3 = 53, under 60.
        assertEquals(TurnOrder.FOE_FIRST, turnOrder(you.copy(statStages = listOf(0, 0, -1, 0, 0)), foe))
        // Paralysis quarters it in Gen 3: 80 / 4 = 20.
        assertEquals(TurnOrder.FOE_FIRST, turnOrder(you.copy(status = "PAR"), foe))
        assertEquals(TurnOrder.TIE, turnOrder(you, foe.copy(battleStats = listOf(100, 100, 80, 100, 100))))
        assertNull(turnOrder(you, foe.copy(battleStats = null)))
    }

    @Test
    fun `the BEST move faints the foe soonest`() {
        val water = MoveView("S", "Water", 15, 95, vs = listOf(MoveVsFoe("F", "2x", 200)), id = 57)
        val growl = MoveView("G", "Normal", 40, 0, vs = emptyList(), id = 45)
        val you = mon(listOf("Normal"), listOf(100, 100, 100, 100, 100), moves = listOf(growl, tackle, water))
        val foe = mon(listOf("Fire"), listOf(100, 100, 100, 100, 100))
        assertEquals(2, bestMoveIndex(you, foe))
        // Out of PP: not a pick, and one damaging move left is no choice.
        assertNull(bestMoveIndex(you.copy(moves = listOf(growl, tackle, water.copy(pp = 0))), foe))
        // A move that faints its user is never the pick.
        val boom = MoveView("E", "Normal", 5, 250, vs = listOf(MoveVsFoe("F", "1x", 100)), id = 153)
        assertEquals(2, bestMoveIndex(you.copy(moves = listOf(boom, tackle, water)), foe))
    }
}

/** SUGGESTIONS' numbers: a party Pokémon's BEST move against the foe. */
class BestPickTest {
    private var prior = activeGame
    @Before fun setUp() { prior = activeGame; activeGame = GameKind.FIRERED }
    @After fun tearDown() { activeGame = prior }

    private val even = listOf(100, 100, 100, 100, 100)
    private val tackle = MoveView("T", "Normal", 35, 40, id = 33)

    @Test
    fun `SUGGESTIONS' pick is the move BEST tags`() {
        val foe = MonView(1, "X", 50, 100, 100, "", listOf("Normal"), null, moves = listOf(tackle),
            battleStats = even, statStages = List(7) { 0 })
        val weak = MoveView("W", "Normal", 35, 20, id = 1)
        val mate = MonView(2, "M", 50, 100, 100, "", listOf("Normal"), null, moves = listOf(weak, tackle),
            stats = MonStats(List(6) { 0 }, List(6) { 0 }, 0, listOf(100) + even))
        val (mv, d) = bestPick(mate, foe)!!
        assertEquals("T", mv.name)
        assertEquals(28, d.maxPct)
        // One damaging move: nothing to choose between.
        assertNull(bestPick(mate.copy(moves = listOf(tackle)), foe))
    }
}
