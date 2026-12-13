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
    /** The action does something in this core and game (and the game hasn't refused it before). */
    fun offered(action: QuickAction): Boolean

    /** Sends it; [SusanooChannel.SUBMIT_ACCEPTED] when the request was taken, a refusal or [SusanooChannel.NOT_SUPPORTED_BY_CORE]. */
    fun submit(action: QuickAction): Int

    /** No core has the game requests: nothing is offered, and a call is refused as unsupported (not as a protocol error). */
    object Unsupported : SusanooFieldActions {
        override fun offered(action: QuickAction): Boolean = false
        override fun submit(action: QuickAction): Int = SusanooChannel.NOT_SUPPORTED_BY_CORE
    }

    /**
     * The core exports the game requests: the actions with a request code are offered, through [SusanooFieldRequests].
     * [available] says whether one may be offered now (the symbols exist and the game hasn't answered -2 for it before).
     */
    class ByRequests(private val available: (QuickAction) -> Boolean, private val send: (Int) -> Int) : SusanooFieldActions {
        override fun offered(action: QuickAction): Boolean = available(action) && SusanooFieldRequests.code(action) != null
        override fun submit(action: QuickAction): Int {
            val code = SusanooFieldRequests.code(action) ?: return SusanooChannel.NOT_SUPPORTED_BY_CORE
            if (!available(action)) return SusanooChannel.NOT_SUPPORTED_BY_CORE
            return send(code)
        }
    }
}

/**
 * The mapping from the app's field actions to the core's request codes and arguments, and what each answer means to the player.
 * Pure: the JNI calls and the polling are the caller's ([SusanooGameActivity]'s poller, shared with SAVE NOW).
 *
 * The core's codes are generic (1..1023); these are the well-known ones: SAVE 1, HEAL 2, PC 3, FLY 4 (argument: the destination id;
 * this host passes 0 and the game picks through its own map), FLASH 5, REPEL 6, BIKE 7, ROD 8, WILD 9 (argument 0/1). Of these the
 * host offers what PokeDaisy's own QuickAction list has and what a game can do safely: HEAL, PC, FLY, FLASH, REPEL, BIKE and ROD.
 * WILD is a cheat-shaped toggle with no safe Essentials equivalent, FLIGHT is PokeDaisy's own overlay and SOFT_RESET has no engine
 * reset here: none of the three is offered (see the spec).
 */
object SusanooFieldRequests {
    const val REQUEST_SAVE = SusanooRequestCodes.SAVE
    const val REQUEST_HEAL = 2
    const val REQUEST_PC = 3
    const val REQUEST_FLY = 4
    const val REQUEST_FLASH = 5
    const val REQUEST_REPEL = 6
    const val REQUEST_BIKE = 7
    const val REQUEST_ROD = 8
    const val REQUEST_WILD = 9

    /** FAST FORWARD on a game with its own speed-up stages: the argument is the stage (1..3). */
    const val REQUEST_SPEEDUP = 10

    /** EXPAND: the picture's width (0 restores the game's own), through the game's `Graphics.resize_screen`. */
    const val REQUEST_EXPAND = 11

    /** The request code of a field action, or null when there is none (WILD's has no safe use here: it isn't offered). */
    fun code(action: QuickAction): Int? = when (action) {
        QuickAction.HEAL -> REQUEST_HEAL
        QuickAction.PC -> REQUEST_PC
        QuickAction.FLY -> REQUEST_FLY
        QuickAction.FLASH -> REQUEST_FLASH
        QuickAction.REPEL -> REQUEST_REPEL
        QuickAction.BIKE -> REQUEST_BIKE
        QuickAction.ROD -> REQUEST_ROD
        else -> null
    }

    /** The field actions the host offers (where the core has the requests and the game has the routine). */
    val OFFERABLE: Set<QuickAction> = setOf(
        QuickAction.HEAL, QuickAction.PC, QuickAction.FLY, QuickAction.FLASH, QuickAction.REPEL, QuickAction.BIKE, QuickAction.ROD,
    )

    /** The request's name, for the log line (one per request, whatever it is). */
    fun name(code: Int): String = when (code) {
        REQUEST_SAVE -> "SAVE"
        REQUEST_HEAL -> "HEAL"
        REQUEST_PC -> "PC"
        REQUEST_FLY -> "FLY"
        REQUEST_FLASH -> "FLASH"
        REQUEST_REPEL -> "REPEL"
        REQUEST_BIKE -> "BIKE"
        REQUEST_ROD -> "ROD"
        REQUEST_WILD -> "WILD"
        else -> "REQUEST $code"
    }

    /** The REQUEST_REPEL argument for a kind: 0 (the best the bag has), 1 REPEL, 2 SUPERREPEL, 3 MAXREPEL. */
    const val REPEL_KIND_BEST = 0
    const val REPEL_KIND_PLAIN = 1
    const val REPEL_KIND_SUPER = 2
    const val REPEL_KIND_MAX = 3

    /**
     * The REPEL kind of a bag item id, as the shared menu hands it over (`QuickActions.repel(itemId)`): the ids its REPEL list
     * carries (`REPEL_KINDS`, the Gen 3 items — the same ones [PcGameIds] maps the engine's symbols onto). Null for anything else.
     */
    fun repelKind(itemId: Int): Int? = when (itemId) {
        86 -> REPEL_KIND_PLAIN // REPEL, 100 steps
        83 -> REPEL_KIND_SUPER // SUPER REPEL, 200
        84 -> REPEL_KIND_MAX // MAX REPEL, 250
        else -> null
    }

    /**
     * The request's argument: REPEL names the kind the player picked in the menu (0 = the best in the bag, what an older host
     * sent); FLY would name a destination (0: the game picks through its own map); the others take 0.
     */
    fun arg(action: QuickAction, repelKind: Int = REPEL_KIND_BEST): Int = when (action) {
        QuickAction.REPEL -> repelKind
        else -> 0
    }

    /**
     * What the player is told for an answer: HEAL's success is the shared "Your POKéMON are fully healed."; the others are silent
     * on success (the game's own screen or message shows it); the rest are the request notices.
     */
    fun notice(action: QuickAction, outcome: SusanooSaveNow.Outcome): String? = when (outcome) {
        SusanooSaveNow.Outcome.OK -> if (action == QuickAction.HEAL) HEALED else null
        // No answer at all reads as the game not doing it now, as it always has for these actions.
        SusanooSaveNow.Outcome.NOT_NOW, SusanooSaveNow.Outcome.EXPIRED -> NOT_NOW
        SusanooSaveNow.Outcome.UNSUPPORTED -> CANT_HERE
        SusanooSaveNow.Outcome.FAILED -> FAILED
    }

    /** The shared texts (PokeDaisy's own for HEAL; the others are the request notices, translated in TrPcGames). */
    const val HEALED = "Your POKéMON are fully healed."
    const val NOT_NOW = "NOT NOW: GO TO THE MAP"
    const val CANT_HERE = "THIS GAME CAN'T DO THAT FROM HERE"
    const val FAILED = "THE ACTION FAILED"
}
