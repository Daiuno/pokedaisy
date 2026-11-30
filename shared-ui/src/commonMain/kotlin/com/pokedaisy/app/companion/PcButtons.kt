package com.pokedaisy.app.companion

import com.pokedaisy.app.companion.i18n.tk

/**
 * PC GAME BUTTONS (SETTINGS > CONTROLS on both screens, [com.pokedaisy.app.Prefs.pcButtons]): what each controller
 * button does in a PC fan game (PcGameActivity). The mkxp-z core turns the RetroPad into a PC keyboard, one fixed set of
 * keys per RetroPad button (docs/specs/pc-fan-games.md's "START, SELECT and SETTINGS"), so a game key here is the
 * RetroPad bit that sends it ([PcAction.coreBit]); QUICK MENU, ZOOM and COMPANION are the app's own. One set for every PC
 * game. The D-pad and the stick are always the arrows.
 */
enum class PcPadButton(val id: String, val label: String, val bit: Int) {
    A("a", "A", 8),
    B("b", "B", 0),
    X("x", "X", 9),
    Y("y", "Y", 1),
    L("l", "L", 10),
    R("r", "R", 11),
    L2("l2", "L2", 12),
    R2("r2", "R2", 13),
    L3("l3", "L3", 14),
    R3("r3", "R3", 15),
    START("start", tk("START"), 3),
    SELECT("select", tk("SELECT"), 2),
    ;

    companion object {
        fun ofBit(bit: Int): PcPadButton? = entries.firstOrNull { it.bit == bit }
    }
}

/** What a button does in a PC game: a key the core can press ([coreBit], its RetroPad bit), or one of the app's ([app]). */
enum class PcAction(val id: String, val label: String, val coreBit: Int = -1, val app: Boolean = false, val hint: String? = null) {
    ENTER("enter", "ENTER", 8, hint = "Talk, pick, go on"),
    ESC("esc", "ESC", 0, hint = "The game's menu, back"),
    ALT("alt", "ALT", 3, hint = "The game's speed-up"),
    SHIFT("shift", "SHIFT", 13, hint = "Run while held"),
    LEFT_SHIFT("lshift", tk("LEFT SHIFT"), 9, hint = "Run while held"),
    CTRL("ctrl", "CTRL", 12, hint = "With Q or W: ten pages at once"),
    KEY_A("key_a", tk("A KEY"), 1, hint = "Sorting and more, by game"),
    KEY_S("key_s", tk("S KEY"), 14, hint = "Use an item, by game"),
    KEY_D("key_d", tk("D KEY"), 15, hint = "Quick save, by game"),
    KEY_Q("key_q", tk("Q KEY"), 10, hint = "The page before"),
    KEY_W("key_w", tk("W KEY"), 11, hint = "The next page"),
    QUICK_MENU("quick_menu", tk("QUICK MENU"), app = true, hint = "Save and load states, FF"),
    ZOOM("zoom", tk("ZOOM"), app = true, hint = "Closer to the field, two steps"),
    COMPANION("companion", tk("COMPANION"), app = true, hint = "Opens the companion over the game"),
    NOTHING("nothing", tk("NOTHING")),
}

/** Each [PcPadButton]'s [PcAction]; a button left out does what [DEFAULTS] says. */
data class PcButtons(val map: Map<PcPadButton, PcAction> = DEFAULTS) {
    fun action(button: PcPadButton): PcAction = map[button] ?: DEFAULTS.getValue(button)

    fun with(button: PcPadButton, action: PcAction) = PcButtons(map + (button to action))

    /** The button held for [bit] (a [PcPadButton.bit]), or null for the D-pad's. */
    fun actionForBit(bit: Int): PcAction? = PcPadButton.ofBit(bit)?.let { action(it) }

    /**
     * The RetroPad bits the core gets for [padMask] (a bit per controller button held, [PcPadButton.bit] and the D-pad's
     * 4..7): the D-pad as it is, each other held button as its action's key; the app's actions and NOTHING send none.
     */
    fun coreMask(padMask: Int): Int {
        var m = padMask and DPAD
        for (b in PcPadButton.entries) {
            if (padMask and (1 shl b.bit) == 0) continue
            val bit = action(b).coreBit
            if (bit >= 0) m = m or (1 shl bit)
        }
        return m
    }

    /** `a=enter,b=esc,...`: every button, so a later change of [DEFAULTS] doesn't move one the player already set. */
    fun encode(): String = PcPadButton.entries.joinToString(",") { "${it.id}=${action(it).id}" }

    val isDefault get() = PcPadButton.entries.all { action(it) == DEFAULTS.getValue(it) }

    companion object {
        /** The D-pad's RetroPad bits (UP, DOWN, LEFT, RIGHT). */
        const val DPAD = 0xF0

        /**
         * As the games played before there was a choice: A confirms, B and START open the game's menu (as on a console),
         * SELECT is the game's speed-up (Reborn / Rejuvenation's Alt; the companion preload makes it Infinite Fusion's),
         * L3 the QUICK MENU and R3 ZOOM; the rest the keys the core gave them.
         */
        val DEFAULTS: Map<PcPadButton, PcAction> = mapOf(
            PcPadButton.A to PcAction.ENTER,
            PcPadButton.B to PcAction.ESC,
            PcPadButton.X to PcAction.LEFT_SHIFT,
            PcPadButton.Y to PcAction.KEY_A,
            PcPadButton.L to PcAction.KEY_Q,
            PcPadButton.R to PcAction.KEY_W,
            PcPadButton.L2 to PcAction.CTRL,
            PcPadButton.R2 to PcAction.SHIFT,
            PcPadButton.L3 to PcAction.QUICK_MENU,
            PcPadButton.R3 to PcAction.ZOOM,
            PcPadButton.START to PcAction.ESC,
            PcPadButton.SELECT to PcAction.ALT,
        )

        /** [encode]'s text back; anything unknown keeps its default. */
        fun decode(text: String?): PcButtons {
            if (text.isNullOrBlank()) return PcButtons()
            val map = DEFAULTS.toMutableMap()
            for (part in text.split(',')) {
                val (k, v) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: continue
                val button = PcPadButton.entries.firstOrNull { it.id == k.trim() } ?: continue
                val action = PcAction.entries.firstOrNull { it.id == v.trim() } ?: continue
                map[button] = action
            }
            return PcButtons(map)
        }
    }
}
