package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The PC snapshot's symbols (PcGameIds): the engine's names the preload adds in channel mode, mapped onto the ids the shared
 * quick menu checks compare (`FLY_MOVE`, `GBA_REPEL_KINDS`, `KeyItems.BIKES` / `RODS`), and the rule for a snapshot that names none.
 */
class PcGameIdsTest {
    @Test fun movesMapOntoTheSharedChecksIds() {
        assertEquals(19, PcGameIds.move("FLY"))   // FLY_MOVE
        assertEquals(148, PcGameIds.move("FLASH")) // FLASH_MOVE
        assertNull(PcGameIds.move("TACKLE"))       // a move the checks have no opinion on
        assertNull(PcGameIds.move(null))
        assertEquals(19, PcGameIds.move("fly"))    // the game's symbols are upper case; a lower one still maps
    }

    @Test fun itemsMapOntoTheRepelsBikesAndRodsTheChecksUse() {
        // GBA_REPEL_KINDS: 86 REPEL, 83 SUPERREPEL, 84 MAXREPEL
        assertEquals(86, PcGameIds.item("REPEL"))
        assertEquals(83, PcGameIds.item("SUPERREPEL"))
        assertEquals(84, PcGameIds.item("MAXREPEL"))
        // KeyItems.BIKES for an Essentials game: 360 BICYCLE, 259 MACH BIKE, 272 ACRO BIKE (a RACE BIKE rides the machine's)
        assertEquals(360, PcGameIds.item("BICYCLE"))
        assertEquals(259, PcGameIds.item("MACHBIKE"))
        assertEquals(272, PcGameIds.item("ACROBIKE"))
        assertEquals(259, PcGameIds.item("RACEBIKE"))
        // KeyItems.RODS: 264 SUPER, 263 GOOD, 262 OLD
        assertEquals(264, PcGameIds.item("SUPERROD"))
        assertEquals(263, PcGameIds.item("GOODROD"))
        assertEquals(262, PcGameIds.item("OLDROD"))
        assertNull(PcGameIds.item("POTION"))
    }

    @Test fun aRowWithNoMappingKeepsItsPlace() {
        // as before the symbols: a move's place in the list, an item's place in its pocket
        assertEquals(3, PcGameIds.moveId("TACKLE", 3))
        assertEquals(2, PcGameIds.moveId(null, 2))
        assertEquals(19, PcGameIds.moveId("FLY", 4)) // a known one is the engine's id, not the place
        assertEquals(5003, PcGameIds.itemId("POTION", 5003))
        assertEquals(1002, PcGameIds.itemId("", 1002))
        assertEquals(86, PcGameIds.itemId("REPEL", 1002))
    }

    @Test fun aSnapshotThatNamesSymbolsSaysSo() {
        // the shape the preload's channel encoder writes (a slice of the fixture's own snapshot)
        val withSym = """{"party":[{"name":"Moss","moves":[{"name":"Sky Hop","pp":15,"sym":"FLY"}]}],""" +
            """"bag":[{"name":"Items","items":[{"name":"Ward Spray","qty":1,"sym":"REPEL"}]}]}"""
        assertTrue(PcGameIds.named(withSym))
        assertTrue(PcGameIds.named("""{"sym":"BICYCLE"}"""))
        // whitespace after the colon (another encoder)
        assertTrue(PcGameIds.named("""{"sym" : "SUPERROD"}"""))
    }

    @Test fun aSnapshotWithoutSymbolsSaysSo() {
        // the mailbox's shape (the legacy path is byte-identical: no symbols), and an old channel preload's
        val without = """{"party":[{"name":"Moss","moves":[{"name":"Sky Hop","pp":15,"total":15}]}],""" +
            """"bag":[{"name":"Items","items":[{"name":"Ward Spray","qty":1}]}]}"""
        assertFalse(PcGameIds.named(without))
        assertFalse(PcGameIds.named(""))
        assertFalse(PcGameIds.named("""{"sym":""}""")) // an empty symbol isn't one
    }

    @Test fun theQuickMenuChecksSeeAPcSnapshotAsAGbaOneWould() {
        // what quickBlocked asks, on the rows a symbolized PC snapshot produces: FLY is in the party, REPEL/BIKES/RODS in the bag
        val party = listOf(listOf(PcGameIds.moveId("TACKLE", 1), PcGameIds.moveId("FLY", 2)))
        val bag = listOf(
            PcGameIds.itemId("REPEL", 2003), PcGameIds.itemId("BICYCLE", 3002), PcGameIds.itemId("SUPERROD", 3003),
        )
        val knowsFly = party.any { moves -> moves.any { it == FLY_MOVE_PC } }
        assertTrue("no one knows FLY", knowsFly)
        assertTrue("no REPEL", bag.any { it == 86 })
        assertTrue("no bike", bag.any { it in listOf(360, 259, 272) })
        assertTrue("no rod", bag.any { it in listOf(264, 263, 262) })
        // and a snapshot that names none keeps its place ids, which are not the checks' ids: the menu can't judge it, so it leaves
        // those checks to the game (SnapshotView.gameIdsKnown = false, set by PcGameIds.named)
        val plainBag = listOf(PcGameIds.itemId(null, 2003), PcGameIds.itemId(null, 3002), PcGameIds.itemId(null, 3003))
        assertFalse(plainBag.any { it == 86 })
        assertFalse(plainBag.any { it in listOf(360, 259, 272) })
        assertFalse(listOf(PcGameIds.moveId(null, 1), PcGameIds.moveId(null, 2)).any { it == FLY_MOVE_PC })
    }

    private companion object {
        /** FLY_MOVE of the shared checks (shared/src/commonMain/.../data/Fly.kt). */
        const val FLY_MOVE_PC = 19
    }
}
