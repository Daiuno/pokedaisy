package com.pokedaisy.app

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

/** The keys and controller buttons the Susanoo backend sends as the RetroPad (RetroPadKeys), with PcCore's numbers. */
class RetroPadKeysTest {
    @Test fun dpadAndFaceButtons() {
        assertEquals(PcCore.UP, RetroPadKeys.bitFor(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(PcCore.DOWN, RetroPadKeys.bitFor(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(PcCore.LEFT, RetroPadKeys.bitFor(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(PcCore.RIGHT, RetroPadKeys.bitFor(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(PcCore.A, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(PcCore.A, RetroPadKeys.bitFor(KeyEvent.KEYCODE_ENTER))
        assertEquals(PcCore.B, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(PcCore.B, RetroPadKeys.bitFor(KeyEvent.KEYCODE_ESCAPE))
        assertEquals(PcCore.X, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_X))
        assertEquals(PcCore.Y, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_Y))
    }

    @Test fun shouldersTriggersAndSticks() {
        assertEquals(PcCore.L, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(PcCore.R, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(PcCore.L2, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals(PcCore.R2, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals(PcCore.L3, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_THUMBL))
        assertEquals(PcCore.R3, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_THUMBR))
        assertEquals(PcCore.START, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_START))
        assertEquals(PcCore.SELECT, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_SELECT))
    }

    @Test fun libretroJoypadNumbers() {
        // PcCore's bits are libretro's RETRO_DEVICE_ID_JOYPAD_* (the core reads them as they are).
        assertEquals(0, PcCore.B)
        assertEquals(3, PcCore.START)
        assertEquals(8, PcCore.A)
        assertEquals(15, PcCore.R3)
    }

    @Test fun otherKeysAreNoPad() {
        assertEquals(-1, RetroPadKeys.bitFor(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(-1, RetroPadKeys.bitFor(0))
    }
}
