package com.pokedaisy.app.companion.data

/*
 * What a move does past one plain hit, for the battle's numbers ([damageRange] and the races built on it): a move that
 * faints its user, damage that doesn't follow the formula, more than one hit a use, a turn spent charging or
 * recharging. Read from the game's own move effect ([MoveStats.effect]); a move with none known is one plain hit.
 */

/** Damage the formula doesn't give: a fixed amount ([MoveEffect.amount]), the user's level, half the target's HP left,
 *  Psywave's random share of the level, or Endeavor's cut down to the user's HP. */
enum class FixedDamage { AMOUNT, LEVEL, HALF_HP, PSYWAVE, ENDEAVOR }

/** Power that the battle decides: by the user's status, its HP, a random magnitude, the foe's status, or growing use
 *  after use (Rollout, Fury Cutter). */
enum class PowerRule { FACADE, ERUPTION, FLAIL, MAGNITUDE, SMELLINGSALT, ROLLOUT, FURY_CUTTER, REVENGE }

/** When the move works at all: only on a sleeping target (Dream Eater), only while the user sleeps (Snore), only if the
 *  user isn't hit first that turn (Focus Punch), only on its first turn out (Fake Out). */
enum class MoveCondition { TARGET_ASLEEP, USER_ASLEEP, NOT_HIT_FIRST, FIRST_TURN }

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
    /** Recoil: this share of the damage dealt hurts the user ([recoilDiv] = 4 is a quarter). 0 = none. */
    val recoilDiv: Int = 0,
    /** Drain: half of the damage dealt comes back to the user. */
    val drains: Boolean = false,
    /** A stat of the user's ([battleStats]' order) that drops by [selfDropBy] stages after each use. */
    val selfDropStat: Int = -1,
    val selfDropBy: Int = 0,
    /** Superpower drops a second one too (its Defense). */
    val selfDropStat2: Int = -1,
    val power: PowerRule? = null,
    val condition: MoveCondition? = null,
    /** It leaves the target at 1 HP: never a KO (False Swipe). */
    val leavesOne: Boolean = false,
    /** It lands two turns later (Future Sight, Doom Desire): typeless up to Gen 4. */
    val delayed: Boolean = false,
    /** A raised critical hit rate. */
    val highCrit: Boolean = false,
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
    "SOLAR_BEAM", "RAZOR_WIND", "SKULL_BASH", "SEMI_INVULNERABLE" -> MoveEffect(charge = 1)
    "SKY_ATTACK" -> MoveEffect(charge = 1, highCrit = true)
    "RECHARGE" -> MoveEffect(recharge = 1)
    "BEAT_UP", "SPIT_UP", "PRESENT", "RETURN", "FRUSTRATION", "LOW_KICK", "COUNTER", "MIRROR_COAT", "BIDE" -> MoveEffect(unknownDamage = true)
    // Take Down, Submission: a quarter back; Double-Edge, Volt Tackle a third from Gen 3 on (a quarter before).
    "RECOIL" -> MoveEffect(recoilDiv = 4)
    "DOUBLE_EDGE" -> MoveEffect(recoilDiv = if (battleGeneration <= 2) 4 else 3)
    "ABSORB" -> MoveEffect(drains = true)
    "DREAM_EATER" -> MoveEffect(drains = true, condition = MoveCondition.TARGET_ASLEEP)
    "SNORE" -> MoveEffect(condition = MoveCondition.USER_ASLEEP)
    "FOCUS_PUNCH" -> MoveEffect(condition = MoveCondition.NOT_HIT_FIRST)
    "FAKE_OUT" -> MoveEffect(condition = MoveCondition.FIRST_TURN)
    "FALSE_SWIPE" -> MoveEffect(leavesOne = true)
    "FUTURE_SIGHT" -> MoveEffect(delayed = true)
    // Overheat, Psycho Boost: Sp. Atk two stages down after each; Superpower: Attack and Defense one each.
    "OVERHEAT" -> MoveEffect(selfDropStat = 3, selfDropBy = 2)
    "SUPERPOWER" -> MoveEffect(selfDropStat = 0, selfDropStat2 = 1, selfDropBy = 1)
    "FACADE" -> MoveEffect(power = PowerRule.FACADE)
    "ERUPTION" -> MoveEffect(power = PowerRule.ERUPTION)
    "FLAIL" -> MoveEffect(power = PowerRule.FLAIL)
    "MAGNITUDE" -> MoveEffect(power = PowerRule.MAGNITUDE)
    "SMELLINGSALT" -> MoveEffect(power = PowerRule.SMELLINGSALT)
    "ROLLOUT" -> MoveEffect(power = PowerRule.ROLLOUT)
    "FURY_CUTTER" -> MoveEffect(power = PowerRule.FURY_CUTTER)
    "REVENGE" -> MoveEffect(power = PowerRule.REVENGE)
    "HIGH_CRITICAL", "BLAZE_KICK", "POISON_TAIL" -> MoveEffect(highCrit = true)
    else -> null
}

/** [base] power at the [use]-th use in a row (1 = the first), by [rule]; [user] / [target] as the battle has them. */
internal fun ruledPower(rule: PowerRule?, base: Int, use: Int, user: MonView, target: MonView, low: Boolean): Int = when (rule) {
    null, PowerRule.REVENGE -> base
    PowerRule.FACADE -> if (user.status in setOf("BRN", "PSN", "TOX", "PAR")) base * 2 else base
    PowerRule.ERUPTION -> if (user.maxHp <= 0) base else (base * user.hp / user.maxHp).coerceAtLeast(1)
    PowerRule.FLAIL -> flailPower(user)
    PowerRule.MAGNITUDE -> if (low) 10 else 150
    PowerRule.SMELLINGSALT -> if (target.status == "PAR") base * 2 else base
    // Rollout doubles over five turns in a row, then starts over; Fury Cutter doubles until it's used 5 times.
    PowerRule.ROLLOUT -> base shl ((use - 1) % 5)
    PowerRule.FURY_CUTTER -> base shl (use - 1).coerceAtMost(4)
}

/** Flail / Reversal: the less HP left, the harder (Gen 4's thresholds, 64ths of the HP; 48ths before). */
private fun flailPower(user: MonView): Int {
    if (user.maxHp <= 0) return 20
    return if (battleGeneration >= 4) {
        val p = 64 * user.hp / user.maxHp
        when { p <= 1 -> 200; p <= 5 -> 150; p <= 12 -> 100; p <= 21 -> 80; p <= 42 -> 40; else -> 20 }
    } else {
        val p = 48 * user.hp / user.maxHp
        when { p <= 1 -> 200; p <= 4 -> 150; p <= 9 -> 100; p <= 16 -> 80; p <= 32 -> 40; else -> 20 }
    }
}

/** Turns [uses] uses of a move take, its charging and recharging counted: the last use needs no recharge after it. */
internal fun turnsFor(uses: Int, fx: MoveEffect?): Int = when {
    uses <= 0 -> 0
    uses == Int.MAX_VALUE -> Int.MAX_VALUE
    fx == null -> uses
    else -> uses * (1 + fx.charge) + (uses - 1) * fx.recharge
}
