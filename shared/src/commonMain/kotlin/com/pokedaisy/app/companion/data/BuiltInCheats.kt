package com.pokedaisy.app.companion.data

/**
 * CHEATS' BUILT IN rows (GBA games the companion reads natively): cheats with no code to find, done through the game's
 * own memory as the companion maps it, each off until turned on and only while CHEATS is ON (achievements pause, as
 * for any cheat). The engine runs [step] between frames.
 *
 * - [Kind.INFINITE_HP]: in a battle, your Pokémon's HP back to full every frame (gBattleMons[0] / [2], [BattleMonLayout]
 *   hp / maxHp). A single hit bigger than its whole HP still knocks it out, as with the usual codes.
 * - [Kind.INFINITE_PP]: in a battle, a move's PP put back to what it had when the battle started.
 * - [Kind.MAX_MONEY]: money held at the most the game allows ([NativeConfig.maxMoney]), stored as the game stores it
 *   (XORed with the save's key, [readMoney]'s way); the save keeps it once the game saves.
 *
 * The Gen 5 DS games (Black, White, Black 2, White 2: [GEN5_CARTS]) run the same three through [Session.stepGen5], on
 * their own structures: the battle's BTL_POKEPARAMs (both of the main module's copies, [Gen5Battle.offParties2]) and the
 * save image's money ([Gen5Config.moneyOff], plain, at most [GEN5_MAX_MONEY]).
 */
object BuiltInCheats {
    enum class Kind(val label: String) { INFINITE_HP("INFINITE HP"), INFINITE_PP("INFINITE PP"), MAX_MONEY("MAX MONEY") }

    /** The kinds [cfg] can run: the battle ones need the battlers mapped, money its offset. */
    fun supported(cfg: NativeConfig?): List<Kind> {
        if (cfg == null) return emptyList()
        return buildList {
            if (cfg.battleMons != 0L) { add(Kind.INFINITE_HP); add(Kind.INFINITE_PP) }
            if (cfg.moneyOff >= 0) add(Kind.MAX_MONEY)
        }
    }

    /** The Gen 5 carts (code + revision) the built-ins were played on headless, 2026-12-13: the US / Europe Black, White,
     * Black 2 and White 2 (a wild battle each with the writes made every frame, money through a save and a reboot). */
    val GEN5_CARTS = setOf("IRBO" to 0, "IRAO" to 0, "IREO" to 0, "IRDO" to 0)

    /** The most money a Gen 5 game holds. */
    const val GEN5_MAX_MONEY = 9_999_999L

    /** The kinds a DS game can run: all three on a [GEN5_CARTS] cart that isn't a hack on its header, none elsewhere. */
    fun supportedDs(code: String, rev: Int, hackHeader: Boolean): List<Kind> =
        if (!hackHeader && (code to rev) in GEN5_CARTS) Kind.entries.toList() else emptyList()

    /** One game's running state: each of your battlers' PP as it came out (by who it is: species and moves). */
    class Session {
        private class Out(val who: ByteArray, val pp: ByteArray)
        private val out = HashMap<Int, Out>()

