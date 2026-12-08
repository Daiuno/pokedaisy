package com.pokedaisy.app

import com.pokedaisy.app.companion.QuickAction

/**
 * The field actions a Susanoo game offers through the core's game requests (the same transport as SAVE NOW: docs/specs/
 * susanoo-backend.md, "Field actions"). Only the ones the core's request codes name are offered: HEAL (`SUSANOO_COMPANION_REQUEST_HEAL`,
 * 2) and PC (`SUSANOO_COMPANION_REQUEST_PC`, 3). FLY, FLASH, REPEL, BIKE, ROD and WILD have no request code yet: they are not offered.
 *
 * The seam is [SusanooFieldActions]: the activity asks what is offered and sends a tile through [submit]. Without the request
 * symbols the port is [Unsupported]: nothing is offered and a tap says so.
 */
interface SusanooFieldActions {
    /** The action does something in this core and game. */
    fun offered(action: QuickAction): Boolean

    /** Sends it; [SusanooChannel.SUBMIT_ACCEPTED] when the request was taken, a refusal or [SusanooChannel.NOT_SUPPORTED_BY_CORE]. */
    fun submit(action: QuickAction): Int

    /** No core has the game requests: nothing is offered, and a call is refused as unsupported (not as a protocol error). */
    object Unsupported : SusanooFieldActions {
        override fun offered(action: QuickAction): Boolean = false
        override fun submit(action: QuickAction): Int = SusanooChannel.NOT_SUPPORTED_BY_CORE
    }

    /** The core exports the game requests: HEAL and PC are offered, through [SusanooFieldRequests]. */
    class ByRequests(private val available: () -> Boolean, private val send: (Int) -> Int) : SusanooFieldActions {
        override fun offered(action: QuickAction): Boolean = available() && SusanooFieldRequests.code(action) != null
        override fun submit(action: QuickAction): Int {
            val code = SusanooFieldRequests.code(action) ?: return SusanooChannel.NOT_SUPPORTED_BY_CORE
            if (!available()) return SusanooChannel.NOT_SUPPORTED_BY_CORE
            return send(code)
        }
    }
}

/**
 * The mapping from the app's field actions to the core's request codes, and what each answer means to the player. Pure: the
 * JNI calls and the polling are the caller's ([SusanooGameActivity]'s poller, shared with SAVE NOW).
 */
object SusanooFieldRequests {
    /** The request codes the core exports (susanoo_companion.h): SAVE 1, HEAL 2, PC 3. */
    const val REQUEST_SAVE = SusanooRequestCodes.SAVE
    const val REQUEST_HEAL = 2
    const val REQUEST_PC = 3

    /** The request code of a field action, or null when there is none (the action isn't offered). */
    fun code(action: QuickAction): Int? = when (action) {
        QuickAction.HEAL -> REQUEST_HEAL
        QuickAction.PC -> REQUEST_PC
        else -> null
    }

    /** The field actions with a request code, in the menu's order. */
    val OFFERABLE: Set<QuickAction> = setOf(QuickAction.HEAL, QuickAction.PC)

    /**
     * What the player is told for an answer: HEAL's success is the shared "Your POKéMON are fully healed."; PC is silent on
     * success (its screen opens); the rest are the request notices.
     */
    fun notice(action: QuickAction, outcome: SusanooSaveNow.Outcome): String? = when (outcome) {
        // SAVED is the shared outcome for an answer of 0 (OK): for HEAL and PC it means the game did the action.
        SusanooSaveNow.Outcome.SAVED -> if (action == QuickAction.HEAL) HEALED else null
        SusanooSaveNow.Outcome.NOT_NOW -> NOT_NOW
        SusanooSaveNow.Outcome.CANT_SAVE -> CANT_HERE
        SusanooSaveNow.Outcome.FAILED -> FAILED
    }

    /** The shared texts (PokeDaisy's own for HEAL; the others are the request notices, translated in TrPcGames). */
    const val HEALED = "Your POKéMON are fully healed."
    const val NOT_NOW = "NOT NOW: GO TO THE MAP"
    const val CANT_HERE = "THIS GAME CAN'T DO THAT FROM HERE"
    const val FAILED = "THE ACTION FAILED"
}
