package com.pokedaisy.app.companion.data

import org.junit.Assume
import org.junit.Test
import java.io.File
import okio.Path.Companion.toPath

/**
 * Opt-in: [DsCenter] on a real game's RAM, for nds_dump. `DS_CENTER_LIVE=<dir>` holds `mainram.bin` (nds_dump's `dump`),
 * `DS_CENTER_ROM` the cart, `DS_CENTER_GAME` its [GameKind] and `DS_CENTER_MODE` one of
 * - `damage`: each Pokémon's HP to 1, status poisoned, its first move's PP to 0 (to see the game take a record of ours),
 * - `heal`: HEAL THE PARTY,
 * - `forget:SLOT:INDEX`: FORGET A MOVE,
 * - `tm:ITEM:MOVE:SLOT:INDEX`: a TM / HM used from the bag ([DsTm]),
 * - `relearn:SLOT:MOVE:INDEX`: RELEARN A MOVE (INDEX -1 = a free slot),
 * - `nick:SLOT:NAME:SPECIES_NAME`: NICKNAME,
 * - `check`: print the party as the companion reads it.
 * Several modes run one after the other, comma separated. The words that changed go to `<dir>/pokes.txt` as nds_dump `poke32` lines.
 */
class DsCenterLiveTest {
    /** Every DS HM's move (Gen 4's eight with HeartGold's Whirlpool, Gen 5's Dive): never forgotten for a TM. */
    private val HM_MOVES = setOf(15, 19, 57, 70, 127, 249, 250, 291, 431, 432)

