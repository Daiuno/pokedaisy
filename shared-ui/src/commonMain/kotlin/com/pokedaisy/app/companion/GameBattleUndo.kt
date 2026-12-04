package com.pokedaisy.app.companion

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.pokedaisy.app.Prefs
import com.pokedaisy.app.companion.data.BATTLE_INPUT_ACTION_SELECT
import com.pokedaisy.app.companion.data.BATTLE_INPUT_BAG_OPEN
import com.pokedaisy.app.companion.data.BATTLE_INPUT_MOVE_SELECT
import com.pokedaisy.app.companion.data.BATTLE_INPUT_NONE
import com.pokedaisy.app.companion.data.BATTLE_INPUT_PARTY_OPEN
import com.pokedaisy.app.companion.data.BATTLE_INPUT_TARGET_SELECT
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * UNDO TURN (the Battle Cockpit's idea 17): each turn of a single battle starts with a state, kept in a small ring of
 * files beside BOSS RETRY's ([com.pokedaisy.app.companion.data.StateFiles.turnFile]), and UNDO TURN loads one back: the
 * battle at that turn's menu again. A turn starts when the game's action menu opens after the battle ran (BUSY / NONE in
 * between); moving between the battle's menus is the same turn. The ring empties when the battle ends, when another
 * state loads, or when the game changes. Its own load keeps the ring and BOSS RETRY's state (the battle's start).
 *
 * The battle input state comes in from the host's battle poll ([onState], live, between frames); the state is written
 * by the host where it may write one ([service]), so it never happens inside a frame.
 */
class GameBattleUndo(private val prefs: Prefs) {
    private val lock = SynchronizedObject()
    private var enabled = prefs.battleUndo

    /** Turns UNDO TURN can go back now (Compose state: the buttons' count). */
    var turns by mutableIntStateOf(0)
        private set

    /** Ring slot of the newest turn state, and how many the ring holds. */
    private var head = -1
    private var depth = 0
    /** The game sits at the menu of the newest turn state: UNDO goes one further back. */
    private var atNewest = false
    private var lastState = BATTLE_INPUT_NONE
    private var pending = false
    /** Our own load is on its way: the next action menu is that turn's, not a new one. */
    private var loading = false
    /** The load that comes next is ours ([afterLoad] keeps the ring). */
    private var ownLoad = false

    fun refresh() {
        enabled = prefs.battleUndo
        if (!enabled) clear()
    }

    fun set(on: Boolean) = synchronized(lock) {
        prefs.battleUndo = on
        enabled = on
        if (!on) clearLocked()
    }

    /**
     * The battle's input state as the host's poll reads it. [allowed]: UNDO TURN may work now (a GBA game, a single
     * battle, no co-op battle, not a NUZLOCKE run); otherwise the ring empties.
     */
    fun onState(state: Int, allowed: Boolean) = synchronized(lock) {
        if (!enabled || !allowed || state == BATTLE_INPUT_NONE) {
            if (depth > 0 || pending || turns > 0) clearLocked()
            lastState = state
            return
        }
        if (state == BATTLE_INPUT_ACTION_SELECT && loading) {
            // The loaded turn's menu: that state is the newest already.
            loading = false
            atNewest = true
        } else if (state == BATTLE_INPUT_ACTION_SELECT && lastState !in MENUS) {
            pending = true
        } else if (state !in MENUS) {
            atNewest = false
        }
        lastState = state
        update()
    }

    /** Writes a pending turn state, where the host may write one: [capture] writes ring slot i, true on success. */
    fun service(capture: (Int) -> Boolean) {
        val slot = synchronized(lock) {
            if (!pending) return
            pending = false
            (head + 1).mod(MAX_TURNS)
        }
        val ok = runCatching { capture(slot) }.getOrDefault(false)
        synchronized(lock) {
            if (!ok || !enabled) return
            head = slot
            depth = (depth + 1).coerceAtMost(MAX_TURNS)
            atNewest = true
            update()
        }
    }

    /**
     * UNDO TURN pressed: the ring slot to load (the newest turn's start, or the one before while the game already sits at
     * the newest's menu), or null with nothing to go back to. The host loads it and then [afterLoad] keeps the ring.
     */
    fun take(): Int? = synchronized(lock) {
        if (turns <= 0) return null
        if (atNewest) {
            head = (head - 1).mod(MAX_TURNS)
            depth--
        }
        atNewest = true
        loading = true
        ownLoad = true
        pending = false
        update()
        head
    }

    /** A state was loaded: ours keeps the ring (true), any other empties it. */
    fun afterLoad(): Boolean = synchronized(lock) {
        val own = ownLoad
        ownLoad = false
        if (!own) clearLocked()
        own
    }

    /** Our load didn't happen (refused, or the core turned it down): the ring is as it was before [take] picked. */
    fun loadFailed() = synchronized(lock) {
        ownLoad = false
        loading = false
        // The picked state stays the newest; we're no longer at its menu.
        atNewest = false
        update()
    }

    fun clear() = synchronized(lock) { clearLocked() }

    private fun clearLocked() {
        head = -1
        depth = 0
        atNewest = false
        pending = false
        loading = false
        ownLoad = false
        update()
    }

    private fun update() {
        turns = if (atNewest) depth - 1 else depth
    }

    companion object {
        /** How many turns back UNDO TURN reaches. */
        const val MAX_TURNS = 3
        private val MENUS = setOf(BATTLE_INPUT_ACTION_SELECT, BATTLE_INPUT_MOVE_SELECT, BATTLE_INPUT_TARGET_SELECT,
            BATTLE_INPUT_PARTY_OPEN, BATTLE_INPUT_BAG_OPEN)
    }
}
