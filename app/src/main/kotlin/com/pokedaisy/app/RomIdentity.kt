package com.pokedaisy.app

import com.pokedaisy.app.companion.data.RomIdentityReader
import com.pokedaisy.app.companion.data.TelemetrySampler
import java.io.File
import okio.source

/** Android's archive-aware file adapter; all header/fingerprint rules live in the common reader. */
object RomIdentity {
    private const val NDS_SEEN_MAX = 1024

    private data class FileKey(val path: String, val length: Long, val lastModified: Long)

    private val ndsSeen = object : LinkedHashMap<FileKey, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FileKey, Boolean>?): Boolean = size > NDS_SEEN_MAX
    }

    internal fun reader(rom: File) = RomIdentityReader(
        readAtSource = { at, count -> RomArchive.readAt(rom, at, count) },
        openSource = { RomArchive.open(rom).source() })

    fun gameCode(rom: File): String? = RomArchive.withHead512(rom) { h ->
        if (h.size >= 0xB0) asciiString(h, 0xAC, 4) else null
    }

    fun isGameBoy(rom: File): Boolean = RomArchive.withHead512(rom) { h -> isGameBoyHeader(h) } == true

    fun isGameBoyColor(rom: File): Boolean = RomArchive.withHead512(rom) { h -> isGameBoyColorHeader(h) } == true

    /** Kept by path, size and time ([ndsSeen]): every library card asks it (through [SavesLocation.saveFor]), and for a
     * zipped or 7z game each answer opened the archive, a 7z building its decoder too. */
    fun isNds(rom: File): Boolean {
        val key = FileKey(rom.absolutePath, rom.length(), rom.lastModified())
        synchronized(ndsSeen) { ndsSeen[key]?.let { return it } }
        val res = RomArchive.withHead512(rom) { h -> isNdsHeader(h) } == true
        synchronized(ndsSeen) { ndsSeen[key] = res }
        return res
    }

    fun ndsGameCode(rom: File): String? = RomArchive.withHead512(rom) { h ->
        if (h.size >= 0x10) asciiString(h, 0x0C, 4) else null
    }

    fun ndsRevision(rom: File): Int? = RomArchive.withHead512(rom) { h ->
        if (h.size > 0x1E) h[0x1E].toInt() and 0xFF else null
    }

    fun looksLikeRom(rom: File): Boolean = RomArchive.withHead512(rom) { h ->
        (h.size > 0xB2 && h[0xB2] == 0x96.toByte()) ||
            (TelemetrySampler.GAME_BOY_SUPPORT && isGameBoyHeader(h)) ||
            (TelemetrySampler.NDS_SUPPORT && isNdsHeader(h))
    } == true

    fun headerTitle(rom: File): String? = RomArchive.withHead512(rom) { h ->
        if (h.size < 0xAC) return@withHead512 null
        asciiString(h, 0xA0, 12).trimEnd('\u0000', ' ').takeIf { title -> title.all { c -> c in ' '..'~' } }
    }

    fun revision(rom: File): Int? = RomArchive.withHead512(rom) { h ->
        if (h.size > 0xBC) h[0xBC].toInt() and 0xFF else null
    }

    fun header(rom: File, nds: Boolean = false): Pair<String, Int>? = RomArchive.withHead512(rom) { h ->
        if (nds) {
            if (h.size <= 0x1E) return@withHead512 null
            asciiString(h, 0x0C, 4) to (h[0x1E].toInt() and 0xFF)
        } else {
            if (h.size <= 0xBC) return@withHead512 null
            asciiString(h, 0xAC, 4) to (h[0xBC].toInt() and 0xFF)
        }
    }

    fun sha1(rom: File) = reader(rom).sha1()
    fun md5(rom: File) = reader(rom).md5()
    fun raHash(rom: File) = reader(rom).raHash()
    fun raConsole(rom: File): Int = RomArchive.withHead512(rom) { h ->
        when {
            isNdsHeader(h) -> 18
            isGameBoyHeader(h) -> if (isGameBoyColorHeader(h)) 6 else 4
            else -> 5
        }
    } ?: 5

    fun ndsRaHash(rom: File) = reader(rom).ndsRaHash()
    fun ndsSecureAreaEncrypted(rom: File) = reader(rom).ndsSecureAreaEncrypted()
    fun ndsCutShort(rom: File) = reader(rom).ndsCutShort()

    private fun isGameBoyHeader(h: ByteArray): Boolean =
        h.size >= 0x108 &&
            h[0x104] == 0xCE.toByte() &&
            h[0x105] == 0xED.toByte() &&
            h[0x106] == 0x66.toByte() &&
            h[0x107] == 0x66.toByte()

    private fun isGameBoyColorHeader(h: ByteArray): Boolean =
        h.size > 0x143 && (h[0x143].toInt() and 0xFF) == 0xC0

    private fun isNdsHeader(h: ByteArray): Boolean =
        h.size >= 0x15E && h[0x15C] == 0x56.toByte() && h[0x15D] == 0xCF.toByte()

    private fun asciiString(b: ByteArray, off: Int, len: Int): String {
        val chars = CharArray(len)
        for (i in 0 until len) {
            val c = b[off + i].toInt() and 0xFF
            chars[i] = if (c < 0x80) c.toChar() else '\uFFFD'
        }
        return String(chars)
    }
}
