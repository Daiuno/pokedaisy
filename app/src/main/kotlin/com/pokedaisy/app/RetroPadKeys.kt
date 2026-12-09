package com.pokedaisy.app

import android.view.KeyEvent

/**
 * A key or a controller button as a RetroPad bit, for the games that take the pad as it is (the Susanoo backend, which
 * sends the RetroPad to the core as libretro's joypad). The numbers are [RetroPad]'s, which are libretro's
 * RETRO_DEVICE_ID_JOYPAD_*. -1 for a key the games don't use.
 */
object RetroPadKeys {
    fun bitFor(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> RetroPad.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> RetroPad.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> RetroPad.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> RetroPad.RIGHT
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_Z -> RetroPad.A
        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_X -> RetroPad.B
        KeyEvent.KEYCODE_BUTTON_X -> RetroPad.X
        KeyEvent.KEYCODE_BUTTON_Y -> RetroPad.Y
        KeyEvent.KEYCODE_BUTTON_L1 -> RetroPad.L
        KeyEvent.KEYCODE_BUTTON_R1 -> RetroPad.R
        KeyEvent.KEYCODE_BUTTON_L2 -> RetroPad.L2
        KeyEvent.KEYCODE_BUTTON_R2 -> RetroPad.R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> RetroPad.L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> RetroPad.R3
        KeyEvent.KEYCODE_BUTTON_START -> RetroPad.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> RetroPad.SELECT
        else -> -1
    }
}
