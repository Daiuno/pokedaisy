package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The launch gate (SusanooLaunchGate): one start per gone process, the startup window, and no start from a finished activity. */
class SusanooLaunchGateTest {
    private val gate = SusanooLaunchGate(startupMs = 10_000)

    @Test fun aStartNeedsTheOldProcessGone() {
        assertFalse(gate.tryStart(0, gone = false, requesterAlive = true))
        assertEquals("IDLE", gate.phaseName())
        assertTrue(gate.tryStart(0, gone = true, requesterAlive = true))
        assertEquals("STARTED", gate.phaseName())
    }

    @Test fun aFinishedRequesterStartsNothing() {
        assertFalse(gate.tryStart(0, gone = true, requesterAlive = false))
        assertEquals("IDLE", gate.phaseName())
    }

    @Test fun theStartupWindowRefusesAnUnlistedProcess() {
        assertTrue(gate.tryStart(0, gone = true, requesterAlive = true))
        // the new process may not be listed yet: a second start inside the window is refused
        assertFalse(gate.tryStart(100, gone = true, requesterAlive = true))
        assertFalse(gate.tryStart(9_999, gone = true, requesterAlive = true))
    }

    @Test fun afterTheWindowAGoneProcessStarts() {
        assertTrue(gate.tryStart(0, gone = true, requesterAlive = true))
        assertTrue(gate.tryStart(10_000, gone = true, requesterAlive = true))
    }

    @Test fun aRestartWithinTheWindowStartsOnceTheGameWasSeenAndEnded() {
        // the game started at 0 and was seen running; it ends at 3 s: a restart may start the next one at once
        assertTrue(gate.tryStart(0, gone = true, requesterAlive = true))
        gate.observe(alive = true)
        assertFalse(gate.tryStart(2_000, gone = false, requesterAlive = true)) // still running
        assertTrue(gate.tryStart(3_000, gone = true, requesterAlive = true))
        // and the new one isn't listed yet: its own window applies again
        assertFalse(gate.tryStart(3_001, gone = true, requesterAlive = true))
    }

    @Test fun observingWhileIdleChangesNothing() {
        gate.observe(alive = true)
        assertEquals("IDLE", gate.phaseName())
        assertTrue(gate.tryStart(0, gone = true, requesterAlive = true))
    }

    @Test fun concurrentRequestsLetExactlyOneStart() {
        // Many requests see the old process gone at once; exactly one may start a game.
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val wins = AtomicInteger()
        repeat(64) {
            pool.submit {
                start.await()
                if (gate.tryStart(0, gone = true, requesterAlive = true)) wins.incrementAndGet()
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals(1, wins.get())
    }
}
