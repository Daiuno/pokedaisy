package com.pokedaisy.app

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

/** The keys and controller buttons the Susanoo backend sends as the RetroPad (RetroPadKeys), with RetroPad's numbers. */
class RetroPadKeysTest {
    @Test fun dpadAndFaceButtons() {
        assertEquals(RetroPad.UP, RetroPadKeys.bitFor(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(RetroPad.DOWN, RetroPadKeys.bitFor(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(RetroPad.LEFT, RetroPadKeys.bitFor(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(RetroPad.RIGHT, RetroPadKeys.bitFor(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(RetroPad.A, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(RetroPad.A, RetroPadKeys.bitFor(KeyEvent.KEYCODE_ENTER))
        assertEquals(RetroPad.B, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(RetroPad.B, RetroPadKeys.bitFor(KeyEvent.KEYCODE_ESCAPE))
        assertEquals(RetroPad.X, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_X))
        assertEquals(RetroPad.Y, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_Y))
    }

    @Test fun shouldersTriggersAndSticks() {
        assertEquals(RetroPad.L, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(RetroPad.R, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(RetroPad.L2, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals(RetroPad.R2, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals(RetroPad.L3, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_THUMBL))
        assertEquals(RetroPad.R3, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_THUMBR))
        assertEquals(RetroPad.START, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_START))
        assertEquals(RetroPad.SELECT, RetroPadKeys.bitFor(KeyEvent.KEYCODE_BUTTON_SELECT))
    }

    @Test fun libretroJoypadNumbers() {
        // RetroPad's bits are libretro's RETRO_DEVICE_ID_JOYPAD_* (the core reads them as they are).
        assertEquals(0, RetroPad.B)
        assertEquals(3, RetroPad.START)
        assertEquals(8, RetroPad.A)
        assertEquals(15, RetroPad.R3)
    }

    @Test fun otherKeysAreNoPad() {
        assertEquals(-1, RetroPadKeys.bitFor(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(-1, RetroPadKeys.bitFor(0))
    }
}
