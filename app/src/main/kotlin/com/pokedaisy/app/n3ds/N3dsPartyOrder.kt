package com.pokedaisy.app.n3ds

/**
 * The order of a 3DS battle's party screen, which the battle's own list doesn't keep ([Gen6Reader.playerList]): the one out
 * first, and a switch trades the two places (the one sent out takes the first, the one called back its place), as the DS
 * games' battles do. Followed from the battler that's out, read by the session ten times a second; a battle first seen
 * with another one out (a state loaded mid-battle) starts from the list with that one moved first. Omega Ruby headless,
 * 2026-12-15: a switch to the second Pokémon put it first on the party screen and the first one second.
 */
class N3dsPartyOrder {
    /** The battle's Pokémon objects in the party screen's order; empty out of a battle. */
    @Volatile var order: List<Int> = emptyList()
        private set
    /** The object that's out as last read. */
    @Volatile var out: Int = 0
        private set

    fun reset() { order = emptyList(); out = 0 }

    /** [list] is the battle's party ([Gen6Reader.playerList]), [now] the one out. */
    fun update(list: List<Int>, now: Int) {
        if (now !in list) return
        val known = order
        if (known.size != list.size || known.toSet() != list.toSet()) {
            order = list.toMutableList().also { val at = it.indexOf(now); if (at > 0) java.util.Collections.swap(it, 0, at) }
            out = now
            return
        }
        if (now == out) return
        val next = known.toMutableList()
        val was = next.indexOf(out)
        val sent = next.indexOf(now)
        if (was >= 0 && sent >= 0) java.util.Collections.swap(next, was, sent)
        order = next
        out = now
    }

    /** Where [obj] sits on the party screen (0 = the one out), -1 if it isn't there. */
    fun slotOf(obj: Int): Int = order.indexOf(obj)
}
