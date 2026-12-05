package com.pokedaisy.app.companion.data

/*
 * The battle's numbers beyond one move's damage (the Battle Cockpit's first slice): who moves first and which move is
 * the best pick against the foe. Pure: worked out from what the battle has read ([MonView.battleStats], [statStages],
 * [MonView.status], the moves' [DamageRange]s), shown by battle INFO and BATTLE BUTTONS' move list alike.
 */

/** Who acts first in a turn where both pick a move of the same priority. */
enum class TurnOrder { YOU_FIRST, FOE_FIRST, TIE }

/**
 * Whether [you] or [foe] moves first, by Speed: the battle's stat at its stage, a quarter of it while paralysed (Gen 3,
 * 4 and 5's rule). A tie is the game's coin flip. Null when either Speed wasn't read. Moves with a priority of their own
 * (a quick attack) go before this order; items and abilities that change Speed aren't counted.
 */
fun turnOrder(you: MonView, foe: MonView): TurnOrder? {
    val a = battleSpeed(you) ?: return null
    val b = battleSpeed(foe) ?: return null
    return when {
        a > b -> TurnOrder.YOU_FIRST
        a < b -> TurnOrder.FOE_FIRST
        else -> TurnOrder.TIE
    }
}

/** [mon]'s Speed as the battle uses it: battleStats' third (Attack, Defense, Speed, Sp. Atk, Sp. Def) at its stage. */
internal fun battleSpeed(mon: MonView): Long? {
    val speed = mon.battleStats?.getOrNull(2)?.takeIf { it > 0 } ?: return null
    val staged = staged(speed, mon.statStages?.getOrNull(2) ?: 0)
    return if (mon.status == "PAR") staged / 4 else staged
}

/**
 * Which of [attacker]'s moves is the best hit on [defender] (the BEST tag): the one that faints it in the fewest hits at
 * the lowest roll, then at the highest, then the surer one (accuracy, where the game's move data is known), then the
 * bigger lowest roll. Only damaging moves with PP and a [damageRange]; a move that faints its user (EXPLOSION's effect)
 * is never picked. Null unless at least two moves could be: with one, there's no choice to make.
 */
fun bestMoveIndex(attacker: MonView, defender: MonView): Int? {
    val picks = attacker.moves.withIndex().mapNotNull { (i, mv) ->
        if (mv.pp <= 0) return@mapNotNull null
        val stats = moveStats(mv.id)
        if (stats?.effect == "EXPLOSION") return@mapNotNull null
        val d = damageRange(attacker, defender, mv)?.takeIf { it.maxPct > 0 } ?: return@mapNotNull null
        val accuracy = stats?.accuracy?.takeIf { it > 0 } ?: 100
        Pick(i, d, accuracy)
    }
    if (picks.size < 2) return null
    return picks.sortedWith(
        compareBy<Pick> { it.d.hitsMax }.thenBy { it.d.hitsMin }.thenByDescending { it.accuracy }.thenByDescending { it.d.minPct },
    ).first().index
}

private class Pick(val index: Int, val d: DamageRange, val accuracy: Int)

/*
 * SUGGESTIONS' numbers: a party Pokémon's BEST move against the foe, worked out as it would battle.
 */

/**
 * What [move] of [mon]'s would do to [foe] (SUGGESTIONS' picks): [mon] as it would battle ([asBattler]: a party
 * Pokémon at its party stats, the one out at its battle stats and stages), the matchup worked out against [foe].
 */
fun pickDamage(mon: MonView, foe: MonView, move: MoveView): DamageRange? =
    asBattler(mon)?.let { damageRange(it, foe, against(move, foe)) }

/**
 * [mon]'s BEST move against [foe] ([bestMoveIndex], [mon] as it would battle) with its matchup, and what it does: so
 * SUGGESTIONS names the same move the move screens tag BEST. Null when the numbers can't pick one.
 */
fun bestPick(mon: MonView, foe: MonView): Pair<MoveView, DamageRange>? {
    val battler = asBattler(mon) ?: return null
    val aimed = battler.copy(moves = battler.moves.map { against(it, foe) })
    val i = bestMoveIndex(aimed, foe) ?: return null
    val mv = aimed.moves[i]
    return damageRange(aimed, foe, mv)?.let { mv to it }
}

/** [mv] with its matchup against [defender] ([MoveView.vs]), worked out by the running game's chart. */
internal fun against(mv: MoveView, defender: MonView): MoveView {
    if (mv.power <= 1) return mv
    val atk = typeIdOf(mv.type).takeIf { it != TYPE_NONE } ?: return mv
    val d = defender.types.map(::typeIdOf)
    val pct = moveMultiplierPct(mv.name, atk, d.getOrElse(0) { TYPE_NONE }, d.getOrElse(1) { TYPE_NONE }, d.getOrElse(2) { TYPE_NONE })
    return mv.copy(vs = listOf(MoveVsFoe(defender.name, formatMultiplier(pct), pct)))
}

/** A party Pokémon as it would come into battle: its stats as [MonView.battleStats] (Attack, Defense, Speed, Sp. Atk,
 *  Sp. Def), no stages. Null when they weren't read. */
internal fun asBattler(mon: MonView): MonView? {
    if (mon.battleStats != null) return mon
    val s = mon.stats?.stats?.takeIf { it.size >= 6 } ?: return null
    return mon.copy(battleStats = listOf(s[STAT_ATK], s[STAT_DEF], s[STAT_SPEED], s[STAT_SPATK], s[STAT_SPDEF]), statStages = null)
}

/** [mon] with the stats it would battle on: its own battle stats, else its party stats ([asBattler]), else as it is. A foe
 *  from the FOE TEAM strip (one tapped, or the one coming in next) has only its party record, and without this its
 *  damage numbers had nothing to work from. */
fun withBattleStats(mon: MonView): MonView = asBattler(mon) ?: mon
