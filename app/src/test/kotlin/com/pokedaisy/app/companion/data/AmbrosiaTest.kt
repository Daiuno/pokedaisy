package com.pokedaisy.app.companion.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import okio.Path.Companion.toOkioPath

/**
 * Ambrosia v3.2.1 on its own save, a new game played headless (the ambrosia* fixtures' READMEs): Crystal's reader at its
 * addresses, over its own 253 species ids, moves, items, chart and places. The art, dex and field tests read the cart
 * (skipped without it).
 */
class AmbrosiaTest {
    private fun dump(fixture: String) = FixtureMemoryReader.load(fixture)
    private val gbc = File(File(RETAIL_ROM_DIR).parentFile, "gbc")

    private val ambrosia: ByteArray get() {
        val f = File(gbc, "Pokemon Ambrosia (v3.2.1).gbc")
        assumeTrue("${f.name} not on this machine", f.isFile)
        return f.readBytes()
    }

    @After
    fun reset() {
        activeGame = GameKind.FIRERED
        activeGen2 = GEN2_CRYSTAL
        Gen1Dex.rom = null
    }

    private fun play() {
        activeGame = GameKind.AMBROSIA
        activeGen2 = GEN2_AMBROSIA
    }

    @Test
    fun `party, pockets, money and location`() {
        play()
        val t = readGen2Telemetry(dump("ambrosia"), GEN2_AMBROSIA)
        assertFalse(t.inBattle)
        assertEquals(listOf("Charmander", "Mudkip", "Pikachu", "Eevee", "Gastly", "Drilbur"), t.party.map { speciesName(it.species) })
        assertEquals(listOf(14, 12, 11, 10, 11, 13), t.party.map { it.level })
        assertEquals(3000L, t.money)
        val names = t.items.map { itemName(it.itemId) }
        assertTrue(names.toString(), names.containsAll(listOf("Potion", "Antidote", "Bicycle", "Poké Ball")))
        assertEquals(10, t.items.first { itemName(it.itemId) == "Poké Ball" }.quantity)
        assertEquals("New Bark Town", lookupLocation(t.regionMapSectionId).mapSecName)
        assertEquals(6, t.pokedex!!.caught.size)
    }

    @Test
    fun `its own species, types, moves and items`() {
        play()
        assertEquals("Venipede", speciesName(10))
        assertEquals("Arceus", speciesName(253))
        assertEquals("Fairy", typeName(6))
        assertEquals("TM01", itemName(gen2TmItemsAmbrosia[0]))
        assertEquals(0xC1, gen2TmItemsAmbrosia[0])
        assertEquals("HM01", itemName(gen2TmItemsAmbrosia[50]))
        // FIRE into GRASS, and a move's type with its category bits taken off.
        assertEquals(200, singleTypeMultiplierPct(20, 22))
        assertEquals(0, lookupMove(33).type)   // Tackle: NORMAL
    }

    @Test
    fun `a wild battle and its menu`() {
        play()
        val t = readGen2Telemetry(dump("ambrosia_battle"), GEN2_AMBROSIA)
        assertTrue(t.inBattle)
        assertEquals(false, t.isTrainerBattle)
        assertEquals("Charmander", speciesName(t.battleMons[BATTLE_POS_PLAYER_LEFT].species))
        assertEquals("Venipede", speciesName(t.battleMons[BATTLE_POS_OPPONENT_LEFT].species))
        assertEquals(5, t.battleMons[BATTLE_POS_OPPONENT_LEFT].level)
        assertEquals(BATTLE_INPUT_ACTION_SELECT to 3, readGen2BattleInput(dump("ambrosia_battle"), GEN2_AMBROSIA))
        assertEquals(BATTLE_INPUT_NONE to -1, readGen2BattleInput(dump("ambrosia"), GEN2_AMBROSIA))
    }

    @Test
    fun `the field calls' code is the cart's`() {
        val rom = ambrosia
        play()
        assertTrue(GbField.forGame(GameKind.AMBROSIA) === GbField.Ambrosia)
        assertTrue(GbField.Ambrosia.codeMatches { off, len -> if (off + len <= rom.size) rom.copyOfRange(off.toInt(), (off + len).toInt()) else null })
        // QUICK HATCH: CountStep and DoEggStep on its wStepCount.
        assertTrue(GbField.Ambrosia.hatchMatches { off, len -> if (off + len <= rom.size) rom.copyOfRange(off.toInt(), (off + len).toInt()) else null })
    }

    @Test
    fun `art - a follower's icon a species, each in its palette, the egg, both maps`() {
        val rom = ambrosia
        val out = File("build/gen2-art-ambrosia")
        out.deleteRecursively()
        val wrote = Gen2Art.extractTo(rom, out.toOkioPath())
        assertTrue(Gen2Art.AMBROSIA_FONT in wrote)
        for (map in Gen2Art.AMBROSIA_TOWN_MAPS) assertTrue(map, "regionmap/$map.png" in wrote)
        val icons = Gen2Art.icons(rom, Gen2Art.AMBROSIA)
        assertEquals(254, icons.size)
        for ((id, icon) in icons) assertTrue("$id is blank", icon.argb.any { it != 0 })
        assertTrue(icons.containsKey(0xFE))
        assertNotEquals(icons.getValue(1).argb.filter { it != 0 }.toSet(), icons.getValue(4).argb.filter { it != 0 }.toSet())
    }

    @Test
    fun `the game-option patches found in the cart`() {
        val f = GbGamePatches.find(ambrosia)!!
        println("ambrosia patches: tms=${f.tms.size} text=${f.text != null} beep=${f.beep != null} poison=${f.poison != null} " +
            "exp=${f.exp != null} modern=${f.exp?.modern} run=${f.run != null} cap=${f.cap != null} hm=${f.hm != null} " +
            "catch=${f.catchAll != null} fish=${f.fish != null}")
    }

    @Test
    fun `dex pages from the cart`() {
        val rom = ambrosia
        play()
        val t = GEN2_DEX_AMBROSIA
        assertEquals(253, t.dexCount)
        assertEquals(10, t.speciesOf(10))
        Gen1Dex.rom = rom
        val page = Gen2Dex.entry(t, 10)
        assertTrue(page.toString(), page != null && page.category.contains("Centipede", ignoreCase = true))
        assertTrue(page.toString(), page!!.description.contains("venomous bite"))
        assertEquals(10, page.national)
        assertTrue("no front picture", Gen2Dex.frontPixels(t, 10) != null)
        assertTrue("no item text", Gen2Dex.itemDescription(t, 18).isNotEmpty())
        // EVOLVE and MOVES from its EvosAttacks: CHARMANDER at 16, VENIPEDE at 20; no trade evolutions in this game.
        val e = GbLearnsets.evolutions(POKEDEX_AMBROSIA, rom)!!
        assertEquals(listOf(EvoLink(4, 5, listOf(EvoReq.Level(16)))), e[4])
        assertEquals(listOf(EvoLink(10, 11, listOf(EvoReq.Level(20)))), e[10])
        assertTrue(e.values.flatten().none { EvoReq.Trade in it.reqs })
        assertEquals(1, GbLearnsets.levelUp(POKEDEX_AMBROSIA, 10, rom)!!.first().level)
    }
}
