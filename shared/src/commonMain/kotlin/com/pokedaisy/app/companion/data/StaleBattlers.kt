package com.pokedaisy.app.companion.data

/**
 * The Game Boy games' battle structs (wBattleMon / wEnemyMon) keep the last battle's Pokémon until the new battle loads
 * its own: the game says it's in a battle a moment before that, and the BATTLE tab showed the last foe. A wild foe has
 * nothing else to be checked against, so the foe's struct as the last battle left it is remembered, and while the new
 * battle still holds exactly those bytes no battler is shown. The player's battler must be one of the party (species and
 * level) until the foe is the new one. Each reader keeps one of these.
 */
internal class StaleBattlers {
    private var wasInBattle = false
    /** The foe's struct at the last in-battle sample, and the play time it was read at. */
    private var lastFoe: ByteArray? = null
    private var lastFoeAt = 0L
    /** What the battle started over: the last battle's final foe. */
    private var startFoe: ByteArray? = null
    private var startFoeAt = 0L
    private var fresh = false
    private var startedAt = -1L
    private var samples = 0

    /**
     * Whether [mons] (by position) are this battle's. [frames] is the play time in frames: a struct that hasn't changed
     * since an earlier battle counts as stale only if time has passed since (a state loaded back, or a test reading
     * the same fixture again, reads the same bytes at the same time).
     */
    fun fresh(inBattle: Boolean, frames: Long, foeRaw: ByteArray, mons: List<BattleMon>, party: List<Mon>): Boolean {
        if (!inBattle) {
            wasInBattle = false
            fresh = false
            return true
        }
        if (!wasInBattle) {
            wasInBattle = true
            startFoe = lastFoe; startFoeAt = lastFoeAt
            fresh = false; startedAt = frames; samples = 0
        }
        lastFoe = foeRaw.copyOf(); lastFoeAt = frames
        if (fresh) return true
        samples++
        val foeOld = startFoe?.let { it.contentEquals(foeRaw) && frames > startFoeAt } == true
        val player = mons[BATTLE_POS_PLAYER_LEFT]
        val playerOk = player.species == 0 || party.isEmpty() || party.any { it.species == player.species && it.level == player.level }
        val hasFoe = mons[BATTLE_POS_OPPONENT_LEFT].species != 0
        val giveUp = frames - startedAt > STALE_GIVE_UP_FRAMES || samples > STALE_GIVE_UP_SAMPLES
        fresh = (hasFoe && !foeOld && playerOk) || giveUp
        return fresh
    }

    private companion object {
        /** A battle whose battlers never pass shows them anyway after 10 s (or this many samples, if the clock stands). */
        const val STALE_GIVE_UP_FRAMES = 600L
        const val STALE_GIVE_UP_SAMPLES = 40
    }
}
