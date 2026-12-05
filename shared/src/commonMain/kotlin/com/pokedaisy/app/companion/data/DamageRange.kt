package com.pokedaisy.app.companion.data

import com.pokedaisy.app.companion.i18n.tr

/**
 * How much of the foe's HP a move takes (battle INFO's damage ranges): the games' damage formula from what the battle
 * has read - the attacker's level, the move's power and kind ([moveKind]: the physical stats, or the special ones),
 * the attacking and defending stat with their stages, the same-type bonus, the type matchup [MoveView.vs] already
 * carries - then the 85-100% roll. Left out: critical hits, abilities, held items, weather, screens and burns, so it's
 * a guide, not the game's exact number. Null when something it needs wasn't read (stats, the foe's HP) or the move
 * does no regular damage (status moves, fixed-damage moves at power 1). It also counts the hits a KO takes from the HP
 * the foe has left ([DamageRange.hitsLabel]).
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
) {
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
    val hitsLabel: String? get() = when {
        hitsMin <= 1 || hitsMin > MAX_HITS_SHOWN -> null
        hitsMin == hitsMax -> tr("{0}HKO", hitsMin)
        else -> tr("{0}HKO?", hitsMin)
    }
}

/** Past this many hits a count says little (a heal or a switch changes it): it isn't shown. */
const val MAX_HITS_SHOWN = 4

fun damageRange(attacker: MonView, defender: MonView, mv: MoveView): DamageRange? {
    if (mv.power <= 1 || defender.maxHp <= 0 || attacker.level !in 1..100) return null
    val kind = moveKind(mv) ?: return null
    if (kind == MoveKind.STATUS) return null
    val a = attacker.battleStats ?: return null
    val d = defender.battleStats ?: return null
    val pct = mv.vs.firstOrNull()?.pct ?: return null
    // battleStats: Attack, Defense, Speed, Sp. Atk, Sp. Def; statStages the same order.
    val (ai, di) = if (kind == MoveKind.PHYSICAL) 0 to 1 else 3 to 4
    val atk = staged(a.getOrNull(ai) ?: return null, attacker.statStages?.getOrNull(ai) ?: 0)
    val def = staged(d.getOrNull(di) ?: return null, defender.statStages?.getOrNull(di) ?: 0).coerceAtLeast(1)
    if (pct == 0) return DamageRange(0, 0, false)
    var base = ((2L * attacker.level / 5 + 2) * mv.power * atk / def) / 50 + 2
    if (sameTypeBonus(mv, attacker)) base = base * 3 / 2
    val max = base * pct / 100
    val min = max * 85 / 100
    val hp = defender.maxHp.toLong()
    val left = defender.hp.toLong()
    return DamageRange(
        (min * 100 / hp).toInt(), ((max * 100 + hp - 1) / hp).toInt(),
        knocksOut = defender.hp in 1..min,
        mayKnockOut = defender.hp > min && defender.hp <= max,
        hitsMin = if (left <= 0 || max <= 0) 0 else ((left + max - 1) / max).toInt(),
        hitsMax = if (left <= 0 || max <= 0) 0 else if (min <= 0) Int.MAX_VALUE else ((left + min - 1) / min).toInt(),
    )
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
