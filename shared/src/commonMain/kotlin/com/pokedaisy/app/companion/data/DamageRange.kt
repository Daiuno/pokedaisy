package com.pokedaisy.app.companion.data

import com.pokedaisy.app.companion.i18n.tr

/**
 * How much of the foe's HP a move takes (battle INFO's damage ranges): the games' damage formula from what the battle
 * has read - the attacker's level, the move's power and kind ([moveKind]: the physical stats, or the special ones),
 * the attacking and defending stat with their stages, the same-type bonus, the type matchup [MoveView.vs] already
 * carries - then the 85-100% roll. Left out: critical hits, abilities, held items, weather, screens and burns, so it's
 * a guide, not the game's exact number. The move's effect ([moveEffect]) is counted: fixed damage (the user's level,
 * a set amount, half the HP left), every hit of a multi-hit move, the target's halved Defense under a move that faints
 * its user (Gen 1 to 4), a turn charging or recharging ([turnsMin]). Null when something it needs wasn't read (stats,
 * the foe's HP) or the move does no damage it can work out (status moves, Counter's). It also counts the uses a KO takes
 * from the HP the foe has left ([DamageRange.hitsLabel]).
 */
data class DamageRange(
    /** The roll's lowest and highest share of the foe's full HP, in percent (rounded down / up). */
    val minPct: Int, val maxPct: Int,
    /** Even the lowest roll takes all the HP the foe has left. */
    val knocksOut: Boolean,
    /** Only a high roll does: the highest takes all the HP left, the lowest doesn't. */
    val mayKnockOut: Boolean = false,
    /** Hits to take the HP the foe has left: at the highest roll every time ([hitsMin]) and at the lowest ([hitsMax]).
     *  0 when the move does nothing to it. */
    val hitsMin: Int = 0, val hitsMax: Int = 0,
    /** What the move does past a plain hit (charging, fainting its user...); null for a plain hit. */
    val effect: MoveEffect? = null,
    /** It can't knock the foe out however often it's used (Endeavor stops at the user's HP). */
    val cantKo: Boolean = false,
) {
    /** Turns [hitsMin] / [hitsMax] uses take with the move's charging and recharging: what a race counts. */
    val turnsMin: Int get() = turnsFor(hitsMin, effect)
    val turnsMax: Int get() = turnsFor(hitsMax, effect)

    /** It can be raced with, use after use: not a move that faints its user, a one-hit KO's gamble or one that can't
     *  knock out. BEST, the coach's move and the switch-in's pick only take these. */
    val racing: Boolean get() = effect?.selfFaint != true && effect?.ohko != true && !cantKo && hitsMax > 0

    /** "40-47%"; just "KO" when even the lowest roll finishes the foe (the range says no more then), "KO?" when only a
     *  high roll does. */
    val label: String get() = when {
        knocksOut -> tr("KO")
        mayKnockOut -> tr("KO?")
        minPct == maxPct -> "$minPct%"
        else -> "$minPct-$maxPct%"
    }

    /** Beside [label], how many hits it takes when that's more than one: "2HKO" when every roll agrees, "2HKO?" when only
     *  high rolls do it in two (like "KO?"). Null for a KO in one (the label says it), for no damage, and past 4 hits. */
    val hitsLabel: String? get() {
        val e = effect
        // A move that faints its user is a one-off: no count of hits, the cost instead.
        if (e?.selfFaint == true) return tr("SELF-KO")
        if (e?.ohko == true) return tr("OHKO")
        if (cantKo) return tr("CAN'T KO")
        // A charging or recharging move counts the turns a KO takes instead of its uses ("4 TURNS").
        val turns = turnsMin
        if (e != null && maxPct > 0 && turns > hitsMin && hitsMin <= MAX_HITS_SHOWN) {
            return if (hitsMin == hitsMax) tr("{0} TURNS", turns) else tr("{0} TURNS?", turns)
        }
        return when {
            hitsMin <= 1 || hitsMin > MAX_HITS_SHOWN -> null
            hitsMin == hitsMax -> tr("{0}HKO", hitsMin)
            else -> tr("{0}HKO?", hitsMin)
        }
    }
}

/** Past this many hits a count says little (a heal or a switch changes it): it isn't shown. */
const val MAX_HITS_SHOWN = 4

fun damageRange(attacker: MonView, defender: MonView, mv: MoveView): DamageRange? {
    if (defender.maxHp <= 0 || attacker.level !in 1..100) return null
    val fx = moveEffect(mv)
    if (fx?.unknownDamage == true) return null
    if (fx?.fixed != null || fx?.ohko == true) return fixedRange(attacker, defender, mv, fx)
    if (mv.power <= 1) return null
    val kind = moveKind(mv) ?: return null
    if (kind == MoveKind.STATUS) return null
    val a = attacker.battleStats ?: return null
    val d = defender.battleStats ?: return null
    val pct = mv.vs.firstOrNull()?.pct ?: return null
    // battleStats: Attack, Defense, Speed, Sp. Atk, Sp. Def; statStages the same order.
    val (ai, di) = if (kind == MoveKind.PHYSICAL) 0 to 1 else 3 to 4
    val atk = staged(a.getOrNull(ai) ?: return null, attacker.statStages?.getOrNull(ai) ?: 0)
    var def = staged(d.getOrNull(di) ?: return null, defender.statStages?.getOrNull(di) ?: 0).coerceAtLeast(1)
    // Up to Gen 4 a move that faints its user halves the target's Defense first.
    if (fx?.selfFaint == true && battleGeneration <= 4) def = (def / 2).coerceAtLeast(1)
    if (pct == 0) return DamageRange(0, 0, false, effect = fx)
    fun hit(power: Int): Long {
        var base = ((2L * attacker.level / 5 + 2) * power * atk / def) / 50 + 2
        if (sameTypeBonus(mv, attacker)) base = base * 3 / 2
        return base * pct / 100
    }
    // Every hit of a use rolled on its own: the fewest hits at the lowest roll, the most at the highest. Triple Kick's
    // three grow by the move's power each.
    val (max, min) = if (fx?.tripleKick == true) {
        val hits = (1..fx.hitsMax).map { hit(mv.power * it) }
        hits.sum() to hits.sumOf { it * 85 / 100 }
    } else {
        val one = hit(mv.power)
        one * (fx?.hitsMax ?: 1) to one * 85 / 100 * (fx?.hitsMin ?: 1)
    }
    return rangeOf(min, max, defender, fx)
}

