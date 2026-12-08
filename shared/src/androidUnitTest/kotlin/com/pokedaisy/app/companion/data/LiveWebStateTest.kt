package com.pokedaisy.app.companion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveWebStateTest {
    private fun mon(species: Int, name: String, level: Int, hp: Int, max: Int, status: String = "", egg: Boolean = false,
                    moves: List<String> = emptyList(), stats: List<Int>? = null, shiny: Boolean = false) =
        MonView(species, name, level, hp, max, status, emptyList(), null, isEgg = egg, shiny = shiny,
            moves = moves.map { MoveView(it, "NORMAL", 10, 40) }, battleStats = stats)

    private val party = listOf(
        mon(6, "CHARIZARD", 36, 101, 120, moves = listOf("FLAMETHROWER", "SLASH")),
        mon(25, "PIKACHU", 20, 0, 50, status = "FNT"),
        mon(412, "EGG", 5, 20, 20, egg = true),
    )

    private val field = SnapshotView(
        connected = true, game = GameKind.FIRERED, regionMapSectionId = 88, party = party,
        location = LocationView("  ROUTE 4  ", null, 0, 0, 0, 0),
    )

    @Test fun nothingWithoutAGame() {
        assertNull(LiveWebState.of(SnapshotView(connected = false)))
        assertNull(LiveWebState.of(field.copy(game = null)))
        assertNull(LiveWebState.of(field.copy(party = emptyList())))
        assertNull(LiveWebState.of(field.copy(unsupported = true)))
    }

    @Test fun theField() {
        val s = LiveWebState.of(field, where = mapOf("region" to 0, "tile" to listOf(3, 4), "section" to 88))!!
        assertEquals(1, s["v"])
        assertEquals("ROUTE 4", s["place"])
        assertEquals(88, s["area"])
        assertNull(s["battle"])
        assertEquals(mapOf("region" to 0, "tile" to listOf(3, 4), "section" to 88), s["where"])
        @Suppress("UNCHECKED_CAST") val p = s["party"] as List<Map<String, Any?>>
        assertEquals(3, p.size)
        assertEquals(mapOf("s" to 6, "n" to "CHARIZARD", "l" to 36, "h" to 101, "m" to 120), p[0])
        assertEquals("FNT", p[1]["st"])
        assertEquals(true, p[2]["e"])
        assertTrue("party has no moves", p.none { "mv" in it })
    }

    @Test fun aBattle() {
        val snap = field.copy(
            inBattle = true, isTrainerBattle = true,
            battlePlayer = listOf(mon(6, "CHARIZARD", 36, 101, 120, moves = listOf("FLAMETHROWER", "SLASH", "", "WING ATTACK", "FLY"), stats = listOf(90, 80, 100, 110, 85))),
            battleOpponent = listOf(mon(121, "STARMIE", 38, 33, 100, shiny = true), mon(0, "", 0, 0, 0)),
        )
        @Suppress("UNCHECKED_CAST") val b = LiveWebState.of(snap)!!["battle"] as Map<String, Any?>
        assertEquals(true, b["trainer"])
        @Suppress("UNCHECKED_CAST") val foes = b["foes"] as List<Map<String, Any?>>
        assertEquals(listOf(mapOf("s" to 121, "n" to "STARMIE", "l" to 38, "p" to 33, "sh" to true)), foes)
        @Suppress("UNCHECKED_CAST") val mine = (b["mine"] as List<Map<String, Any?>>).single()
        assertEquals(listOf("FLAMETHROWER", "SLASH", "WING ATTACK"), mine["mv"])
        assertEquals(listOf(120, 90, 80, 100, 110, 85), mine["stats"])
    }

    @Test fun aWildBattleWithNothingReadIsNoBattle() {
        assertNull(LiveWebState.of(field.copy(inBattle = true))!!["battle"])
    }

    @Test fun hpPercent() {
        assertEquals(0, LiveWebState.hpPercent(0, 100))
        assertEquals(1, LiveWebState.hpPercent(1, 300))
        assertEquals(99, LiveWebState.hpPercent(299, 300))
        assertEquals(100, LiveWebState.hpPercent(300, 300))
        assertEquals(0, LiveWebState.hpPercent(5, 0))
    }
}
