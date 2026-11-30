package com.pokedaisy.app

import com.pokedaisy.app.companion.PcAction
import com.pokedaisy.app.companion.PcButtons
import com.pokedaisy.app.companion.PcPadButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pad as PC fan games get it ([pcGameMask], PC GAME BUTTONS): by default START opens the game's menu (B's keys),
 * SELECT is the speed-up (START's Alt), L3 / R3 are the app's (QUICK MENU, ZOOM), every other button as it is. */
class PcInputTest {
    private fun bits(vararg b: Int) = b.fold(0) { m, x -> m or (1 shl x) }

    @Test fun startIsTheMenu() = assertEquals(bits(PcCore.B), pcGameMask(bits(PcCore.START)))

    @Test fun selectIsTheSpeedUp() = assertEquals(bits(PcCore.START), pcGameMask(bits(PcCore.SELECT)))

    @Test fun bothAtOnce() = assertEquals(bits(PcCore.B, PcCore.START), pcGameMask(bits(PcCore.START, PcCore.SELECT)))

    @Test fun theRestUntouched() {
        val rest = bits(PcCore.A, PcCore.B, PcCore.X, PcCore.Y, PcCore.L, PcCore.R, PcCore.UP, PcCore.LEFT, PcCore.L2, PcCore.R2)
        assertEquals(rest, pcGameMask(rest))
        assertEquals(0, pcGameMask(0))
    }

    @Test fun theStickClicksAreTheApps() {
        assertEquals(0, pcGameMask(bits(PcCore.L3, PcCore.R3)))
        assertEquals(PcAction.QUICK_MENU, PcButtons().actionForBit(PcCore.L3))
        assertEquals(PcAction.ZOOM, PcButtons().actionForBit(PcCore.R3))
        assertNull(PcButtons().actionForBit(PcCore.UP))
    }

    @Test fun aRebindSendsTheOtherKey() {
        // Reborn's quick save (D) on Y, run (Shift) on R, nothing on L2.
        val b = PcButtons().with(PcPadButton.Y, PcAction.KEY_D).with(PcPadButton.R, PcAction.SHIFT).with(PcPadButton.L2, PcAction.NOTHING)
        assertEquals(bits(PcCore.R3), pcGameMask(bits(PcCore.Y), b))
        assertEquals(bits(PcCore.R2), pcGameMask(bits(PcCore.R), b))
        assertEquals(0, pcGameMask(bits(PcCore.L2), b))
        // Two buttons on one key: either holds it.
        assertEquals(bits(PcCore.R2), pcGameMask(bits(PcCore.R, PcCore.R2), b))
        // The D-pad is never rebound.
        assertEquals(bits(PcCore.DOWN, PcCore.R3), pcGameMask(bits(PcCore.DOWN, PcCore.Y), b))
    }

    @Test fun theBitsAgreeWithTheCore() {
        // PcButtons (shared) names the RetroPad bits itself: they must be PcCore's.
        val core = mapOf(PcPadButton.A to PcCore.A, PcPadButton.B to PcCore.B, PcPadButton.X to PcCore.X, PcPadButton.Y to PcCore.Y,
            PcPadButton.L to PcCore.L, PcPadButton.R to PcCore.R, PcPadButton.L2 to PcCore.L2, PcPadButton.R2 to PcCore.R2,
            PcPadButton.L3 to PcCore.L3, PcPadButton.R3 to PcCore.R3, PcPadButton.START to PcCore.START, PcPadButton.SELECT to PcCore.SELECT)
        for ((b, bit) in core) assertEquals(b.name, bit, b.bit)
        assertEquals(bits(PcCore.UP, PcCore.DOWN, PcCore.LEFT, PcCore.RIGHT), PcButtons.DPAD)
    }

    @Test fun storedAndReadBack() {
        val b = PcButtons().with(PcPadButton.SELECT, PcAction.COMPANION).with(PcPadButton.A, PcAction.KEY_S)
        assertEquals(b.map, PcButtons.decode(b.encode()).map)
        assertTrue(PcButtons.decode(null).isDefault)
        // Unknown names keep the default; a known one is read.
        assertEquals(PcAction.ENTER, PcButtons.decode("a=warp,zz=esc,b=ctrl").action(PcPadButton.A))
        assertEquals(PcAction.CTRL, PcButtons.decode("a=warp,zz=esc,b=ctrl").action(PcPadButton.B))
    }
}
