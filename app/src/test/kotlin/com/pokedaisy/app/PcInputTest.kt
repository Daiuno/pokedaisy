package com.pokedaisy.app

import com.pokedaisy.app.companion.PcAction
import com.pokedaisy.app.companion.PcButtons
import com.pokedaisy.app.companion.PcPadButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pad as PC fan games' keyboard mapping gave it (PC GAME BUTTONS, [PcButtons.coreMask]): by default START opens the game's menu (B's keys),
 * SELECT is the speed-up (START's Alt), L3 / R3 are the app's (QUICK MENU, ZOOM), every other button as it is. */
class PcInputTest {
    private fun bits(vararg b: Int) = b.fold(0) { m, x -> m or (1 shl x) }

    private fun pcGameMask(mask: Int, buttons: PcButtons = PcButtons()): Int = buttons.coreMask(mask)

    @Test fun startIsTheMenu() = assertEquals(bits(RetroPad.B), pcGameMask(bits(RetroPad.START)))

    @Test fun selectIsTheSpeedUp() = assertEquals(bits(RetroPad.START), pcGameMask(bits(RetroPad.SELECT)))

    @Test fun bothAtOnce() = assertEquals(bits(RetroPad.B, RetroPad.START), pcGameMask(bits(RetroPad.START, RetroPad.SELECT)))

    @Test fun theRestUntouched() {
        val rest = bits(RetroPad.A, RetroPad.B, RetroPad.X, RetroPad.Y, RetroPad.L, RetroPad.R, RetroPad.UP, RetroPad.LEFT, RetroPad.L2, RetroPad.R2)
        assertEquals(rest, pcGameMask(rest))
        assertEquals(0, pcGameMask(0))
    }

    @Test fun theStickClicksAreTheApps() {
        assertEquals(0, pcGameMask(bits(RetroPad.L3, RetroPad.R3)))
        assertEquals(PcAction.QUICK_MENU, PcButtons().actionForBit(RetroPad.L3))
        assertEquals(PcAction.ZOOM, PcButtons().actionForBit(RetroPad.R3))
        assertNull(PcButtons().actionForBit(RetroPad.UP))
    }

    @Test fun aRebindSendsTheOtherKey() {
        // Reborn's quick save (D) on Y, run (Shift) on R, nothing on L2.
        val b = PcButtons().with(PcPadButton.Y, PcAction.KEY_D).with(PcPadButton.R, PcAction.SHIFT).with(PcPadButton.L2, PcAction.NOTHING)
        assertEquals(bits(RetroPad.R3), pcGameMask(bits(RetroPad.Y), b))
        assertEquals(bits(RetroPad.R2), pcGameMask(bits(RetroPad.R), b))
        assertEquals(0, pcGameMask(bits(RetroPad.L2), b))
        // Two buttons on one key: either holds it.
        assertEquals(bits(RetroPad.R2), pcGameMask(bits(RetroPad.R, RetroPad.R2), b))
        // The D-pad is never rebound.
        assertEquals(bits(RetroPad.DOWN, RetroPad.R3), pcGameMask(bits(RetroPad.DOWN, RetroPad.Y), b))
    }

    @Test fun theBitsAgreeWithTheCore() {
        // PcButtons (shared) names the RetroPad bits itself: they must be RetroPad's.
        val core = mapOf(PcPadButton.A to RetroPad.A, PcPadButton.B to RetroPad.B, PcPadButton.X to RetroPad.X, PcPadButton.Y to RetroPad.Y,
            PcPadButton.L to RetroPad.L, PcPadButton.R to RetroPad.R, PcPadButton.L2 to RetroPad.L2, PcPadButton.R2 to RetroPad.R2,
            PcPadButton.L3 to RetroPad.L3, PcPadButton.R3 to RetroPad.R3, PcPadButton.START to RetroPad.START, PcPadButton.SELECT to RetroPad.SELECT)
        for ((b, bit) in core) assertEquals(b.name, bit, b.bit)
        assertEquals(bits(RetroPad.UP, RetroPad.DOWN, RetroPad.LEFT, RetroPad.RIGHT), PcButtons.DPAD)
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
