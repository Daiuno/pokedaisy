package com.pokedaisy.app.companion

import kotlin.test.*

class TelemetryCadenceTest {
    @Test fun firstCallsFireImmediatelyEvenAtZeroMs() {
        val cadence = TelemetryCadence()
        assertTrue(cadence.shouldSample(0L, inBattle = false, companionVisible = true))
        assertFalse(cadence.shouldSample(0L, inBattle = false, companionVisible = true))

        assertTrue(cadence.shouldPollBattle(0L, inBattle = false, holdFrame = false))
        assertFalse(cadence.shouldPollBattle(0L, inBattle = false, holdFrame = false))
    }

    @Test fun battlePollCadenceRespectsInBattleOverworldAndHoldFrame() {
        val cadence = TelemetryCadence()
        // Overworld: 250ms (~4/s)
        assertTrue(cadence.shouldPollBattle(1000L, inBattle = false, holdFrame = false))
        assertFalse(cadence.shouldPollBattle(1249L, inBattle = false, holdFrame = false))
        assertTrue(cadence.shouldPollBattle(1250L, inBattle = false, holdFrame = false))

        // In battle: 100ms (~10/s)
        assertFalse(cadence.shouldPollBattle(1349L, inBattle = true, holdFrame = false))
        assertTrue(cadence.shouldPollBattle(1350L, inBattle = true, holdFrame = false))
        assertFalse(cadence.shouldPollBattle(1449L, inBattle = true, holdFrame = false))
        assertTrue(cadence.shouldPollBattle(1450L, inBattle = true, holdFrame = false))

        // holdFrame: every frame regardless of elapsed wall-clock time
        assertTrue(cadence.shouldPollBattle(1450L, inBattle = true, holdFrame = true))
        assertTrue(cadence.shouldPollBattle(1451L, inBattle = true, holdFrame = true))
        assertTrue(cadence.shouldPollBattle(1452L, inBattle = false, holdFrame = true))

        // Exiting holdFrame resumes normal wall-clock cadence from the last held timestamp
        assertFalse(cadence.shouldPollBattle(1551L, inBattle = true, holdFrame = false))
        assertTrue(cadence.shouldPollBattle(1552L, inBattle = true, holdFrame = false))
    }

    @Test fun sampleCadenceRespectsBattleAndCompanionVisibility() {
        val cadence = TelemetryCadence()
        // Companion visible + in battle: 500ms (2/s)
        assertTrue(cadence.shouldSample(1000L, inBattle = true, companionVisible = true))
        assertFalse(cadence.shouldSample(1499L, inBattle = true, companionVisible = true))
        assertTrue(cadence.shouldSample(1500L, inBattle = true, companionVisible = true))

        // Companion visible + overworld: 1000ms (1/s)
        assertFalse(cadence.shouldSample(2499L, inBattle = false, companionVisible = true))
        assertTrue(cadence.shouldSample(2500L, inBattle = false, companionVisible = true))

        // Companion hidden (both overworld and in battle): 2000ms (0.5/s)
        assertFalse(cadence.shouldSample(4499L, inBattle = false, companionVisible = false))
        assertFalse(cadence.shouldSample(4499L, inBattle = true, companionVisible = false))
        assertTrue(cadence.shouldSample(4500L, inBattle = true, companionVisible = false))
        assertFalse(cadence.shouldSample(6499L, inBattle = false, companionVisible = false))
        assertTrue(cadence.shouldSample(6500L, inBattle = false, companionVisible = false))
    }

    @Test fun openingCompanionShortensIntervalImmediatelyWhenElapsedExceedsVisibleThreshold() {
        val cadence = TelemetryCadence()
        assertTrue(cadence.shouldSample(1000L, inBattle = false, companionVisible = false))
        // Still hidden at +1200ms -> throttled (needs 2000ms)
        assertFalse(cadence.shouldSample(2200L, inBattle = false, companionVisible = false))
        // Companion opens at +1200ms -> immediately due (exceeds 1000ms visible interval)
        assertTrue(cadence.shouldSample(2200L, inBattle = false, companionVisible = true))
    }

    @Test fun fastForwardFrameBurstDoesNotMultiplyWallClockPolling() {
        val cadence = TelemetryCadence()
        var samples = 0
        var battlePolls = 0
        // Simulate 1000ms at 4x fast-forward (240 frames in 1 second, ~4.16ms/frame)
        for (frame in 0 until 240) {
            val nowMs = (frame * 1000L) / 240L
            if (cadence.shouldSample(nowMs, inBattle = false, companionVisible = true)) samples++
            if (cadence.shouldPollBattle(nowMs, inBattle = false, holdFrame = false)) battlePolls++
        }
        assertEquals(1, samples)
        assertEquals(4, battlePolls)
    }

    @Test fun resetAndBackwardClockStepRecoverWithoutStalling() {
        val cadence = TelemetryCadence()
        assertTrue(cadence.shouldSample(5000L, inBattle = false, companionVisible = true))
        assertTrue(cadence.shouldPollBattle(5000L, inBattle = false, holdFrame = false))

        // Backward clock jump recovers instead of stalling
        assertTrue(cadence.shouldSample(4000L, inBattle = false, companionVisible = true))
        assertTrue(cadence.shouldPollBattle(4000L, inBattle = false, holdFrame = false))
        assertFalse(cadence.shouldSample(4500L, inBattle = false, companionVisible = true))
        assertFalse(cadence.shouldPollBattle(4100L, inBattle = false, holdFrame = false))

        // Explicit reset fires immediately again
        cadence.reset()
        assertTrue(cadence.shouldSample(4500L, inBattle = false, companionVisible = true))
        assertTrue(cadence.shouldPollBattle(4100L, inBattle = false, holdFrame = false))
    }
}
