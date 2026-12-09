package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The save states' file layout and load rule (SusanooStates): `states/s-<key>/slot<N>.state` with its sidecar, and a state that
 * may only be loaded while the game's saves are the ones it was taken from. The blob itself is native and opaque; these are the
 * names and the rule.
 */
class SusanooStatesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A game's Game.ini (its identity is its canonical path) and the save folder the key maps to. */
    private fun game(name: String = "games/one"): File =
        File(tmp.root, "$name/Game.ini").apply {
            parentFile?.mkdirs()
            writeText("[Game]\nTitle=Fixture\n")
        }

    @Test fun theFoldersAreTheGamesOwnAndSeparate() {
        val ini = game()
        val key = SusanooSaves.key(ini)
        assertTrue(key.startsWith("s-")) // the identity key the save folder has too
        val root = File(tmp.root, "susanoo/states")
        assertEquals(File(root, key), SusanooStates.dirFor(root, ini))
        assertEquals(File(root, "$key/slot0.state"), SusanooStates.file(root, ini, 0))
        // another game (another Game.ini) gets another folder: states never cross games
        val other = game("games/two")
        assertNotEquals(SusanooStates.dirFor(root, ini), SusanooStates.dirFor(root, other))
        // and a slot outside the app's slots is no file at all
        assertNull(SusanooStates.file(root, ini, 10))
        assertNull(SusanooStates.file(root, ini, -1))
        // the folder sits beside the saves (`saves/s-<key>`, `states/s-<key>`), not inside them
        val susanooRoot = File(tmp.root, "susanoo")
        assertEquals(File(susanooRoot, "saves/$key"), SusanooSaves.savesOf(susanooRoot, key))
        assertEquals(File(susanooRoot, "states/$key"), SusanooStates.dirFor(SusanooStates.root(susanooRoot), ini))
    }

    @Test fun aSlotIsAStateAndNothingElse() {
        for (slot in SusanooStates.SLOTS) {
            val f = File(tmp.root, "slot$slot.state")
            assertTrue("slot $slot", SusanooStates.isStateFile(f))
        }
        assertFalse(SusanooStates.isStateFile(File(tmp.root, "slot10.state"))) // only a digit
        assertFalse(SusanooStates.isStateFile(File(tmp.root, "state.resume.gz"))) // the mkxp-z backend's own names
        assertFalse(SusanooStates.isStateFile(File(tmp.root, "slot1.txt")))
        assertFalse(SusanooStates.isStateFile(File(tmp.root, "aslot1.state")))
    }

    @Test fun aSlotsSidecarIsBesideIt() {
        val state = File(tmp.root, "slot3.state")
        assertEquals(File(tmp.root, "slot3.txt"), SusanooStates.sidecarFor(state))
    }

    @Test fun theFingerprintFollowsTheSaves() {
        val saves = File(tmp.root, "saves/s-1").apply { mkdirs() }
        File(saves, "File A.rxdata").writeText("one")
        val a = SusanooStates.fingerprint(saves)
        assertEquals(a, SusanooStates.fingerprint(saves)) // stable
        File(saves, "File A.rxdata").writeText("two")
        val b = SusanooStates.fingerprint(saves)
        assertNotEquals(a, b) // a changed save
        File(saves, "sub/File B.rxdata").apply { parentFile?.mkdirs(); writeText("x") }
        val c = SusanooStates.fingerprint(saves)
        assertNotEquals(b, c) // a new file, in a subfolder too
        File(saves, "sub/File B.rxdata").delete()
        assertEquals(b, SusanooStates.fingerprint(saves)) // back to what it was
        assertNotEquals(a, SusanooStates.fingerprint(File(tmp.root, "nothing"))) // no saves at all has its own
    }

    @Test fun theSidecarIsPlainLines() {
        val text = SusanooStates.sidecarText(4, "1a2b3c4d")
        assertEquals("saves=1a2b3c4d\nslot=4\n", text)
        assertEquals("1a2b3c4d", SusanooStates.sidecarFingerprint(text))
        assertNull(SusanooStates.sidecarFingerprint(""))
        assertNull(SusanooStates.sidecarFingerprint("slot=4\n"))
        assertNull(SusanooStates.sidecarFingerprint("saves=\n"))
    }

    @Test fun aStateLoadsOnlyWhileTheSavesAreTheSame() {
        val dir = File(tmp.root, "states/s-1").apply { mkdirs() }
        val state = File(dir, "slot0.state").apply { writeText("blob") } // as native code writes it
        val saves = File(tmp.root, "saves/s-1").apply { mkdirs() }
        File(saves, "File A.rxdata").writeText("one")
        val fp = SusanooStates.fingerprint(saves)
        assertFalse(SusanooStates.mayLoad(state, fp)) // no sidecar yet: nothing says what saves it holds
        assertTrue(SusanooStates.writeSidecar(state, 0, fp))
        assertTrue(SusanooStates.mayLoad(state, fp))
        // newer in-game saves since: the state would bring older progress back
        File(saves, "File A.rxdata").writeText("two")
        assertFalse(SusanooStates.mayLoad(state, SusanooStates.fingerprint(saves)))
        // a missing state is no load either
        state.delete()
        assertFalse(SusanooStates.mayLoad(state, fp))
    }

    @Test fun aDamagedSidecarIsNoLoad() {
        val dir = File(tmp.root, "states/s-1").apply { mkdirs() }
        val state = File(dir, "slot1.state").apply { writeText("blob") }
        File(dir, "slot1.txt").writeText("this isn't a sidecar\nsaves=\n")
        assertFalse(SusanooStates.mayLoad(state, "1a2b3c4d"))
        // and one naming another fingerprint
        File(dir, "slot1.txt").writeText(SusanooStates.sidecarText(1, "00000000"))
        assertFalse(SusanooStates.mayLoad(state, "1a2b3c4d"))
    }

    @Test fun aFileThatIsNotAStateIsNoLoad() {
        val dir = File(tmp.root, "states/s-1").apply { mkdirs() }
        val other = File(dir, "notes.txt").apply { writeText("x") }
        SusanooStates.writeSidecar(other, 0, "1a2b3c4d")
        assertFalse(SusanooStates.mayLoad(other, "1a2b3c4d")) // only slot<N>.state is a state
    }

    @Test fun theSidecarsWriteIsAtomic() {
        val dir = File(tmp.root, "states/s-1").apply { mkdirs() }
        val state = File(dir, "slot2.state").apply { writeText("old blob") }
        assertTrue(SusanooStates.writeSidecar(state, 2, "aaaa"))
        assertTrue(SusanooStates.writeSidecar(state, 2, "bbbb")) // replaced
        assertEquals("bbbb", SusanooStates.sidecarFingerprint(File(dir, "slot2.txt").readText()))
        assertFalse(File(dir, "slot2.txt.tmp").exists())
    }
}
