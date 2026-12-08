package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wait before a game's process starts (SusanooProcess.awaitGone): the old game's process must be gone first. */
class SusanooProcessTest {
    @Test fun goneAtOnceNeedsNoWait() {
        var slept = 0L
        assertTrue(SusanooProcess.awaitGone(alive = { false }, sleep = { slept += it }))
        assertEquals(0L, slept)
    }

    @Test fun waitsWhileAliveThenGoes() {
        var polls = 0
        var slept = 0L
        val gone = SusanooProcess.awaitGone(alive = { ++polls <= 3 }, sleep = { slept += it }, stepMs = 50)
        assertTrue(gone)
        assertEquals(3 * 50L, slept)
    }

    @Test fun givesUpAfterTheTimeout() {
        var slept = 0L
        assertFalse(SusanooProcess.awaitGone(alive = { true }, sleep = { slept += it }, timeoutMs = 500, stepMs = 100))
        assertEquals(500L, slept)
    }

    @Test fun theProcessNameIsTheAppsOwn() = assertEquals(":susanoo", SusanooProcess.PROCESS_SUFFIX)
}