        /**
         * Applies [on] (with [cfg]) between frames: [read] / [write] the core's memory, [inBattle] the battle flag the
         * sample read. Writes only what differs from what's wanted. Returns how many writes it made (for the log).
         */
        fun step(cfg: NativeConfig, on: Set<Kind>, inBattle: Boolean,
                 read: (Long, Int) -> ByteArray?, write: (Long, ByteArray) -> Boolean): Int {
            var writes = 0
            if (!inBattle) out.clear()
            if (inBattle && cfg.battleMons != 0L && (Kind.INFINITE_HP in on || Kind.INFINITE_PP in on)) {
                val l = cfg.battleMonLayout
                for (battler in intArrayOf(0, 2)) {
                    val base = cfg.battleMons + battler.toLong() * l.size
                    val mon = read(base, l.size) ?: continue
                    if (u16le(mon, l.species) and l.speciesMask == 0) continue
                    if (Kind.INFINITE_HP in on) {
                        val hp = u16le(mon, l.hp)
                        val max = u16le(mon, l.maxHp)
                        if (hp in 1 until max && write(base + l.hp, byteArrayOf(max.toByte(), (max shr 8).toByte()))) writes++
                    }
                    // A Pokémon switched in is another one: its PP as it came out is what's kept.
                    val who = mon.copyOfRange(l.species, l.species + 2) + mon.copyOfRange(l.moves, l.moves + 8)
                    val pp = mon.copyOfRange(l.pp, l.pp + 4)
                    val kept = out[battler]?.takeIf { it.who.contentEquals(who) }?.pp ?: pp.also { out[battler] = Out(who, it) }
                    if (Kind.INFINITE_PP in on && (0 until 4).any { (pp[it].toInt() and 0xFF) < (kept[it].toInt() and 0xFF) }) {
                        val fixed = ByteArray(4) { maxOf(pp[it].toInt() and 0xFF, kept[it].toInt() and 0xFF).toByte() }
                        if (write(base + l.pp, fixed)) writes++
                    }
                }
            }
            if (Kind.MAX_MONEY in on && cfg.moneyOff >= 0) writes += maxMoney(cfg, read, write)
            return writes
        }

        /**
         * [step] for a Gen 5 DS game ([cfg], its battle read from the running proc itself: [Gen5Battle]). In a battle, each
         * of the player's Pokémon out (the battle party's first one, two in a double battle, three in a triple or rotation
         * battle) is written in both of the battle's copies, matched by its id ([GEN5_POKE_ID]): HP to its max while above 0
         * (a fainted one stays fainted), PP back to what it had when it came out. A hit bigger than its whole HP (recoil
         * too) still knocks it out, as with the usual codes. The game writes the battle's HP and PP into the party when the
         * battle ends. Money: the save image's u32 held at [GEN5_MAX_MONEY].
         */
        fun stepGen5(cfg: Gen5Config, on: Set<Kind>, read: (Long, Int) -> ByteArray?, write: (Long, ByteArray) -> Boolean): Int {
            var writes = 0
            val b = cfg.battle
            val main = if (b != null && (Kind.INFINITE_HP in on || Kind.INFINITE_PP in on)) gen5BattleMain(b, read) else null
            if (main == null || b == null) out.clear() else {
                val rule = read(main.second + b.offRule, 4)?.let { u32le(it, 0) } ?: 0L
                val outCount = when (rule) { 0L -> 1; 1L -> 2; else -> 3 }
                val lists = longArrayOf(main.first + b.offParties, main.first + b.offParties2)
                    .map { a -> read(a, PARTY_SIZE * 4)?.let { w -> LongArray(PARTY_SIZE) { u32le(w, it * 4) } } }
                val first = lists[0] ?: return writes + gen5Money(cfg, on, read, write)
                for (i in 0 until outCount) {
                    val a = first[i].takeIf { inRam(it) } ?: continue
                    val mon = read(a, GEN5_BTL_SIZE) ?: continue
                    val species = u16le(mon, GEN5_BTL_SPECIES)
                    if (species !in 1..cfg.maxSpecies) continue
                    val id = mon[GEN5_POKE_ID].toInt() and 0xFF
                    // The same Pokémon in the second copy, by its id.
                    val twin = lists[1]?.firstOrNull { inRam(it) && read(it + GEN5_POKE_ID, 1)?.get(0)?.toInt()?.and(0xFF) == id }
                    val who = mon.copyOfRange(GEN5_BTL_SPECIES, GEN5_BTL_SPECIES + 2) +
                        ByteArray(8) { mon[GEN5_BTL_MOVES + (it / 2) * GEN5_BTL_MOVE_SIZE + it % 2] }
                    val pp = ByteArray(4) { mon[GEN5_BTL_MOVES + it * GEN5_BTL_MOVE_SIZE + 2] }
                    val key = 0x100 + id
                    val kept = out[key]?.takeIf { it.who.contentEquals(who) }?.pp ?: pp.also { out[key] = Out(who, it) }
                    for (addr in listOfNotNull(a, twin)) {
                        val m = if (addr == a) mon else read(addr, GEN5_BTL_SIZE) ?: continue
                        if (Kind.INFINITE_HP in on) {
                            val hp = u16le(m, GEN5_BTL_HP)
                            val max = u16le(m, GEN5_BTL_MAX_HP)
                            if (hp in 1 until max && write(addr + GEN5_BTL_HP, byteArrayOf(max.toByte(), (max shr 8).toByte()))) writes++
                        }
                        if (Kind.INFINITE_PP in on) for (k in 0 until 4) {
                            val o = GEN5_BTL_MOVES + k * GEN5_BTL_MOVE_SIZE + 2
                            if ((m[o].toInt() and 0xFF) < (kept[k].toInt() and 0xFF) && write(addr + o, byteArrayOf(kept[k]))) writes++
                        }
                    }
                }
            }
            return writes + gen5Money(cfg, on, read, write)
        }

