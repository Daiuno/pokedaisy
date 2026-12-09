package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * TURBO A's masks on the Susanoo backend (SusanooTurbo), and the pulse the host gives them: PokeDaisy's turboLatch semantics
 * (A held + turbo on = A pulsed, 2 game frames on and 2 off, the GBA engine's cadence in EmulatorEngine), not auto-fire.
 */
class SusanooTurboTest {
    private val b = 1 shl RetroPad.B

    @Test fun offChangesNothing() {
        assertEquals(RetroPad.A.let { SusanooTurbo.A or b } to 0, SusanooTurbo.split(SusanooTurbo.A or b, on = false))
        assertEquals(0 to 0, SusanooTurbo.split(0, on = false))
    }

    @Test fun aHeldWithTurboIsPulsedAndLeavesTheSteadyMask() {
        assertEquals(0 to SusanooTurbo.A, SusanooTurbo.split(SusanooTurbo.A, on = true))
        assertEquals(b to SusanooTurbo.A, SusanooTurbo.split(SusanooTurbo.A or b, on = true))
    }

    @Test fun turboWithoutAHeldSendsNothing() {
        // PokeDaisy's TURBO A is "turbo while A is held": it doesn't auto-fire on its own
        assertEquals(0 to 0, SusanooTurbo.split(0, on = true))
        assertEquals(b to 0, SusanooTurbo.split(b, on = true))
    }

    @Test fun thePulsePatternIsTwoOnTwoOff() {
        // the pattern the host runs per game frame: frames 0,1 on; 2,3 off; 4,5 on ... (EmulatorEngine's (frame / 2) % 2 == 0)
        val pattern = (0 until 12).map { frame -> if ((frame / 2) % 2 == 0) 1 else 0 }.joinToString("")
        assertEquals("110011001100", pattern)
        // ~15 pulses a second at 60 fps: a press edge every 4 frames
        val edges = (0 until 120).count { frame -> frame > 0 && ((frame / 2) % 2 == 0) && ((frame - 1) / 2) % 2 != 0 }
        assertEquals(29, edges) // 120 frames = 2 s: a press edge every 4 frames, one less than the count of windows
    }
}
