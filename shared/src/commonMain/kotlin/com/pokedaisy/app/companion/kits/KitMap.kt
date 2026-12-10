package com.pokedaisy.app.companion.kits

/**
 * A kit's `[map]` (docs/plans/game-kits.md, since 1.7.2): the game's own region map, drawn from the player's ROM when the
 * game starts (KitRegionMaps), never carried. One kind of screen so far, `style = 'emerald'`: Emerald's / Ruby's
 * region_map.c (an 8bpp affine screen, a 64-wide tilemap, the palette's colours from [firstColour] on), which the hacks
 * edited in place keep with their own art (Light Platinum's Zhery and Lauren). The places' boxes are the first four bytes
 * of each `[names]` map section ({x, y, w, h}, gRegionMapEntries), on the cursor grid's place on screen ([gridX],
 * [gridY]); the cursor grid ([grid], [gridWidth] x [gridHeight] section ids, [gridNone] where nothing is) names the tile a
 * player taps. Every address must be in the ROM, every size small.
 */
data class KitMap(
    val tiles: Long,
    val tilesPacking: Packing,
    val tilesSize: Int,
    val tilemap: Long,
    val tilemapPacking: Packing,
    val tilemapSize: Int,
    val palette: Long,
    val paletteColours: Int,
    val firstColour: Int,
    val grid: Long,
    val gridWidth: Int,
    val gridHeight: Int,
    val gridX: Int,
    val gridY: Int,
    val gridNone: Int,
) {
    /** How a picture's bytes are stored in the ROM: the BIOS's LZ77, the expansion's smol, or as they are ([NONE] takes a size). */
    enum class Packing { LZ77, SMOL, NONE }

    companion object {
        /** The largest picture or tilemap a kit's map may unpack to. */
        const val MAX_BYTES = 0x10000
        private val KEYS = setOf("style", "tiles", "tilesPacking", "tilesSize", "tilemap", "tilemapPacking", "tilemapSize",
            "palette", "paletteColours", "firstColour", "grid", "gridWidth", "gridHeight", "gridX", "gridY", "gridNone")

        internal fun read(t: KitTomlTable, path: String): KitMap {
            fun fail(k: String, what: String): Nothing = throw KitError("Line ${t.lines[k] ?: t.line}: `$path.$k` $what")
            t.entries.keys.firstOrNull { it !in KEYS }?.let { fail(it, "isn't something [map] has") }
            if ((t.entries["style"] as? KitValue.Str)?.value != "emerald") fail("style", "is 'emerald' (the one kind of map a kit can draw)")
            fun num(k: String): Long? = when (val v = t.entries[k]) {
                null -> null
                is KitValue.Num -> v.value
                else -> fail(k, "should be a number")
            }
            fun rom(k: String): Long = (num(k) ?: fail(k, "is needed")).also { if (it !in 0x08000000L..0x09FFFFFFL) fail(k, "isn't in the ROM") }
            fun size(k: String, def: Int, range: IntRange): Int =
                num(k)?.also { if (it !in range.first.toLong()..range.last.toLong()) fail(k, "is $range") }?.toInt() ?: def
            fun packing(k: String): Packing = when (val v = t.entries[k]) {
                null -> Packing.LZ77
                is KitValue.Str -> Packing.entries.firstOrNull { it.name.equals(v.value, ignoreCase = true) }
                    ?: fail(k, "is 'lz77', 'smol' or 'none'")
                else -> fail(k, "is 'lz77', 'smol' or 'none'")
            }
            val m = KitMap(
                tiles = rom("tiles"), tilesPacking = packing("tilesPacking"), tilesSize = size("tilesSize", 0, 0..MAX_BYTES),
                tilemap = rom("tilemap"), tilemapPacking = packing("tilemapPacking"), tilemapSize = size("tilemapSize", 0, 0..MAX_BYTES),
                palette = rom("palette"), paletteColours = size("paletteColours", 48, 1..256), firstColour = size("firstColour", 112, 0..255),
                grid = rom("grid"), gridWidth = size("gridWidth", 28, 1..64), gridHeight = size("gridHeight", 15, 1..64),
                gridX = size("gridX", 1, 0..30), gridY = size("gridY", 2, 0..20), gridNone = size("gridNone", 0xFF, 0..255),
            )
            if (m.tilesPacking == Packing.NONE && m.tilesSize == 0) fail("tilesSize", "is needed with tilesPacking = 'none'")
            if (m.tilemapPacking == Packing.NONE && m.tilemapSize == 0) fail("tilemapSize", "is needed with tilemapPacking = 'none'")
            if (m.firstColour + m.paletteColours > 256) fail("paletteColours", "goes past colour 255")
            return m
        }
    }
}
