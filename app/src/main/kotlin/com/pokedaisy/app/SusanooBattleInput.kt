package com.pokedaisy.app

import android.os.SystemClock
import android.util.Log
import com.pokedaisy.app.companion.BattleInput

/**
 * The companion's battle buttons for a Susanoo PC game: each press is a typed pick ([SusanooPick]) for the snapshot the
 * panel shows ([SusanooPanel]), sent to the core ([send]). The mkxp-z backend's [PcBattleInput] (removed) had the same shape over Ruby
 * lines; this one is the Susanoo channel's.
 *
 * The shared overlay's move list is local: at the command menu it opens on tap and the move tap calls [selectMove] while the
 * GAME is still at its command menu. The channel accepts a `fight` pick only in the game's fight menu, so a move at the
 * command menu goes as two picks: `action 0` (FIGHT) on the command menu's incarnation, then, when the game's fight menu is
 * published (a new incarnation), the `fight` pick with that one ([onPresented]). A pick that no fight menu answers within
 * [PENDING_MS] is dropped.
 *
 * Every submit and its result, and every drop, is logged (tag `pokedaisy/susanoo`), so a device run can be read.
 */
class SusanooBattleInput(
    private val panel: () -> PickContext?,
    private val send: (SusanooPick) -> Int,
    private val now: () -> Long = { SystemClock.uptimeMillis() },
    // android.util.Log is a stub (it throws) in the JVM unit tests: logging must never break a pick.
    private val log: (String) -> Unit = { message -> runCatching { Log.i(TAG, message) } },
) : BattleInput {
    /** When the last accepted pick went out; null = none yet. */
    @Volatile private var sentAt: Long? = null

    /** The last pick's result (the core's), for the caller's notice; null before one. */
    @Volatile var lastResult: Int? = null
        private set

    /** A move waiting for the game's fight menu: its battle, its index, when FIGHT was sent. */
    private class Pending(val battleId: Long, val index: Int, val at: Long)

    @Volatile private var pending: Pending? = null

    /** A pick just accepted: taps wait until the game has had it ([BUSY_MS]). */
    override val busy: Boolean get() = sentAt?.let { now() - it < BUSY_MS } ?: false

    override val canSwitch: Boolean get() = true

    override fun selectAction(actionIndex: Int) {
        if (actionIndex in 0..3) pick(SusanooChannel.PICK_ACTION, actionIndex)
    }

    /**
     * A move tapped: straight through where the game's fight menu is already up, else FIGHT first ([selectMoveAtCommand]) and
     * the move when that menu is published.
     */
    override fun selectMove(moveIndex: Int) {
        if (moveIndex !in 0..3) {
            dropped("move $moveIndex is not 0..3")
            return
        }
        val ctx = panel() ?: run {
            dropped("no battle menu on the screen")
            return
        }
        when (ctx.menu) {
            SusanooChannel.MENU_FIGHT -> pick(SusanooChannel.PICK_FIGHT, moveIndex)
            SusanooChannel.MENU_COMMAND -> selectMoveAtCommand(moveIndex, ctx)
            else -> dropped("a move at menu ${ctx.menu}")
        }
    }

    /** FIGHT at the command menu, then the move once the game's fight menu is published ([onPresented]). */
    private fun selectMoveAtCommand(moveIndex: Int, ctx: PickContext) {
        val at = now()
        pending = Pending(ctx.battleId, moveIndex, at)
        if (!pick(SusanooChannel.PICK_ACTION, ACTION_FIGHT)) {
            pending = null // refused: nothing will come of it, and the log says why
            return
        }
        log("move $moveIndex: FIGHT sent, waiting for the fight menu (battle ${ctx.battleId})")
    }

    override fun back() {
        // The shared list's cancel, and the game's own B: only the fight menu has one to go back from.
        val ctx = panel() ?: run {
            dropped("back with no battle menu on the screen")
            return
        }
        if (ctx.menu == SusanooChannel.MENU_FIGHT) pick(SusanooChannel.PICK_BACK, 0) else dropped("back at menu ${ctx.menu}")
    }

    /** [personality] is the party slot + 1 here ([PcCompanion]): the battle's own index for its switch. */
    override fun switchTo(personality: Long) {
        val slot = personality - 1
        if (slot in 0..5) pick(SusanooChannel.PICK_SWITCH, slot.toInt()) else dropped("switch to party slot $slot")
    }

    /**
     * A snapshot has been presented ([SusanooPanel.show], UI thread): a move waiting for the game's fight menu goes now, on
     * that menu's own incarnation and battle. Nothing happens while the game is elsewhere, and the wait expires.
     */
    fun onPresented(header: SusanooHeader) {
        val p = pending ?: return
        if (now() - p.at > PENDING_MS) {
            pending = null
            dropped("move ${p.index}: no fight menu within ${PENDING_MS} ms")
            return
        }
        val ctx = PickContext.of(header) ?: return
        if (ctx.battleId != p.battleId || ctx.menu != SusanooChannel.MENU_FIGHT) return
        pending = null
        pick(SusanooChannel.PICK_FIGHT, p.index)
    }

    /** Sends one pick on the shown snapshot's context; false if no battle is shown or the core refused it. */
    fun pick(kind: Int, index: Int): Boolean {
        val ctx = panel() ?: run {
            dropped("pick $kind/$index with no battle menu on the screen")
            return false
        }
        val pick = SusanooPick.of(kind, index, ctx)
        val result = send(pick)
        lastResult = result
        log("pick kind=$kind index=$index battler=${pick.battler} menu=${pick.menu} battle=${pick.battleId} token=${pick.token} -> $result")
        if (result == ACCEPTED) sentAt = now()
        return result == ACCEPTED
    }

    private fun dropped(why: String) {
        log("pick dropped: $why")
    }

    companion object {
        const val ACCEPTED = SusanooChannel.SUBMIT_ACCEPTED
        /** The command menu's FIGHT: 0 FIGHT, 1 BAG, 2 POKéMON, 3 RUN. */
        const val ACTION_FIGHT = 0
        private const val BUSY_MS = 600L
        /** A FIGHT pick's fight menu has this long to be published. */
        const val PENDING_MS = 5_000L
        private const val TAG = "pokedaisy/susanoo"
    }
}
