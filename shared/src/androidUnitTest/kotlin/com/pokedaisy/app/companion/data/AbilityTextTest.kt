package com.pokedaisy.app.companion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The summary's ABILITY text ([PokedexSource.abilityDescription]): the pointers before the names (FireRed) and after them
 * (Emerald), read from the retail ROMs. The games' prose isn't copied here: each ability gets text of its own, and both
 * games say the same. Skips a ROM that isn't here. */
class AbilityTextTest {
    @Test
    fun fireRedAndEmerald() {
        val seen = ArrayList<List<String?>>()
        for ((path, tables, game) in listOf(
            Triple(RomFileReader.FIRERED_REV1_PATH, POKEDEX_FIRERED_REV1, GameKind.FIRERED),
            Triple(RomFileReader.EMERALD_PATH, POKEDEX_EMERALD, GameKind.EMERALD),
        )) {
            val rom = RomFileReader.load(path)
            assumeTrue("ROM not on this machine: $path", rom != null)
            activeGame = game
            PokedexSource.reader = rom!!
            val texts = listOf("STENCH", "OVERGROW", "LEVITATE", "AIR LOCK").map { PokedexSource.abilityDescription(tables, it) }
            assertTrue(path, texts.all { !it.isNullOrBlank() && Gen3Text.UNKNOWN !in it })
            assertEquals(path, texts.size, texts.toSet().size)
            assertTrue(path, "GRASS" in texts[1]!!)
            assertEquals(path, null, PokedexSource.abilityDescription(tables, "NOT AN ABILITY"))
            seen += texts
        }
        if (seen.size == 2) assertEquals(seen[0], seen[1])
    }
}