    @Test
    fun live() {
        val dir = System.getenv("DS_CENTER_LIVE")
        Assume.assumeTrue("set DS_CENTER_LIVE", dir != null)
        val game = GameKind.valueOf(System.getenv("DS_CENTER_GAME"))
        val rom = System.getenv("DS_CENTER_ROM").toPath()
        val gen5 = game.isGen5
        val tables5 = if (gen5) NdsArt.readGen5SaveTables(rom)!! else null
        val tables4 = if (gen5) null else NdsArt.readSaveTables(rom)!!
        val basePp: (Int) -> Int? = { m -> (tables5?.basePp(m) ?: tables4!!.basePp(m)).takeIf { it > 0 } }
        val ram = File(dir, "mainram.bin").readBytes()
        val before = ram.copyOf()
        val calls = object : GameCalls {
            override fun call(fn: Long, a0: Int, a1: Int, a2: Int, a3: Int) = 0L
            override fun read(addr: Long, len: Int) = ram.copyOfRange((addr - 0x02000000L).toInt(), (addr - 0x02000000L).toInt() + len)
            override fun write(addr: Long, bytes: ByteArray): Boolean { bytes.copyInto(ram, (addr - 0x02000000L).toInt()); return true }
        }
        val free = GameField.SCREEN or GameField.KNOWN
        fun records(): Triple<Long, Int, Int> {
            val cfg5 = gen5ConfigFor(game)
            if (cfg5 != null) {
                val img = gen5Image(calls::read, cfg5)
                return Triple(img + cfg5.partyOff + 8, u32le(calls.read(img + cfg5.partyOff + 4, 4), 0).toInt(), GEN5_MON_SIZE)
            }
            val cfg = gen4ConfigFor(game)!!
            val body = u32le(calls.read(cfg.saveDataPtr, 4), 0) + cfg.bodyOff
            return Triple(body + cfg.partyOff + 8, u32le(calls.read(body + cfg.partyOff + 4, 4), 0).toInt(), GEN4_MON_SIZE)
        }
        val (base, count, size) = records()
        // Several modes in one run, comma separated (tm:..,relearn:..,nick:..), each on the RAM the last left.
        for (mode in (System.getenv("DS_CENTER_MODE") ?: "check").split(",")) when {
            mode == "damage" -> for (s in 0 until count) {
                val o = DsCenter.open(calls.read(base + s * size, size), gen5) ?: error("slot $s doesn't open")
                if (o.isEgg) continue
                o.party[0] = if (gen5) 5 else 0x08; o.party[1] = 0; o.party[2] = 0; o.party[3] = 0
                o.party[6] = 1; o.party[7] = 0
                o.blocks[o.block('B') + 8] = 0
                calls.write(base + s * size, o.close())
            }
            mode == "heal" -> println("heal: " + DsCenter.heal(game, calls, free, basePp))
            mode.startsWith("moves:") -> {
                val (slot, from, to) = mode.removePrefix("moves:").split(":").map { it.toInt() }
                val mon = decodeGen4PartyMon(calls.read(base + slot * size, size), 0, if (gen5) 1000 else 600, size)!!
                println("moves: " + DsPartyOrder.reorderMoves(game, calls, free, slot, mon.personality, from, to))
            }
            mode.startsWith("swap:") -> {
                val (a, b) = mode.removePrefix("swap:").split(":").map { it.toInt() }
                fun pers(s: Int) = u32le(calls.read(base + s * size, 4), 0)
                println("swap: " + DsPartyOrder.swap(game, calls, free, a, b, pers(a), pers(b)))
            }
            mode.startsWith("tm:") -> {
                // tm:ITEM:MOVE:SLOT:INDEX (the move the machine teaches, its PP the cart's)
                val (item, move, slot, index) = mode.removePrefix("tm:").split(":").map { it.toInt() }
                val mon = decodeGen4PartyMon(calls.read(base + slot * size, size), 0, if (gen5) 1000 else 600, size)!!
                val hm = item in 420..427
                println("tm: " + DsTm.use(game, calls, free, item, move, basePp(move) ?: 0, hm, HM_MOVES,
                    slot, mon.personality, index))
            }
            mode.startsWith("relearn:") -> {
                // relearn:SLOT:MOVE:INDEX (INDEX -1 = into a free slot)
                val (slot, move, index) = mode.removePrefix("relearn:").split(":").map { it.toInt() }
                val mon = decodeGen4PartyMon(calls.read(base + slot * size, size), 0, if (gen5) 1000 else 600, size)!!
                println("relearn: " + DsCenter.relearn(game, calls, free, slot, mon.personality, move, index, basePp(move) ?: 0, HM_MOVES))
            }
            mode.startsWith("nick:") -> {
                // nick:SLOT:NAME:SPECIES_NAME
                val (slot, name, species) = mode.removePrefix("nick:").split(":")
                val mon = decodeGen4PartyMon(calls.read(base + slot.toInt() * size, size), 0, if (gen5) 1000 else 600, size)!!
                println("nick: " + DsCenter.nickname(game, calls, free, slot.toInt(), mon.personality, name, species))
            }
            mode.startsWith("forget:") -> {
                val (slot, index) = mode.removePrefix("forget:").split(":").map { it.toInt() }
                val mon = decodeGen4PartyMon(calls.read(base + slot * size, size), 0, if (gen5) 1000 else 600, size)!!
                println("forget: " + DsCenter.forget(game, calls, free, slot, mon.personality, index, mon.moves[index]))
            }
        }
        for (s in 0 until count) {
            val m = decodeGen4PartyMon(calls.read(base + s * size, size), 0, if (gen5) 1000 else 600, size)
            println("slot $s: " + (m?.let { "species ${it.species} \"${it.nickname}\" hp ${it.hp}/${it.maxHp} status ${it.status} moves ${it.moves.toList()} pp ${it.pp.toList()}" } ?: "doesn't decode"))
        }
        DsTm.tmPocket(game, calls::read)?.let { (at, slots) ->
            val raw = calls.read(at, slots * 4)
            println("tm pocket: " + (0 until slots).map { u16le(raw, it * 4) to u16le(raw, it * 4 + 2) }.filter { it.first != 0 })
        }
        File(dir, "pokes.txt").printWriter().use { out ->
            for (i in ram.indices step 4) {
                if ((0 until 4).any { ram[i + it] != before[i + it] }) out.println("poke32 0x%08X 0x%08X".format(0x02000000L + i, u32le(ram, i)))
            }
        }
    }
}
