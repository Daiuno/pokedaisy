package com.pokedaisy.app.n3ds

import com.pokedaisy.app.companion.smartSlows

/**
 * A 3DS game's pace, Azahar's frame limit in percent: GAME SPEED's ([base]) with FF off, FF SPEED's ([ff]) while FF is on
 * or held, half while the slow-motion hold is down. FF MODE SMART ([smart]) puts FF back to [base] where the other games
 * do ([smartSlows]): while the battle waits for the player ([battleInput], [Gen6Reader.battleInput]'s BATTLE_INPUT_*), and
 * out of a battle on the game's menus and screens ([scene] MENU / SCREEN: the X menu, the party, the bag...).
 */
object N3dsSpeed {
    fun wanted(
        ffOn: Boolean, ffHeld: Boolean, slowHeld: Boolean, smart: Boolean,
        battleInput: Int, scene: Gen6Reader.Scene, base: Int, ff: Int,
    ): Int = when {
        slowHeld -> SLOW_PERCENT
        !ffOn && !ffHeld -> base
        smart && ff > base && smartSlows(battleInput, scene == Gen6Reader.Scene.MENU || scene == Gen6Reader.Scene.SCREEN, false) -> base
        else -> ff
    }

    const val SLOW_PERCENT = 50
}
