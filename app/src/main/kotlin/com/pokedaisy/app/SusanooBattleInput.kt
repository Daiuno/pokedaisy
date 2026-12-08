package com.pokedaisy.app

import android.os.SystemClock
import com.pokedaisy.app.companion.BattleInput

/**
 * The companion's battle buttons for a Susanoo PC game: each press is a typed pick ([SusanooPick]) for the snapshot the
 * panel shows ([SusanooPanel]), sent to the core ([send]). Nothing is sent without a battle in the shown snapshot. The
 * core checks the pick against its own state and refuses one that no longer fits; a refusal sends nothing else.
 * The mkxp-z backend's [PcBattleInput] is the same shape over Ruby lines; this one is the Susanoo channel's.
 */
class SusanooBattleInput(
    private val panel: () -> PickContext?,
    private val send: (SusanooPick) -> Int,
    private val now: () -> Long = { SystemClock.uptimeMillis() },
) : BattleInput {
    /** When the last accepted pick went out; null = none yet. */
    @Volatile private var sentAt: Long? = null

    /** The last pick's result (the core's), for the caller's notice; null before one. */
    @Volatile var lastResult: Int? = null
        private set

    /** A pick just accepted: taps wait until the game has had it ([BUSY_MS]). */
    override val busy: Boolean get() = sentAt?.let { now() - it < BUSY_MS } ?: false

    override val canSwitch: Boolean get() = true

    override fun selectAction(actionIndex: Int) {
        if (actionIndex in 0..3) pick(SusanooChannel.PICK_ACTION, actionIndex)
    }

    override fun selectMove(moveIndex: Int) {
        if (moveIndex in 0..3) pick(SusanooChannel.PICK_FIGHT, moveIndex)
    }

    override fun back() {
        pick(SusanooChannel.PICK_BACK, 0)
    }

    /** [personality] is the party slot + 1 here ([PcCompanion]): the battle's own index for its switch. */
    override fun switchTo(personality: Long) {
        val slot = personality - 1
        if (slot in 0..5) pick(SusanooChannel.PICK_SWITCH, slot.toInt())
    }

    /** Sends one pick on the shown snapshot's context; false if no battle is shown. */
    fun pick(kind: Int, index: Int): Boolean {
        val ctx = panel() ?: return false
        val result = send(SusanooPick.of(kind, index, ctx))
        lastResult = result
        if (result == ACCEPTED) sentAt = now()
        return result == ACCEPTED
    }

    companion object {
        const val ACCEPTED = 0
        private const val BUSY_MS = 600L
    }
}