        private fun gen5Money(cfg: Gen5Config, on: Set<Kind>, read: (Long, Int) -> ByteArray?, write: (Long, ByteArray) -> Boolean): Int {
            if (Kind.MAX_MONEY !in on) return 0
            val img = gen5Image({ a, n -> read(a, n) ?: ByteArray(n) }, cfg)
            if (img < 0) return 0
            val now = read(img + cfg.moneyOff, 4)?.let { u32le(it, 0) } ?: return 0
            if (now == GEN5_MAX_MONEY) return 0
            return if (write(img + cfg.moneyOff, ByteArray(4) { (GEN5_MAX_MONEY shr (8 * it)).toByte() })) 1 else 0
        }

        private fun maxMoney(cfg: NativeConfig, read: (Long, Int) -> ByteArray?, write: (Long, ByteArray) -> Boolean): Int {
            fun ptr(p: Long) = if (cfg.staticSaveBlocks) p else read(p, 4)?.let { u32le(it, 0) } ?: 0L
            val sb1 = ptr(cfg.saveBlock1Ptr)
            if (sb1 !in 0x02000000L until 0x04000000L) return 0
            var key = 0L
            if (cfg.encryptionKeyOff >= 0) {
                val sb2 = ptr(cfg.saveBlock2Ptr)
                if (sb2 !in 0x02000000L until 0x04000000L) return 0
                key = read(sb2 + cfg.encryptionKeyOff, 4)?.let { u32le(it, 0) } ?: return 0
            }
            val stored = cfg.maxMoney xor key
            val now = read(sb1 + cfg.moneyOff, 4)?.let { u32le(it, 0) } ?: return 0
            if (now == stored) return 0
            return if (write(sb1 + cfg.moneyOff, ByteArray(4) { (stored shr (8 * it)).toByte() })) 1 else 0
        }
    }
}

// A Gen 5 BTL_POKEPARAM's fields the built-ins touch (decodeGen5BattleMon reads the same): species, max HP, HP, and four
// 14-byte moves { u16 move, u8 pp, u8 max pp, ... }.
private const val GEN5_BTL_SIZE = 0x140
private const val GEN5_BTL_SPECIES = 0x0C
private const val GEN5_BTL_MAX_HP = 0x0E
private const val GEN5_BTL_HP = 0x10
private const val GEN5_BTL_MOVES = 0x104
private const val GEN5_BTL_MOVE_SIZE = 14

private fun inRam(a: Long) = a in 0x02000000L until 0x02400000L

/** The running battle's main module and its setup (BATTLE_SETUP_PARAM), or null outside a battle ([Gen5Battle]). */
private fun gen5BattleMain(b: Gen5Battle, read: (Long, Int) -> ByteArray?): Pair<Long, Long>? {
    fun p(a: Long) = read(a, 4)?.let { u32le(it, 0) } ?: 0L
    val gs = p(b.gameSystemPtr).takeIf { inRam(it) } ?: return null
    val ps = p(gs + b.offProcSys).takeIf { inRam(it) } ?: return null
    val proc = p(ps + b.offCurrentProc).takeIf { inRam(it) } ?: return null
    if (p(proc + b.offProcOverlay) != b.battleOverlay.toLong()) return null
    val main = p(proc + b.offProcWork).takeIf { inRam(it) } ?: return null
    val param = p(proc + b.offProcParam).takeIf { inRam(it) } ?: return null
    return main to param
}
