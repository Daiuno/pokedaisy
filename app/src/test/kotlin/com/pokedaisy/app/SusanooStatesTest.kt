package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The save states' files and rules (SusanooStates): the fingerprint that decides whether a state still fits the game's saves, the
 * generation pair a state is published as, and the commit that keeps an older pair working when a save fails half way. The blob
 * itself is native and opaque; these are the names and the rules around it.
 */
class SusanooStatesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun game(name: String = "games/one"): File =
        File(tmp.root, "$name/Game.ini").apply {
            parentFile?.mkdirs()
            writeText("[Game]\nTitle=Fixture\n")
        }

    private fun File.put(rel: String, text: String): File =
        File(this, rel).apply { parentFile?.mkdirs(); writeText(text) }

    private val dir get() = File(tmp.root, "states/s-1").apply { mkdirs() }
    private val saves get() = File(tmp.root, "saves/s-1").apply { mkdirs() }

    /** A blob writer that writes [bytes] (what the native save does, on its own path). */
    private fun writer(bytes: String): (File) -> Boolean = { f -> f.writeText(bytes); true }

    // ---- the fingerprint: the game's own saves, nothing else ---------------------------------------------------------------

    @Test fun theFingerprintIgnoresTheEnginesOwnFile() {
        saves.put("File A.rxdata", "slot A")
        val before = SusanooStates.fingerprint(saves)
        // the engine rewrites its boot metadata at every start; that is not the player's progress
        saves.put("susanoo-libretro.json", "{\"vsync\":false}")
        saves.put("susanoo-pathcache.json", "[]")
        saves.put(".File A.rxdata.tmp", "half written")
        assertEquals(before, SusanooStates.fingerprint(saves))
        // and it keeps being ignored when it changes again
        saves.put("susanoo-libretro.json", "{\"vsync\":true,\"other\":1}")
        assertEquals(before, SusanooStates.fingerprint(saves))
    }

    @Test fun aUserSaveWriteChangesTheFingerprint() {
        saves.put("File A.rxdata", "slot A")
        val before = SusanooStates.fingerprint(saves)
        saves.put("File A.rxdata", "slot A, saved again")
        assertNotEquals(before, SusanooStates.fingerprint(saves))
        // as does a new slot, and one the game writes in its own subfolder
        val after = SusanooStates.fingerprint(saves)
        saves.put("File B.rxdata", "slot B")
        assertNotEquals(after, SusanooStates.fingerprint(saves))
        val withB = SusanooStates.fingerprint(saves)
        saves.put("backups/File A/File A_1.rxdata", "the game's own backup")
        assertNotEquals(withB, SusanooStates.fingerprint(saves))
    }

    @Test fun theFingerprintIsStableAndOrderIndependent() {
        saves.put("b.rxdata", "2")
        saves.put("a.rxdata", "1")
        val one = SusanooStates.fingerprint(saves)
        for (i in 1..3) assertEquals(one, SusanooStates.fingerprint(saves))
        assertNotEquals(one, SusanooStates.fingerprint(File(tmp.root, "none")))
    }

    // ---- the layout -------------------------------------------------------------------------------------------------------

    @Test fun theFoldersAreTheGamesOwnAndSeparate() {
        val ini = game()
        val key = SusanooSaves.key(ini)
        assertTrue(key.startsWith("s-"))
        val root = File(tmp.root, "susanoo")
        assertEquals(File(root, "states/$key"), SusanooStates.dirFor(SusanooStates.root(root), ini))
        // beside the saves, never inside them
        assertEquals(File(root, "saves/$key"), SusanooSaves.savesOf(root, key))
    }

    @Test fun aStateIsASlottedGenerationAndNothingElse() {
        val states = dir
        assertEquals(File(states, "slot0.1.state"), SusanooStates.stateFile(states, 0, 1))
        assertEquals(File(states, "slot9.12.state"), SusanooStates.stateFile(states, 9, 12))
        assertNull(SusanooStates.stateFile(states, 10, 1))
        assertNull(SusanooStates.stateFile(states, -1, 1))
        assertNull(SusanooStates.stateFile(states, 0, 0))
        assertTrue(SusanooStates.isStateFile(File(states, "slot3.7.state")))
        assertEquals(7, SusanooStates.generationOf(File(states, "slot3.7.state")))
        assertFalse(SusanooStates.isStateFile(File(states, "slot10.1.state")))
        assertFalse(SusanooStates.isStateFile(File(states, "slot3.state")))    // the first, never-shipped shape
        assertFalse(SusanooStates.isStateFile(File(states, "slot3.0.state")))
        assertFalse(SusanooStates.isStateFile(File(states, "state.resume.gz"))) // the mkxp-z backend's own
        assertFalse(SusanooStates.isStateFile(File(states, "slot3.7.txt")))
        assertEquals(File(states, "slot3.7.txt"), SusanooStates.sidecarFor(File(states, "slot3.7.state")))
        assertEquals(File(states, "slot3.cur"), SusanooStates.pointerFor(states, 3))
        assertNull(SusanooStates.pointerFor(states, 10))
    }

    // ---- publishing: one pair, one commit ----------------------------------------------------------------------------------

    @Test fun aPublishedPairLoadsWhileTheSavesAreTheSameOnes() {
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 0, fp, generation = 1, writeBlob = writer("blob one")))
        val pointer = File(dir, "slot0.cur")
        assertEquals("1", pointer.readText().trim())
        assertEquals(File(dir, "slot0.1.state"), SusanooStates.current(dir, 0)?.state)
        assertEquals(File(dir, "slot0.1.state"), SusanooStates.mayLoad(dir, 0, fp))
        // the sidecar names the blob it belongs to
        val sidecar = SusanooStates.parseSidecar(File(dir, "slot0.1.txt").readText())
        assertNotNull(sidecar)
        assertEquals(fp, sidecar!!.saves)
        assertEquals(SusanooStates.sha256(File(dir, "slot0.1.state")), sidecar.file)
    }

    // ---- the commit: an older pair survives a failure, a stale sidecar never authorizes a blob --------------------------------

    @Test fun aFailedBlobWriteLeavesTheOlderPairWorking() {
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 1, fp, 1, writer("first")))
        // the next save's blob can't be written (the core refused, the disk is full...)
        assertFalse(SusanooStates.publish(dir, 1, fp, 2) { false })
        assertEquals("1", File(dir, "slot1.cur").readText().trim()) // the pointer never moved
        assertFalse(File(dir, "slot1.2.state").exists())            // and nothing half-written is left behind
        assertFalse(File(dir, "slot1.2.txt").exists())
        assertEquals(File(dir, "slot1.1.state"), SusanooStates.mayLoad(dir, 1, fp))
    }

    @Test fun aFailedSidecarWriteLeavesTheOlderPairWorking() {
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 2, fp, 1, writer("first")))
        File(dir, "slot2.2.txt").mkdirs() // the sidecar's path can't be written (a folder is in the way)
        assertFalse(SusanooStates.publish(dir, 2, fp, 2, writer("second")))
        assertEquals("1", File(dir, "slot2.cur").readText().trim())
        assertFalse(File(dir, "slot2.2.state").exists()) // the new generation goes, the older pair stays
        assertEquals(File(dir, "slot2.1.state"), SusanooStates.mayLoad(dir, 2, fp))
    }

    @Test fun aFailedPointerCommitLeavesTheOlderPairWorking() {
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 3, fp, 1, writer("first")))
        File(dir, "slot3.cur.tmp").mkdirs() // the pointer's temporary can't be written
        assertFalse(SusanooStates.publish(dir, 3, fp, 2, writer("second")))
        assertEquals("1", File(dir, "slot3.cur").readText().trim())
        assertEquals(File(dir, "slot3.1.state"), SusanooStates.mayLoad(dir, 3, fp))
    }

    @Test fun aStaleSidecarNeverAuthorizesTheBlobBesideIt() {
        // what a crash between the blob and its sidecar leaves: a new blob under the same generation, the older sidecar
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 4, fp, 1, writer("old blob")))
        File(dir, "slot4.1.state").writeText("a different blob") // the blob changed, the sidecar didn't
        assertNull(SusanooStates.mayLoad(dir, 4, fp))
    }

    @Test fun aSidecarOfAnotherSaveSetNeverAuthorizes() {
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 5, fp, 1, writer("blob")))
        saves.put("File A.rxdata", "saved later")
        assertNull(SusanooStates.mayLoad(dir, 5, SusanooStates.fingerprint(saves))) // the saves moved on
        assertNotNull(SusanooStates.mayLoad(dir, 5, fp))                            // the pair itself is intact
    }

    @Test fun halfAPairIsNoPair() {
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 6, fp, 1, writer("blob")))
        val state = File(dir, "slot6.1.state")
        val sidecar = File(dir, "slot6.1.txt")
        val text = sidecar.readText()
        sidecar.delete()
        assertNull(SusanooStates.current(dir, 6))   // the pointer names a pair that isn't there
        assertNull(SusanooStates.mayLoad(dir, 6, fp))
        sidecar.writeText(text)                     // the pair is whole again
        assertEquals(state, SusanooStates.mayLoad(dir, 6, fp))
        sidecar.writeText(text.replace(Regex("file=[0-9a-f]+"), "file=" + "0".repeat(64))) // a sidecar for another blob
        assertNull(SusanooStates.mayLoad(dir, 6, fp))
    }

    @Test fun aCommitDropsTheOlderGenerations() {
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 7, fp, 1, writer("one")))
        assertTrue(SusanooStates.publish(dir, 7, fp, 2, writer("two")))
        assertEquals("2", File(dir, "slot7.cur").readText().trim())
        assertFalse(File(dir, "slot7.1.state").exists())
        assertFalse(File(dir, "slot7.1.txt").exists())
        assertEquals(File(dir, "slot7.2.state"), SusanooStates.mayLoad(dir, 7, fp))
        assertEquals(3, SusanooStates.nextGeneration(dir))
    }

    @Test fun overwritingOrDeletingASlotLeavesOtherSlotsIntact() {
        val dir = tmp.newFolder()
        val fp = "saves"
        assertTrue(SusanooStates.publish(dir, 0, fp, 1, writer("quick slot")))
        assertTrue(SusanooStates.publish(dir, 1, fp, 2, writer("second slot")))
        assertTrue(SusanooStates.publish(dir, 1, fp, 3, writer("replacement")))
        assertEquals("quick slot", SusanooStates.mayLoad(dir, 0, fp)?.readText())
        assertEquals("replacement", SusanooStates.mayLoad(dir, 1, fp)?.readText())
        assertTrue(SusanooStates.delete(dir, 1))
        assertNull(SusanooStates.current(dir, 1))
        assertNull(SusanooStates.stateFile(dir, 1, 3)?.takeIf { it.exists() })
        assertEquals("quick slot", SusanooStates.mayLoad(dir, 0, fp)?.readText())
    }

    @Test fun anUncommittedGenerationIsNotCurrent() {
        // files of a generation the pointer doesn't name (a crash before the commit): the pointer's pair is what counts
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        assertTrue(SusanooStates.publish(dir, 8, fp, 1, writer("first")))
        dir.put("slot8.2.state", "second blob") // half a pair of a later generation, never committed
        dir.put("slot8.2.txt", SusanooStates.sidecarText(8, 2, fp, SusanooStates.sha256(File(dir, "slot8.2.state"))!!))
        assertEquals(File(dir, "slot8.1.state"), SusanooStates.current(dir, 8)?.state)
        assertEquals(File(dir, "slot8.1.state"), SusanooStates.mayLoad(dir, 8, fp))
    }

    @Test fun aStateWithNoPointerIsNoLoad() {
        saves.put("File A.rxdata", "slot A")
        val fp = SusanooStates.fingerprint(saves)
        dir.put("slot9.1.state", "blob")
        dir.put("slot9.1.txt", SusanooStates.sidecarText(9, 1, fp, SusanooStates.sha256(File(dir, "slot9.1.state"))!!))
        assertNull(SusanooStates.current(dir, 9)) // nothing committed it
        assertNull(SusanooStates.mayLoad(dir, 9, fp))
    }

    @Test fun theSidecarIsPlainLinesAndComplete() {
        val text = SusanooStates.sidecarText(3, 7, "1a2b3c4d", "ab".repeat(32))
        assertEquals("saves=1a2b3c4d\nfile=${"ab".repeat(32)}\nslot=3\ngen=7\n", text)
        val sidecar = SusanooStates.parseSidecar(text)
        assertEquals(SusanooStates.Sidecar("1a2b3c4d", "ab".repeat(32), 3, 7), sidecar)
        assertNull(SusanooStates.parseSidecar("saves=1a2b3c4d\nslot=3\n"))              // no blob hash
        assertNull(SusanooStates.parseSidecar("saves=\nfile=${"ab".repeat(32)}\nslot=3\ngen=7\n"))
        assertNull(SusanooStates.parseSidecar("saves=x\nfile=short\nslot=3\ngen=7\n"))
        assertNull(SusanooStates.parseSidecar("saves=x\nfile=${"ab".repeat(32)}\nslot=12\ngen=7\n"))
        assertNull(SusanooStates.parseSidecar("saves=x\nfile=${"ab".repeat(32)}\nslot=3\ngen=0\n"))
    }

    @Test fun theBlobHashIsTheFilesOwn() {
        // sha256 of "abc", the standard vector, over the file the native writer produces
        val f = File(tmp.root, "abc.state").apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", SusanooStates.sha256(f))
        assertNull(SusanooStates.sha256(File(tmp.root, "missing")))
    }
}
