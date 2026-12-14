package com.pokedaisy.app.companion.data

import com.pokedaisy.app.companion.kits.KitMap
import com.pokedaisy.app.companion.kits.KitNames
import kotlin.concurrent.Volatile

/** A game kit's region map ([KitMap]): its picture's name under rom-art's `regionmap/` and its cursor grid. */
class KitRegionMap(val image: String, val layout: RegionLayout)

/**
 * A game kit's `[map]`, drawn from the running ROM when its game starts: the picture into rom-art (`regionmap/<image>.png`,
 * once per ROM and map), the cursor grid and the places' boxes read from the ROM. [current] is the running game's (set by the
 * Poller each sample); the MAP tab takes it before the game's kind's own map ([activeRegionMapImages], [activeRegionMap]).
 */
object KitRegionMaps {
    @Volatile var current: KitRegionMap? = null

    private fun bytes(c: MemoryReader, at: Long, len: Int): ByteArray {
        val out = ByteArray(len)
        var off = 0
        while (off < len) {
            val k = minOf(4096, len - off)
            c.readCoreMemory(at + off, k).copyInto(out, off)
            off += k
        }
        return out
    }

    /** A picture's bytes at [at], unpacked; null if they don't unpack to a size a map can have. */
    private fun blob(c: MemoryReader, at: Long, packing: KitMap.Packing, size: Int): ByteArray? = when (packing) {
        KitMap.Packing.NONE -> bytes(c, at, size)
        KitMap.Packing.LZ77 -> {
            val head = bytes(c, at, 4)
            val n = (head[1].toInt() and 0xFF) or ((head[2].toInt() and 0xFF) shl 8) or ((head[3].toInt() and 0xFF) shl 16)
            if (head[0].toInt() != 0x10 || n == 0 || n > KitMap.MAX_BYTES) null
            // At most 9 bytes for 8 out, plus the header: the whole stream is in there.
            else RomArt.lz77(bytes(c, at, 4 + n + n / 8 + 16), 0, n)
        }
        KitMap.Packing.SMOL -> runCatching { Smol.decompressAny(bytes(c, at, KitMap.MAX_BYTES)) }.getOrNull()
            ?.takeIf { it.size in 1..KitMap.MAX_BYTES }
    }

    /** [m]'s map for the ROM [c] reads, its picture written under [key] (the ROM's hash) unless it's there already. */
    fun build(c: MemoryReader, m: KitMap, key: String): KitRegionMap? {
        val image = "kit-$key-${(m.hashCode().toLong() and 0xFFFFFFFFL).toString(16)}"
        val grid = bytes(c, m.grid, m.gridWidth * m.gridHeight)
        val file = RomArt.dir() / "regionmap/$image.png"
        if (!file.isFile) {
            val tiles = blob(c, m.tiles, m.tilesPacking, m.tilesSize) ?: return null
            val tilemap = blob(c, m.tilemap, m.tilemapPacking, m.tilemapSize)?.takeIf { it.size >= 64 * 20 } ?: return null
            val pal = RomArt.palette(bytes(c, m.palette, m.paletteColours * 2))
            file.writeAtomically(RomArt.emeraldRegionMap(tiles, pal, tilemap, m.firstColour).png())
            RomArt.announce()
        }
        return KitRegionMap(image, RegionLayout(m.gridX, m.gridY, m.gridWidth, m.gridHeight, m.gridNone, listOf(grid)))
    }

    /**
     * The places' boxes on [m]'s map: each `[names]` map section's first four bytes ({x, y, w, h}) on the grid's place, by
     * section id, named from [names]; a place with no box (or one off the grid) is a name only (region -1).
     */
    fun boxes(c: MemoryReader, n: KitNames, m: KitMap, names: Map<Int, String>): Map<Int, MapSecInfo> {
        if (!n.hasMapSections) return emptyMap()
        val raw = bytes(c, n.mapSections, n.mapSectionCount * n.mapSectionStride)
        val out = HashMap<Int, MapSecInfo>()
        for (i in 0 until n.mapSectionCount) {
            val id = n.mapSectionFirst + i
            val name = names[id] ?: continue
            val o = i * n.mapSectionStride
            val x = raw[o].toInt() and 0xFF
            val y = raw[o + 1].toInt() and 0xFF
            val w = raw[o + 2].toInt() and 0xFF
            val h = raw[o + 3].toInt() and 0xFF
            out[id] = if ((x != 0 || y != 0) && w > 0 && h > 0 && x < m.gridWidth && y < m.gridHeight)
                MapSecInfo(name, 0, x + m.gridX, y + m.gridY, w, h) else MapSecInfo(name, -1, 0, 0, 0, 0)
        }
        return out
    }
}
