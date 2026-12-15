package com.pokedaisy.app.n3ds

import com.pokedaisy.app.companion.data.BATTLE_INPUT_ACTION_SELECT
import com.pokedaisy.app.companion.data.BATTLE_INPUT_BUSY
import com.pokedaisy.app.companion.data.BATTLE_INPUT_NONE
import com.pokedaisy.app.companion.data.BATTLE_INPUT_PARTY_OPEN
import com.pokedaisy.app.n3ds.Gen6Reader.Scene
import org.junit.Assert.assertEquals
import org.junit.Test

/** A 3DS game's pace: FF, its hold, the slow-motion hold, GAME SPEED, and SMART's 1x where the game waits. */
class N3dsSpeedTest {
    private fun at(ffOn: Boolean = true, held: Boolean = false, slow: Boolean = false, smart: Boolean = true,
                   input: Int = BATTLE_INPUT_NONE, scene: Scene = Scene.FIELD, base: Int = 100, ff: Int = 300) =
        N3dsSpeed.wanted(ffOn, held, slow, smart, input, scene, base, ff)

    @Test fun fastOnTheFieldAndThroughATurn() {
        assertEquals(300, at())
        assertEquals(300, at(input = BATTLE_INPUT_BUSY, scene = Scene.BATTLE))
        assertEquals(100, at(ffOn = false))
        assertEquals(300, at(ffOn = false, held = true))
    }

    @Test fun smartWaitsWithThePlayer() {
        assertEquals(100, at(input = BATTLE_INPUT_ACTION_SELECT, scene = Scene.BATTLE))
        assertEquals(100, at(input = BATTLE_INPUT_PARTY_OPEN, scene = Scene.BATTLE))
        assertEquals(100, at(scene = Scene.MENU))
        assertEquals(100, at(scene = Scene.SCREEN))
        // GAME SPEED is the pace it drops to.
        assertEquals(150, at(scene = Scene.MENU, base = 150))
        // NORMAL stays fast everywhere.
        assertEquals(300, at(smart = false, scene = Scene.MENU))
        assertEquals(300, at(smart = false, input = BATTLE_INPUT_ACTION_SELECT, scene = Scene.BATTLE))
    }

    @Test fun slowMotionWins() {
        assertEquals(N3dsSpeed.SLOW_PERCENT, at(slow = true))
        assertEquals(N3dsSpeed.SLOW_PERCENT, at(ffOn = false, slow = true))
    }
}