/** The range from [min] / [max] damage a use on [defender]'s HP, with the uses a KO takes. */
private fun rangeOf(min: Long, max: Long, defender: MonView, fx: MoveEffect?, cantKo: Boolean = false): DamageRange {
    val hp = defender.maxHp.toLong()
    val left = defender.hp.toLong()
    return DamageRange(
        (min * 100 / hp).toInt(), ((max * 100 + hp - 1) / hp).toInt(),
        knocksOut = !cantKo && defender.hp in 1..min,
        mayKnockOut = !cantKo && defender.hp > min && defender.hp <= max,
        hitsMin = if (left <= 0 || max <= 0) 0 else if (cantKo) Int.MAX_VALUE else ((left + max - 1) / max).toInt(),
        hitsMax = if (left <= 0 || max <= 0) 0 else if (cantKo || min <= 0) Int.MAX_VALUE else ((left + min - 1) / min).toInt(),
        effect = fx,
        cantKo = cantKo,
    )
}

/**
 * The moves the formula doesn't give: a set amount, the user's level, half the HP left (never below 1, so it takes a
 * use per halving), Psywave's share of the level (1 to 1.5x on the Game Boy, 0.5 to 1.5x after), Endeavor's cut to the
 * user's HP (never a KO), and a one-hit KO (the whole HP, or nothing against a higher level). A type immunity still
 * stops them.
 */
private fun fixedRange(attacker: MonView, defender: MonView, mv: MoveView, fx: MoveEffect): DamageRange? {
    val immune = (mv.vs.firstOrNull()?.pct ?: chartPct(mv, defender)) == 0
    if (immune) return DamageRange(0, 0, false, effect = fx)
    val level = attacker.level.toLong()
    val hp = defender.hp.toLong()
    return when (fx.fixed) {
        FixedDamage.AMOUNT -> rangeOf(fx.amount.toLong(), fx.amount.toLong(), defender, fx)
        FixedDamage.LEVEL -> rangeOf(level, level, defender, fx)
        FixedDamage.PSYWAVE -> if (battleGeneration <= 2) rangeOf(1, (level * 3 / 2 - 1).coerceAtLeast(1), defender, fx)
            else rangeOf((level / 2).coerceAtLeast(1), level * 3 / 2, defender, fx)
        FixedDamage.ENDEAVOR -> {
            val cut = (hp - attacker.hp).coerceAtLeast(0)
            rangeOf(cut, cut, defender, fx, cantKo = true)
        }
        FixedDamage.HALF_HP -> {
            if (hp <= 0) return DamageRange(0, 0, false, effect = fx)
            val cut = (hp / 2).coerceAtLeast(1)
            // Halving again and again: a use per halving until 1 HP is left, then that last one.
            var left = hp
            var uses = 0
            while (left > 0) { left -= (left / 2).coerceAtLeast(1); uses++ }
            val max = defender.maxHp.toLong()
            DamageRange((cut * 100 / max).toInt(), ((cut * 100 + max - 1) / max).toInt(), knocksOut = hp == 1L,
                hitsMin = uses, hitsMax = uses, effect = fx)
        }
        null -> {
            // A one-hit KO: the whole HP, or nothing when the user is the lower level.
            if (fx.ohko && attacker.level < defender.level) return DamageRange(0, 0, false, effect = fx)
            DamageRange(100, 100, knocksOut = false, mayKnockOut = hp > 0, hitsMin = 1, hitsMax = Int.MAX_VALUE, effect = fx)
        }
    }
}

/** [mv]'s matchup on [defender] by the running game's chart (percent; 100 for a typeless move): for a move whose
 *  [MoveView.vs] wasn't worked out, and [against]'s. */
internal fun chartPct(mv: MoveView, defender: MonView): Int {
    val atk = typeIdOf(mv.type).takeIf { it != TYPE_NONE } ?: return 100
    val d = defender.types.map(::typeIdOf)
    return moveMultiplierPct(mv.name, atk, d.getOrElse(0) { TYPE_NONE }, d.getOrElse(1) { TYPE_NONE }, d.getOrElse(2) { TYPE_NONE })
}

/** A stat at a stage (-6..+6): 2 / (2 - s) below, (2 + s) / 2 above. */
internal fun staged(stat: Int, stage: Int): Long {
    val s = stage.coerceIn(-6, 6)
    return if (s >= 0) stat.toLong() * (2 + s) / 2 else stat.toLong() * 2 / (2 - s)
}

/** Whether [mv] gets the same-type bonus from [attacker]: by the type it hits with ([moveTypeFor]: Revelation Dance takes
 *  the user's first type, whatever type the game lists for it). */
internal fun sameTypeBonus(mv: MoveView, attacker: MonView): Boolean {
    val listed = typeIdOf(mv.type)
    val user = attacker.types.map(::typeIdOf)
    val hits = moveTypeFor(mv.name, listed, user)
    return if (hits == listed) mv.type in attacker.types else hits in user
}
