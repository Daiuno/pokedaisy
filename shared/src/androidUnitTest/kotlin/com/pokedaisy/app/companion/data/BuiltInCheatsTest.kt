package com.pokedaisy.app.companion.data

import com.pokedaisy.app.companion.data.BuiltInCheats.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

/** CHEATS > BUILT IN over a fake memory laid out as retail FireRed rev 1's config says. */
class BuiltInCheatsTest {
    private val cfg = NATIVE_FIRERED_REV1
    private val mem = HashMap<Long, Byte>()
    private fun read(a: Long, n: Int) = ByteArray(n) { mem[a + it] ?: 0 }
    private fun write(a: Long, b: ByteArray): Boolean { b.forEachIndexed { i, v -> mem[a + i] = v }; return true }
    private fun u16(a: Long) = (read(a, 2)[0].toInt() and 0xFF) or ((read(a, 2)[1].toInt() and 0xFF) shl 8)
    private fun u32(a: Long) = read(a, 4).let { b -> (0 until 4).sumOf { (b[it].toLong() and 0xFF) shl (8 * it) } }
    private fun put16(a: Long, v: Int) = write(a, byteArrayOf(v.toByte(), (v shr 8).toByte()))
    private fun put32(a: Long, v: Long) = write(a, ByteArray(4) { (v shr (8 * it)).toByte() })

    @Test
    fun `HP back to full, PP kept for the Pokémon that came out, money at the most`() {
        val l = cfg.battleMonLayout
        val mon = cfg.battleMons
        put16(mon + l.species, 4)                 // CHARMANDER
        put16(mon + l.moves, 10)                  // SCRATCH
        write(mon + l.pp, byteArrayOf(35, 25, 0, 0))
        put16(mon + l.maxHp, 39); put16(mon + l.hp, 39)
        val s = BuiltInCheats.Session()
        val all = Kind.entries.toSet()
        fun step(battle: Boolean = true) = s.step(cfg, all, battle, ::read, ::write)
        step()
        put16(mon + l.hp, 12); write(mon + l.pp, byteArrayOf(34, 25, 0, 0))
        step()
        assertEquals(39, u16(mon + l.hp))
        assertEquals(35, read(mon + l.pp, 1)[0].toInt())
        // Another Pokémon switched in: its own PP is what's kept, never the last one's.
        put16(mon + l.species, 7); write(mon + l.pp, byteArrayOf(10, 0, 0, 0))
        step()
        assertEquals(10, read(mon + l.pp, 1)[0].toInt())
        // A fainted one is left at 0.
        put16(mon + l.hp, 0); step()
        assertEquals(0, u16(mon + l.hp))
        // MAX MONEY: SaveBlock1 / 2 behind their pointers, the money XORed with the key.
        put32(cfg.saveBlock1Ptr, 0x0202552CL); put32(cfg.saveBlock2Ptr, 0x02024588L)
        put32(0x02024588L + cfg.encryptionKeyOff, 0x12345678L)
        step(battle = false)
        assertEquals(cfg.maxMoney, u32(0x0202552CL + cfg.moneyOff) xor 0x12345678L)
        assertEquals(listOf(Kind.INFINITE_HP, Kind.INFINITE_PP, Kind.MAX_MONEY), BuiltInCheats.supported(cfg))
    }
}

/** CHEATS > BUILT IN on a Gen 5 DS game: a fake memory laid out as Black 2's battle and save image say. */
class BuiltInCheatsGen5Test {
    private val cfg = GEN5_BLACK2
    private val b = cfg.battle!!
    private val mem = HashMap<Long, Byte>()
    private fun read(a: Long, n: Int) = ByteArray(n) { mem[a + it] ?: 0 }
    private fun write(a: Long, v: ByteArray): Boolean { v.forEachIndexed { i, x -> mem[a + i] = x }; return true }
    private fun u16(a: Long) = (read(a, 2)[0].toInt() and 0xFF) or ((read(a, 2)[1].toInt() and 0xFF) shl 8)
    private fun u32(a: Long) = read(a, 4).let { x -> (0 until 4).sumOf { (x[it].toLong() and 0xFF) shl (8 * it) } }
    private fun put16(a: Long, v: Int) = write(a, byteArrayOf(v.toByte(), (v shr 8).toByte()))
    private fun put32(a: Long, v: Long) = write(a, ByteArray(4) { (v shr (8 * it)).toByte() })

    // As in a headless Black 2 battle (2026-12-13): GameSystem -> proc system -> the battle's proc -> its main module.
    private val gs = 0x0223B280L; private val ps = 0x0223B2E4L; private val proc = 0x02246B28L
    private val main = 0x022572A0L; private val param = 0x02250000L
    private val copyA = 0x0225B1E4L; private val copyB = 0x0225C0E0L

    private fun battle(on: Boolean) {
        put32(b.gameSystemPtr, if (on) gs else 0)
        put32(gs + b.offProcSys, ps); put32(ps + b.offCurrentProc, proc)
        put32(proc + b.offProcOverlay, b.battleOverlay.toLong())
        put32(proc + b.offProcParam, param); put32(proc + b.offProcWork, main)
        put32(param + b.offRule, 0)
        put32(main + b.offParties, copyA); put32(main + b.offParties2 + 4, copyB)   // the second copy in another place
        for (c in longArrayOf(copyA, copyB)) {
            put16(c + 0x0C, 500); put16(c + 0x0E, 356); put16(c + 0x10, 356); mem[c + GEN5_POKE_ID] = 0
            put16(c + 0x104, 394); mem[c + 0x106] = 15
        }
    }

    @Test
    fun `both battle copies back to full HP and their PP, money held at the most`() {
        val s = BuiltInCheats.Session()
        val all = Kind.entries.toSet()
        fun step() = s.stepGen5(cfg, all, ::read, ::write)
        battle(true)
        step()
        for (c in longArrayOf(copyA, copyB)) { put16(c + 0x10, 300); mem[c + 0x106] = 14 }
        step()
        for (c in longArrayOf(copyA, copyB)) {
            assertEquals(356, u16(c + 0x10))
            assertEquals(15, read(c + 0x106, 1)[0].toInt())
        }
        // Fainted stays fainted.
        put16(copyA + 0x10, 0); step()
        assertEquals(0, u16(copyA + 0x10))
        // Out of the battle nothing of it is touched; money: the save image's u32 at 9,999,999.
        battle(false)
        put16(copyA + 0x10, 100)
        val sc = 0x02200000L; val bs = 0x02200100L; val img = 0x02210000L
        put32(cfg.saveControlPtr, sc); put32(sc + cfg.offBackupSystem, bs); put32(bs + cfg.offImage, img)
        put32(img + cfg.moneyOff, 1234)
        step()
        assertEquals(100, u16(copyA + 0x10))
        assertEquals(9_999_999L, u32(img + cfg.moneyOff))
        assertEquals(0, step())
        assertEquals(Kind.entries.toList(), BuiltInCheats.supportedDs("IREO", 0, hackHeader = false))
        assertEquals(emptyList<Kind>(), BuiltInCheats.supportedDs("IREO", 0, hackHeader = true))
        assertEquals(emptyList<Kind>(), BuiltInCheats.supportedDs("CPUE", 1, hackHeader = false))
    }
}
