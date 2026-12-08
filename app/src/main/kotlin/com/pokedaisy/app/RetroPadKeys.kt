package com.pokedaisy.app

import android.view.KeyEvent

/**
 * A key or a controller button as a RetroPad bit, for the games that take the pad as it is (the Susanoo backend, which
 * sends the RetroPad to the core as libretro's joypad). The numbers are [PcCore]'s, which are libretro's
 * RETRO_DEVICE_ID_JOYPAD_*. -1 for a key the games don't use.
 */
object RetroPadKeys {
    fun bitFor(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> PcCore.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> PcCore.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> PcCore.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> PcCore.RIGHT
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_Z -> PcCore.A
        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_X -> PcCore.B
        KeyEvent.KEYCODE_BUTTON_X -> PcCore.X
        KeyEvent.KEYCODE_BUTTON_Y -> PcCore.Y
        KeyEvent.KEYCODE_BUTTON_L1 -> PcCore.L
        KeyEvent.KEYCODE_BUTTON_R1 -> PcCore.R
        KeyEvent.KEYCODE_BUTTON_L2 -> PcCore.L2
        KeyEvent.KEYCODE_BUTTON_R2 -> PcCore.R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> PcCore.L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> PcCore.R3
        KeyEvent.KEYCODE_BUTTON_START -> PcCore.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> PcCore.SELECT
        else -> -1
    }
}
