package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** The launch lock (SusanooLaunchGate): one launch at a time, the startup window, and no start from a finished activity. */
class SusanooLaunchGateTest {
    private val gate = SusanooLaunchGate(startupMs = 10_000)

    @Test fun oneLaunchAtATime() {
        assertTrue(gate.begin(0, alive = false))
        assertFalse(gate.begin(1, alive = false)) // a second request while one waits: refused
        assertEquals("WAITING", gate.phaseName())
    }

    @Test fun aWaitingLaunchThatCannotStartReleasesTheGate() {
        assertTrue(gate.begin(0, alive = true))
        assertFalse(gate.resolve(gone = false, requesterAlive = true, now = 5)) // the old game never ended
        assertEquals("IDLE", gate.phaseName())
        assertTrue(gate.begin(6, alive = false))
    }

    @Test fun aFinishedRequesterStartsNothing() {
        assertTrue(gate.begin(0, alive = false))
        assertFalse(gate.resolve(gone = true, requesterAlive = false, now = 1))
        assertEquals("IDLE", gate.phaseName())
    }

    @Test fun aStartOpensTheStartupWindow() {
        assertTrue(gate.begin(0, alive = false))
        assertTrue(gate.resolve(gone = true, requesterAlive = true, now = 100))
        assertEquals("STARTED", gate.phaseName())
        // the new process may not be listed yet: no launch inside the window, even with nothing listed
        assertFalse(gate.begin(5_000, alive = false))
        assertFalse(gate.begin(10_099, alive = false))
    }

    @Test fun afterTheWindowALaunchNeedsTheProcessGone() {
        assertTrue(gate.begin(0, alive = false))
        assertTrue(gate.resolve(gone = true, requesterAlive = true, now = 100))
        assertFalse(gate.begin(10_100, alive = true))   // the game is still running
        assertTrue(gate.begin(10_100, alive = false))   // it has ended
    }

    @Test fun concurrentRequestsLetExactlyOneThrough() {
        // The race the old check had: many threads see the old process gone at once; only one may begin.
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val wins = AtomicInteger()
        repeat(64) {
            pool.submit {
                start.await()
                if (gate.begin(0, alive = false)) wins.incrementAndGet()
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, wins.get())
    }
}
