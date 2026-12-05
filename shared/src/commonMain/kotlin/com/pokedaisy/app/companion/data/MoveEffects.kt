package com.pokedaisy.app.companion.data

/*
 * What a move does past one plain hit, for the battle's numbers ([damageRange] and the races built on it): a move that
 * faints its user, damage that doesn't follow the formula, more than one hit a use, a turn spent charging or
 * recharging. Read from the game's own move effect ([MoveStats.effect]); a move with none known is one plain hit.
 */

/** Damage the formula doesn't give: a fixed amount ([MoveEffect.amount]), the user's level, half the target's HP left,
 *  Psywave's random share of the level, or Endeavor's cut down to the user's HP. */
enum class FixedDamage { AMOUNT, LEVEL, HALF_HP, PSYWAVE, ENDEAVOR }

/**
 * A move's effect on the numbers. [hitsMin]..[hitsMax] hits a use (each rolled), [tripleKick]: three hits growing by the
 * move's power each time. [charge] turns before each use deals its damage (a charging move, one that flies or digs
 * first), [recharge] turns after each use before the next. [unknownDamage]: its damage hangs on something the battle
 * doesn't read (the party for Beat Up): no number rather than a wrong one.
 */
data class MoveEffect(
    val selfFaint: Boolean = false,
    val fixed: FixedDamage? = null,
    val amount: Int = 0,
    val ohko: Boolean = false,
    val hitsMin: Int = 1,
    val hitsMax: Int = 1,
    val tripleKick: Boolean = false,
    val charge: Int = 0,
    val recharge: Int = 0,
    val unknownDamage: Boolean = false,
)

/** The generation whose battle rules run (1 and 2 on the Game Boy, 3 on the GBA, 4 and 5 on the DS). */
internal val battleGeneration: Int get() = when {
    activeGame.isGen1 -> 1
    activeGame.isGen2 -> 2
    activeGame.isGen5 -> 5
    activeGame.isDsGame -> 4
    else -> 3
}

/** The original Game Boy carts, whose move ids and effects are the GBA games' first 251 ([MoveStatsGen.kt]). */
private val GAME_BOY_RETAIL = setOf(
    GameKind.YELLOW, GameKind.RED, GameKind.BLUE, GameKind.GREEN_JP, GameKind.CRYSTAL, GameKind.CRYSTAL_CLEAR, GameKind.GOLD, GameKind.SILVER,
)

/** The Game Boy's last move id (Gen 2's 251; Gen 1 stops at 165). */
private const val GAME_BOY_MOVES = 251

/** [id]'s effect name in the running game (gBattleMoves' EFFECT_* without the prefix); null where it isn't known. */
fun moveEffectName(id: Int): String? {
    if (id <= 0) return null
    moveStats(id)?.effect?.takeIf { it.isNotEmpty() }?.let { return it }
    // The Game Boy's moves are the GBA games' first 251, same ids and effects.
    if (activeGame in GAME_BOY_RETAIL && id <= GAME_BOY_MOVES) return vanillaMoveStats.getOrNull(id)?.effect
    return null
}

/** What [mv] does past a plain hit in the running game; null for a plain hit (or an effect the numbers don't need). */
fun moveEffect(mv: MoveView): MoveEffect? = moveEffectOf(moveEffectName(mv.id))

/** [effect] (a [MoveStats.effect] name) as a [MoveEffect]. */
internal fun moveEffectOf(effect: String?): MoveEffect? = when (effect) {
    "EXPLOSION" -> MoveEffect(selfFaint = true)
    "LEVEL_DAMAGE" -> MoveEffect(fixed = FixedDamage.LEVEL)
    "SONICBOOM" -> MoveEffect(fixed = FixedDamage.AMOUNT, amount = 20)
    "DRAGON_RAGE" -> MoveEffect(fixed = FixedDamage.AMOUNT, amount = 40)
    "SUPER_FANG" -> MoveEffect(fixed = FixedDamage.HALF_HP)
    "PSYWAVE" -> MoveEffect(fixed = FixedDamage.PSYWAVE)
    "ENDEAVOR" -> MoveEffect(fixed = FixedDamage.ENDEAVOR)
    "OHKO" -> MoveEffect(ohko = true)
    "MULTI_HIT" -> MoveEffect(hitsMin = 2, hitsMax = 5)
    "DOUBLE_HIT", "TWINEEDLE" -> MoveEffect(hitsMin = 2, hitsMax = 2)
    "TRIPLE_KICK" -> MoveEffect(hitsMin = 3, hitsMax = 3, tripleKick = true)
    "SOLAR_BEAM", "RAZOR_WIND", "SKULL_BASH", "SKY_ATTACK", "SEMI_INVULNERABLE" -> MoveEffect(charge = 1)
    "RECHARGE" -> MoveEffect(recharge = 1)
    "BEAT_UP" -> MoveEffect(unknownDamage = true)
    else -> null
}

/** Turns [uses] uses of a move take, its charging and recharging counted: the last use needs no recharge after it. */
internal fun turnsFor(uses: Int, fx: MoveEffect?): Int = when {
    uses <= 0 -> 0
    uses == Int.MAX_VALUE -> Int.MAX_VALUE
    fx == null -> uses
    else -> uses * (1 + fx.charge) + (uses - 1) * fx.recharge
}
