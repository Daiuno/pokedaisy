package com.pokedaisy.app

import com.pokedaisy.app.companion.QuickAction

/**
 * The field actions in a Susanoo game (HEAL, PC, FLY, FLIGHT, FLASH, REPEL, BIKE, ROD, WILD): each is a game action, so it
 * needs a typed pick kind in the companion channel (the ABI the core side is building). Until that ABI is handed over, this
 * port is the whole seam: the tiles are not offered, and a call says why.
 *
 * The Susanoo adapter replaces [Unsupported] when the call exists; nothing else in the app changes: the activity asks this
 * port what is offered and calls [submit].
 */
interface SusanooFieldActions {
    /** The action does something in this core and game. */
    fun offered(action: QuickAction): Boolean

    /** Sends it; [SusanooChannel.SUBMIT_ACCEPTED] when the game took it, a refusal or [SusanooChannel.NOT_SUPPORTED_BY_CORE]. */
    fun submit(action: QuickAction): Int

    /** No core has field actions yet: nothing is offered, and a call is refused as unsupported (not as a protocol error). */
    object Unsupported : SusanooFieldActions {
        override fun offered(action: QuickAction): Boolean = false
        override fun submit(action: QuickAction): Int = SusanooChannel.NOT_SUPPORTED_BY_CORE
    }
}
