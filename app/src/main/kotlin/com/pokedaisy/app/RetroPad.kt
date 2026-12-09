package com.pokedaisy.app

/**
 * RetroPad button bits, the numbers of libretro's RETRO_DEVICE_ID_JOYPAD_*. The Susanoo backend ([SusanooCore],
 * [SusanooGameActivity]) sends the pad to its core as these bits, and [RetroPadKeys] maps keys and controller buttons
 * onto them. Moved here from the removed mkxp-z host (PcCore); the values are unchanged.
 */
object RetroPad {
    const val B = 0
    const val Y = 1
    const val SELECT = 2
    const val START = 3
    const val UP = 4
    const val DOWN = 5
    const val LEFT = 6
    const val RIGHT = 7
    const val A = 8
    const val X = 9
    const val L = 10
    const val R = 11
    const val L2 = 12
    const val R2 = 13
    const val L3 = 14
    const val R3 = 15
}
