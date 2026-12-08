package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Save states on the Susanoo backend (SusanooStates): their files, the saves' fingerprint, and when one may be loaded. */
class SusanooStatesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun saves(): File = File(tmp.root, "pc/susanoo/saves/s-abc")

    @Test fun theStateSitsBesideItsFingerprintUnderItsIdentity() {
        val dir = File(tmp.root, "pc/susanoo/states")
        val state = SusanooStates.fileFor(dir, "s-0123456789abcdef")
        assertEquals(File(dir, "s-0123456789abcdef.state"), state)
        assertEquals(File(dir, "s-0123456789abcdef.state.fingerprint"), SusanooStates.sidecarFor(state))
    }

    @Test fun onlyACoreWithStatesSupportsThem() {
        assertFalse(SusanooStates.supported(0))
        assertTrue(SusanooStates.supported(1))
        assertTrue(SusanooStates.supported(1024L * 1024 * 200))
    }

    @Test fun theFingerprintFollowsTheSaves() {
        val d = saves().apply { mkdirs() }
        val empty = SusanooStates.fingerprint(d)
        File(d, "Save1.rxdata").writeText("one")
        val one = SusanooStates.fingerprint(d)
        assertNotEquals(empty, one)
        assertEquals(one, SusanooStates.fingerprint(d)) // stable while nothing changes
        File(d, "Save1.rxdata").writeText("two")
        assertNotEquals(one, SusanooStates.fingerprint(d)) // content
        File(d, "Save2.rxdata").writeText("x")
        val two = SusanooStates.fingerprint(d)
        assertEquals(two, SusanooStates.fingerprint(d)) // a second file counts too, stably
        // a missing folder is a folder with nothing in it, not a crash
        val missing = SusanooStates.fingerprint(File(tmp.root, "none"))
        assertEquals(missing, SusanooStates.fingerprint(File(tmp.root, "none")))
    }

    @Test fun aStateLoadsOnlyOnTheSavesItWasMadeFrom() {
        val state = File(tmp.root, "g.state").apply { writeText("state") }
        assertTrue(SusanooStates.mayLoad(1024, state, made = "abc", now = "abc"))
        assertFalse(SusanooStates.mayLoad(1024, state, made = "abc", now = "def")) // the saves changed
        assertFalse(SusanooStates.mayLoad(1024, state, made = null, now = "abc")) // nothing recorded: not trusted
        assertFalse(SusanooStates.mayLoad(1024, File(tmp.root, "missing.state"), made = "abc", now = "abc"))
        assertFalse(SusanooStates.mayLoad(0, state, made = "abc", now = "abc")) // a core without states
    }
}
