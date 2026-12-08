package com.pokedaisy.app.companion

/**
 * Shared wall-clock scheduler for full telemetry snapshots and fast battle-state checks.
 *
 * Driven strictly by wall-clock milliseconds ([nowMs]) rather than emulator frame counts so
 * fast-forward never multiplies RAM polling or decode work. Callers own thread confinement
 * (both Android and iOS invoke this from the emulator loop thread).
 */
class TelemetryCadence {
    private var lastSampleMs = UNSET
    private var lastBattlePollMs = UNSET

    /** Returns the full-snapshot interval for the current battle and companion-visibility state. */
    fun sampleIntervalMs(inBattle: Boolean, companionVisible: Boolean): Long = when {
        !companionVisible -> SAMPLE_HIDDEN_MS
        inBattle -> SAMPLE_VISIBLE_IN_BATTLE_MS
        else -> SAMPLE_VISIBLE_OVERWORLD_MS
    }

    /** Returns the fast battle-state poll interval for the current battle state. */
    fun battlePollIntervalMs(inBattle: Boolean): Long =
        if (inBattle) BATTLE_POLL_IN_BATTLE_MS else BATTLE_POLL_OVERWORLD_MS

    /**
     * Returns true when a full companion snapshot is due at [nowMs] and advances the schedule.
     *
     * Battle state transitions still trigger an immediate snapshot out-of-band via `battle.changed`.
     */
    fun shouldSample(nowMs: Long, inBattle: Boolean, companionVisible: Boolean): Boolean {
        val elapsed = nowMs - lastSampleMs
        if (lastSampleMs == UNSET || elapsed < 0L || elapsed >= sampleIntervalMs(inBattle, companionVisible)) {
            lastSampleMs = nowMs
            return true
        }
        return false
    }

    /**
     * Returns true when a fast battle-state poll is due at [nowMs] and advances the schedule.
     *
     * While [holdFrame] is true (turbo switch running behind a held picture), polls every frame
     * so the turbo never overshoots into the next turn.
     */
    fun shouldPollBattle(nowMs: Long, inBattle: Boolean, holdFrame: Boolean): Boolean {
        if (holdFrame) {
            lastBattlePollMs = nowMs
            return true
        }
        val elapsed = nowMs - lastBattlePollMs
        if (lastBattlePollMs == UNSET || elapsed < 0L || elapsed >= battlePollIntervalMs(inBattle)) {
            lastBattlePollMs = nowMs
            return true
        }
        return false
    }

    /** Clears recorded timestamps so the next sample and battle poll fire immediately. */
    fun reset() {
        lastSampleMs = UNSET
        lastBattlePollMs = UNSET
    }

    companion object {
        const val BATTLE_POLL_IN_BATTLE_MS = 100L
        const val BATTLE_POLL_OVERWORLD_MS = 250L
        const val SAMPLE_VISIBLE_IN_BATTLE_MS = 500L
        const val SAMPLE_VISIBLE_OVERWORLD_MS = 1000L
        const val SAMPLE_HIDDEN_MS = 2000L

        private const val UNSET = Long.MIN_VALUE
    }
}
