package com.pokedaisy.app.companion.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The website's GUIDE sheet ([GuideWebSheet]) for the real saves: it parses, its bosses are the GUIDE's in order with the
 * teams NEXT BOSS shows, its areas carry wild Pokémon, and its progress block names the boss LEVEL CAP points at. A GBA
 * game needs its ROM (skipped without it); the Game Boy and DS games read their guide's own world.
 */
class GuideWebSheetTest {
    private fun check(name: String, snap: SnapshotView, wantWild: Boolean = true) {
        val s = GuideWebSheet.Source.of(snap)!!
        val text = GuideWebSheet.build(s, name)
        // GUIDE_SHEET_DIR: each sheet written there, to look at the cloud page's GUIDE tab on a real one (never committed).
        System.getenv("GUIDE_SHEET_DIR")?.let { java.io.File(it, "$name.json").writeText(text) }
        val o = JSONObject(text)
        assertEquals(name, GuideWebSheet.VERSION, o.getInt("v"))
        val bosses = o.getJSONArray("bosses")
        assertEquals(name, s.bosses.size, bosses.length())
        assertEquals(name, s.bosses.first().title, bosses.getJSONObject(0).getString("title"))
        // The first boss's first team is NEXT BOSS's: its species and levels.
        val want = s.party(s.bosses.first().teams(s.progress).first().second)!!.map { it.species to it.level }
        val mons = bosses.getJSONObject(0).getJSONArray("teams").getJSONObject(0).getJSONArray("mons")
        assertEquals(name, want, (0 until mons.length()).map { mons.getJSONObject(it).let { m -> m.getInt("s") to m.getInt("lv") } })
        val areas = o.getJSONArray("areas")
        val wild = (0 until areas.length()).count { areas.getJSONObject(it).has("wild") }
        if (wantWild) assertTrue("$name: areas with wild Pokémon ($wild)", wild > 5)
        // Every species the sheet writes is named in its species list.
        val named = o.getJSONArray("species").let { a -> (0 until a.length()).map { a.getJSONArray(it).getInt(0) }.toSet() }
        assertTrue(name, want.all { it.first in named })
        val p = GuideWebSheet.progress(s, snap)
        assertEquals(name, s.bosses.indexOfFirst { !it.isDone(s.progress) }.takeIf { it >= 0 }, p.next)
        // Same save, same key; the key never reads the ROM.
        assertEquals(name, GuideWebSheet.key(s), GuideWebSheet.key(GuideWebSheet.Source.of(snap)!!))
        println("$name: ${text.length / 1024} KB, ${bosses.length()} bosses, $wild areas with wild Pokémon, next ${p.next}, here ${p.here}")
    }

    @Test
    fun gbaSaves() {
        for ((fixture, rom, cfg, game) in listOf(
            Quad("firered_vanilla", "Pokemon - FireRed Version (USA, Europe) (Rev 1).gba", NATIVE_FIRERED_REV1, GameKind.FIRERED),
            Quad("emerald_vanilla", "Pokemon - Emerald Version (USA, Europe).gba", NATIVE_EMERALD_RETAIL, GameKind.EMERALD),
        )) {
            val reader = RomFileReader.load(RETAIL_ROM_DIR + rom) ?: continue
            activeGame = game
            PokedexSource.reader = reader
            GuideRomSource.romChanged()
            MapSections.romChanged()
            val t = cfg.guideTables!!
            val progress = readSaveProgress(FixtureMemoryReader.load(fixture), cfg, t)!!
            check(fixture, SnapshotView(connected = true, game = game, guideTables = t, progress = progress))
        }
    }

    @Test
    fun gameBoyAndDsSaves() {
        for ((fixture, game, progress) in listOf(
            Triple("red", GameKind.RED) { r: MemoryReader -> readGen1Telemetry(r, GEN1_RED).progress },
            Triple("crystal", GameKind.CRYSTAL) { r: MemoryReader -> readGen2Telemetry(r, GEN2_CRYSTAL).progress },
            Triple("platinum", GameKind.PLATINUM) { r: MemoryReader -> readGen4Telemetry(r, GEN4_PLATINUM_US).progress },
            Triple("black2", GameKind.BLACK2) { r: MemoryReader -> readGen5Telemetry(r, GEN5_BLACK2).progress },
        )) {
            activeGame = game
            val p = progress(FixtureMemoryReader.load(fixture))!!
            // The Game Boy guides' worlds don't list their wild maps ([GuideWorld.wildMaps]): bosses and area things only.
            check(fixture, SnapshotView(connected = true, game = game, progress = p), wantWild = game == GameKind.PLATINUM || game == GameKind.BLACK2)
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
