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
fun battleSpeed(mon: MonView): Long? {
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
 * Hold to preview: what a move or a switch would lead to, the battle numbers run both ways. Held on a move or a
 * teammate, the battle screens show it in place; a tap still acts.
 */

/** How a turn would end for your side. */
enum class TurnOutcome {
    /** You move first and faint the foe whatever the roll: it never hits back. */
    KO_FIRST,
    /** Even its hardest hit at the highest roll leaves you standing. */
    SURVIVE,
    /** Only its high rolls faint you. */
    MAY_FAINT,
    /** Even its lowest roll of its hardest hit faints you. */
    FAINT,
}

/**
 * A move's or a switch's what-if: [hitBack] = the foe's hardest hit on you (its range, of your HP) with [hitBackMove]'s
 * name, [dealt] = what you do to it (a switch: the newcomer's best move), and [outcome]. Null parts weren't read.
 */
data class WhatIf(
    val hitBack: DamageRange?,
    val hitBackMove: String?,
    val dealt: DamageRange?,
    val outcome: TurnOutcome?,
)

/**
 * Using [move] on [foe]: the foe's hardest hit back on [you] and how the turn ends, worst case over each move the foe could
 * reply with. A move that faints the foe for sure ([DamageRange.knocksOut]) before a reply lands (a higher priority than
 * it, or the same and faster by [turnOrder]) ends the turn before that reply; a reply that goes first (a protecting move,
 * a quick attack) is counted for what it does itself. [speedKnown] false (SPOILERS hiding the foe's Speed): only priority
 * says who's first, so KO FIRST never gives the Speeds away. Null when nothing of the foe's moves could be worked out
 * (its moves or stats unread).
 */
fun moveWhatIf(you: MonView, foe: MonView, move: MoveView, speedKnown: Boolean = true): WhatIf? {
    val dealt = damageRange(you, foe, move)
    val mine = moveStats(move.id)?.priority ?: 0
    val order = if (speedKnown) turnOrder(you, foe) else null
    val ko = dealt?.knocksOut == true
    fun firstOver(priority: Int) = mine > priority || (mine == priority && order == TurnOrder.YOU_FIRST)
    val replies = foe.moves.filter { it.pp != 0 }
    val back = hardestHit(foe, you) ?: return dealt?.let {
        // The foe's moves unread: first by priority over a plain move's 0.
        val first = if (replies.isEmpty()) firstOver(0) else replies.all { r -> firstOver(moveStats(r.id)?.priority ?: 0) }
        WhatIf(null, null, it, if (first && ko) TurnOutcome.KO_FIRST else null)
    }
    // Each reply on its own: its priority against yours, its own damage (a status move's none).
    val outcome = replies.maxOfOrNull { r ->
        if (ko && firstOver(moveStats(r.id)?.priority ?: 0)) TurnOutcome.KO_FIRST
        else damageRange(foe, you, against(r, you))?.let(::outcomeOf) ?: TurnOutcome.SURVIVE
    } ?: outcomeOf(back.second)
    return WhatIf(back.second, back.first.name, dealt, outcome)
}

/**
 * Sending [mate] in against [foe]: the switch takes the foe's hit this turn, so the foe's hardest hit on it, whether it
 * stays up, and the best it hits back with next turn ([bestMoveIndex]'s pick, else its hardest). [mate] is a party
 * Pokémon: its stats are the party's ([MonView.stats]), at no stage.
 */
fun switchWhatIf(mate: MonView, foe: MonView): WhatIf? {
    val inBattle = asBattler(mate) ?: return null
    val back = hardestHit(foe, inBattle)
    val moves = inBattle.moves.map { against(it, foe) }
    val attacker = inBattle.copy(moves = moves)
    val pick = bestMoveIndex(attacker, foe)?.let { moves[it] }
    val dealt = (pick?.let { damageRange(attacker, foe, it) }
        ?: moves.mapNotNull { damageRange(attacker, foe, it) }.maxByOrNull { it.maxPct })
    if (back == null && dealt == null) return null
    return WhatIf(back?.second, back?.first?.name, dealt, back?.second?.let(::outcomeOf))
}

private fun outcomeOf(back: DamageRange): TurnOutcome = when {
    back.knocksOut -> TurnOutcome.FAINT
    back.mayKnockOut -> TurnOutcome.MAY_FAINT
    else -> TurnOutcome.SURVIVE
}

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

/** [attacker]'s move that does the most to [defender] at the highest roll, with its range (the coach's threat line: the
 *  foe's hardest hit on you; pass the foe through Spoilers first, hidden moves aren't counted). Null when the moves or
 *  the stats weren't read. */
fun hardestHit(attacker: MonView, defender: MonView): Pair<MoveView, DamageRange>? =
    attacker.moves.filter { it.pp != 0 }.mapNotNull { mv ->
        val aimed = against(mv, defender)
        damageRange(attacker, defender, aimed)?.let { aimed to it }
    }.maxByOrNull { it.second.maxPct }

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

/**
 * How good sending [mate] in against [foe] is, as a 1v1 race in real damage (the switch-in pick, SUGGESTIONS' order):
 * the foe gets a free hit as it comes in, then each turn the faster one hits first. [tier]: 3 = it wins the race,
 * 2 = too close to call (or the foe's moves unknown), 1 = it loses, 0 = it faints coming in. Within a tier, a bigger
 * [margin] (hits it has to spare) and fewer [hits] to knock the foe out rank higher, then more [dealtPct].
 */
data class SwitchRank(val tier: Int, val margin: Int, val hits: Int, val dealtPct: Int) : Comparable<SwitchRank> {
    override fun compareTo(other: SwitchRank): Int =
        compareValuesBy(this, other, { it.tier }, { it.margin }, { -it.hits }, { it.dealtPct })
}

/**
 * [mate]'s [SwitchRank] against [foe]; null where the numbers can't be worked out (stats unread, no damaging move).
 * [staying]: [mate] is the one already out (at its battle stats and stages): staying in takes no free hit, so it ranks
 * against the switch-ins on the same race.
 */
fun switchRank(mate: MonView, foe: MonView, staying: Boolean = false): SwitchRank? {
    if (mate.hp <= 0 || mate.isEgg) return null
    val battler = asBattler(mate) ?: return null
    val dealt = bestPick(battler, foe)?.second
        // One damaging move: no choice, but only a move it can still use (a move out of PP can't win a race).
        ?: battler.moves.filter { it.pp != 0 }.mapNotNull { damageRange(battler, foe, against(it, foe)) }.maxByOrNull { it.maxPct }
        ?: return null
    if (dealt.maxPct <= 0 || dealt.hitsMax <= 0) return null
    // Hits to win at the lowest rolls: the safe count.
    val hits = dealt.hitsMax
    val back = hardestHit(foe, battler)?.second?.takeIf { it.maxPct > 0 }
        ?: return SwitchRank(2, 0, hits, dealt.maxPct)
    // Its hits on the newcomer at the highest rolls, one of them spent as it comes in (none for the one staying in).
    val left = if (staying) back.hitsMin else back.hitsMin - 1
    if (left <= 0) return SwitchRank(0, left, hits, dealt.maxPct)
    val first = when (turnOrder(battler, foe)) {
        TurnOrder.YOU_FIRST -> true
        TurnOrder.FOE_FIRST -> false
        else -> null
    }
    // Faster: its h-th hit lands before the foe's h-th; slower (or a tie, to be safe): after it.
    val margin = if (first == true) left - hits else left - hits - 1
    // One hit short is too close to call: a speed tie or a good roll decides it.
    val tier = when {
        margin >= 0 -> 3
        margin == -1 -> 2
        else -> 1
    }
    return SwitchRank(tier, margin, hits, dealt.maxPct)
}

/*
 * ONE-TAP MOVES' strip: the foe's threat and the coach's plan over the moves.
 */

/** How the race of hits looks with the coach's move. */
enum class CoachVerdict {
    /** The move faints the foe this turn whatever the roll, before it can hit back. */
    KO_NOW,
    /** You faint it first, whatever the rolls: fewer hits than it needs on you (or as many, moving first). */
    WINS,
    /** It faints you first, whatever the rolls. */
    LOSES,
    /** It comes down to the rolls (or the speed tie). */
    CLOSE,
    /** The foe's moves weren't read: only what your move does. */
    UNKNOWN,
}

/**
 * The coach's line: the BEST move ([bestMoveIndex]; with one damaging move, that one), the hits it takes to faint the foe at the lowest roll ([hits]),
 * the hits the foe's hardest move needs on you at its highest roll ([foeHits], null when its moves weren't read), and
 * who moves first. Null when the numbers can't pick a move: better no line than a wrong one.
 */
data class CoachPlan(val moveIndex: Int, val move: String, val hits: Int, val foeHits: Int?, val first: Boolean?, val verdict: CoachVerdict)

fun coachPlan(you: MonView, foe: MonView): CoachPlan? {
    // The BEST move, or the only damaging one with PP (no choice to make, but the race still says who wins).
    val i = bestMoveIndex(you, foe)
        // (A move that faints its user is never the plan, whatever else is left: as BEST, it's out.)
        ?: you.moves.indices.singleOrNull {
            you.moves[it].pp > 0 && moveStats(you.moves[it].id)?.effect != "EXPLOSION" && (damageRange(you, foe, you.moves[it])?.maxPct ?: 0) > 0
        }
        ?: return null
    val mv = you.moves[i]
    val d = damageRange(you, foe, mv) ?: return null
    // Past a few hits, heals and switches change it: no plan.
    if (d.hitsMax <= 0 || d.hitsMax > COACH_MAX_HITS) return null
    val order = turnOrder(you, foe)
    val mine = moveStats(mv.id)?.priority ?: 0
    val theirs = foe.moves.filter { it.pp != 0 }.maxOfOrNull { moveStats(it.id)?.priority ?: 0 } ?: 0
    val first = when {
        mine != theirs -> mine > theirs
        order == null -> null
        order == TurnOrder.TIE -> null
        else -> order == TurnOrder.YOU_FIRST
    }
    if (d.knocksOut && first == true) return CoachPlan(i, mv.name, 1, null, true, CoachVerdict.KO_NOW)
    val back = hardestHit(foe, you)?.second?.takeIf { it.maxPct > 0 }
        ?: return CoachPlan(i, mv.name, d.hitsMax, null, first, CoachVerdict.UNKNOWN)
    // Your worst case against its best, then the other way round.
    val verdict = when {
        d.hitsMax < back.hitsMin || (d.hitsMax == back.hitsMin && first == true) -> CoachVerdict.WINS
        back.hitsMax < d.hitsMin || (back.hitsMax == d.hitsMin && first == false) -> CoachVerdict.LOSES
        else -> CoachVerdict.CLOSE
    }
    return CoachPlan(i, mv.name, d.hitsMax, back.hitsMin, first, verdict)
}

/** The most hits the coach plans for. */
const val COACH_MAX_HITS = 6
