package com.pokedaisy.app

/**
 * The Susanoo PC backend's companion channel, on the Kotlin side (docs/specs/susanoo-backend.md, "The companion channel").
 * The core's game preload hands the snapshot over with its header; the companion reads it through [SusanooCore] and
 * sends its picks back as typed values. Everything here is plain Kotlin, so it is tested without a device: the native
 * calls sit behind [SusanooChannelCalls].
 *
 * The rule the picks follow: a pick names the snapshot the panel was SHOWN (its token, battle, battler and menu), read
 * with its JSON in one call, never the newest one read since. [SusanooPanel] keeps that pairing.
 */
object SusanooChannel {
    /** The protocol the Kotlin side speaks; the core reports its own with companionProtocol(). */
    const val PROTOCOL = 1

    /** The largest snapshot JSON kept, as the core bounds it. */
    const val MAX_JSON = 256 * 1024

    // read statuses (SUSANOO_READ_*)
    const val READ_COPIED = 0
    const val READ_UNCHANGED = 1
    const val READ_TOO_SMALL = 2
    const val READ_NONE = -1
    const val READ_NO_COMPANION = -50

    // menus (SUSANOO_MENU_*): the menu the panel was shown; 0 between menus
    const val MENU_NONE = 0
    const val MENU_COMMAND = 1
    const val MENU_FIGHT = 2
    const val MENU_PARTY = 3
    const val MENU_BAG = 4

    // pick kinds (SUSANOO_PICK_*)
    const val PICK_ACTION = 0
    const val PICK_FIGHT = 1
    const val PICK_SWITCH = 2
    const val PICK_BACK = 3

    // engine data directory statuses (SUSANOO_DATA_DIR_*)
    const val DATA_DIR_NOT_REQUESTED = 0
    const val DATA_DIR_HANDED = 1
    const val DATA_DIR_NO_SETTER = 2
    const val DATA_DIR_BAD_VERSION = 3
    const val DATA_DIR_PATH_TOO_LONG = 4

    /** The host's own code for "this core has no such feature yet" (field actions before the channel has the pick kind). */
    const val NOT_SUPPORTED_BY_CORE = -51

    // preload hand-over statuses (SUSANOO_PRELOAD_*)
    const val PRELOAD_NOT_REQUESTED = 0
    const val PRELOAD_HANDED = 1
    const val PRELOAD_NO_SETTER = 2
    const val PRELOAD_BAD_VERSION = 3
    const val PRELOAD_PATH_TOO_LONG = 4

    // submit results (SUSANOO_SUBMIT_ACCEPTED, SUSANOO_REFUSED_*): the ones the app's own logic names
    const val SUBMIT_ACCEPTED = 0
    const val REFUSED_NO_SNAPSHOT = -20
    const val REFUSED_STALE = -21
    const val REFUSED_NO_BATTLE = -22
    const val REFUSED_BATTLE_CHANGED = -23
    const val REFUSED_MENU_CHANGED = -24
    const val REFUSED_WRONG_MENU = -25
    const val REFUSED_BAD_INDEX = -26
    const val REFUSED_PROTOCOL = -27
    const val REFUSED_INCARNATION = -31
    const val REFUSED_BATTLER_CHANGED = -32
}

/** A read's header: what the JSON was read with, from the same call. */
data class SusanooHeader(
    val seq: Long,
    val token: Long,
    val battleId: Long,
    val battler: Int,
    val hasBattle: Boolean,
    val menu: Int,
    val len: Int,
)

/** The context a pick names: the snapshot's own token, battle, battler and menu. */
data class PickContext(val seq: Long, val token: Long, val battleId: Long, val battler: Int, val menu: Int) {
    companion object {
        /** The context of a battle menu on screen. Null without a battle, or between menus (menu 0): there's nothing to answer. */
        fun of(h: SusanooHeader): PickContext? =
            if (h.hasBattle && h.menu != SusanooChannel.MENU_NONE) PickContext(h.seq, h.token, h.battleId, h.battler, h.menu) else null
    }
}

/** A typed pick as the core takes it. */
data class SusanooPick(
    val kind: Int,
    val index: Int,
    val battler: Int,
    val menu: Int,
    val battleId: Long,
    val token: Long,
) {
    companion object {
        /** The pick for [kind] and [index] made on the snapshot [ctx] the panel showed. */
        fun of(kind: Int, index: Int, ctx: PickContext): SusanooPick =
            SusanooPick(kind, index, ctx.battler, ctx.menu, ctx.battleId, ctx.token)
    }
}

/** One read's outcome. */
sealed class SusanooRead {
    /** A new snapshot: its header and its JSON (text). */
    class Snapshot(val header: SusanooHeader, val json: String) : SusanooRead()

    /** Nothing newer than the last sequence. */
    object Unchanged : SusanooRead()

    /** The buffer was too small: the size needed. */
    class NeedSize(val size: Int) : SusanooRead()

    /** The game has published nothing yet, or the core has no channel, or a call failed (the status). */
    class Failed(val status: Int) : SusanooRead()
}

/** The native calls the companion needs, behind an interface so the pure logic runs without the core. */
interface SusanooChannelCalls {
    fun protocol(): Int
    /** The read's raw result (see [SusanooCore.companionRead]); null when the array couldn't be made. */
    fun read(afterSeq: Long, buf: ByteArray): LongArray?
    fun submit(pick: SusanooPick): Int

    /** The app's calls into the core (SusanooCore). */
    object Native : SusanooChannelCalls {
        override fun protocol() = SusanooCore.companionProtocol()
        override fun read(afterSeq: Long, buf: ByteArray): LongArray? = SusanooCore.companionRead(afterSeq, buf)
        override fun submit(pick: SusanooPick): Int =
            SusanooCore.companionSubmit(pick.kind, pick.index, pick.battler, pick.menu, pick.battleId, pick.token)
    }
}

/** Decodes a read's raw result ([SusanooChannelCalls.read]): [raw] = { status, seq, token, battleId, battler, hasBattle, menu, len }. */
fun decodeRead(raw: LongArray?, buf: ByteArray, bufUsed: Int): SusanooRead {
    if (raw == null || raw.size < 8) return SusanooRead.Failed(SusanooChannel.READ_NO_COMPANION)
    return when (val status = raw[0].toInt()) {
        SusanooChannel.READ_COPIED -> {
            val len = raw[7].toInt()
            if (len < 0 || len > minOf(bufUsed, buf.size)) return SusanooRead.Failed(status)
            val h = SusanooHeader(
                seq = raw[1], token = raw[2], battleId = raw[3], battler = raw[4].toInt(),
                hasBattle = raw[5] != 0L, menu = raw[6].toInt(), len = len,
            )
            SusanooRead.Snapshot(h, String(buf, 0, len, Charsets.UTF_8))
        }
        SusanooChannel.READ_UNCHANGED -> SusanooRead.Unchanged
        SusanooChannel.READ_TOO_SMALL -> SusanooRead.NeedSize(raw[7].toInt())
        else -> SusanooRead.Failed(status)
    }
}

/**
 * Polls the channel: one read per call, newer than the last sequence it kept. A too-small buffer is grown once to the
 * size the core asked for (within [SusanooChannel.MAX_JSON]) and read again. Not thread-safe: one poller.
 */
class SusanooFeed(private val calls: SusanooChannelCalls) {
    private var lastSeq = 0L
    private var buf = ByteArray(16 * 1024)

    /** The channel's protocol, checked before the first read: the feed does nothing unless it's [SusanooChannel.PROTOCOL]. */
    fun usable(): Boolean = calls.protocol() == SusanooChannel.PROTOCOL

    /** The next snapshot newer than the last one kept, or null (unchanged, not yet published, or a failed read). */
    fun poll(): SusanooRead.Snapshot? {
        var r = decodeRead(calls.read(lastSeq, buf), buf, buf.size)
        if (r is SusanooRead.NeedSize) {
            val need = r.size
            if (need <= 0 || need > SusanooChannel.MAX_JSON) return null
            buf = ByteArray(need)
            r = decodeRead(calls.read(lastSeq, buf), buf, buf.size)
        }
        if (r !is SusanooRead.Snapshot) return null
        lastSeq = r.header.seq
        return r
    }

    /** Forget the last sequence (a new game). */
    fun reset() {
        lastSeq = 0L
    }
}

/**
 * The panel as it is shown: the context of the snapshot the companion's screen presents. Set on the UI thread together
 * with the screen's snapshot ([show]); the battle input reads it when a button is pressed, so a pick always names the
 * snapshot the player was looking at. Null when no battle panel is up.
 */
class SusanooPanel {
    @Volatile
    var context: PickContext? = null
        private set

    /** Told of every presented snapshot, after [context] is set (the battle input delivers a move waiting for a fight menu). */
    @Volatile var onPresented: ((SusanooHeader) -> Unit)? = null

    fun show(header: SusanooHeader) {
        context = PickContext.of(header)
        onPresented?.invoke(header)
    }

    fun clear() {
        context = null
    }
}

/**
 * The app's copy of the PokeDaisy companion preload: built from assets/pc_preload (the file linux/pc_games ships, with the
 * channel patch), staged into the app's private storage, and handed to the core before the game loads ([SusanooCore.open]).
 * The app never names a game's file to the core, and never evaluates a script itself.
 */
object SusanooPreload {
    const val ASSET = "pc_preload/pokedaisy_companion.rb"
    /** The staged file's name, in [stagingDir]. */
    const val FILE_NAME = "pokedaisy_companion.rb"
    /** The most a staged preload may be (the core's own bound is 1 MiB; a script is a few kilobytes). */
    const val MAX_BYTES = SusanooChannel.MAX_JSON

    /** The app-private folder the copy lives in: never a game's folder, never shared storage. */
    fun stagingDir(context: android.content.Context): java.io.File = java.io.File(context.filesDir, "susanoo/preload")

    /** The preload's text from the app's assets, or null if it isn't there. */
    fun source(context: android.content.Context): String? =
        runCatching { context.assets.open(ASSET).use { String(it.readBytes(), Charsets.UTF_8) } }.getOrNull()

    /** Assets to the staged copy, atomically; the file's path, or null if the copy can't be staged (see [stageText]). */
    fun stage(context: android.content.Context, loadFile: String? = null, loadNewest: Boolean = false): java.io.File? =
        source(context)?.let { stageText(stagingDir(context), it + launchDirective(loadFile, loadNewest)) }

    /** Encode a basename as bytes, not as executable Ruby or a path. No directive for an ordinary title launch. */
    fun launchDirective(loadFile: String?, loadNewest: Boolean): String {
        val value = when {
            loadFile != null -> {
                if (loadFile.isBlank() || loadFile.any { it == '/' || it == '\\' || it == '\u0000' }) return ""
                val bytes = loadFile.toByteArray(Charsets.UTF_8)
                if (bytes.size > 255) return ""
                val hex = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
                """["$hex"].pack("H*").force_encoding("UTF-8")"""
            }
            loadNewest -> "true"
            else -> return ""
        }
        return "\nPokeDaisyCompanion.startup_load = $value\n"
    }

    /** The file the preload reads EXPAND's aspect from as the game starts (the engine's data root is mounted at /data). */
    const val WIDE_FILE = "pokedaisy-wide.txt"

    /**
     * EXPAND from the first frame: the screen's aspect written where the preload reads it as it loads ([WIDE_FILE] in the
     * engine's data root), or the file removed when EXPAND is off. The preload's own text doesn't change, so a state's
     * identity (which covers the preload) is the same with EXPAND on or off.
     */
    fun writeWideAspect(dataDir: java.io.File, aspect: Float?) {
        val f = java.io.File(dataDir, WIDE_FILE)
        runCatching {
            if (aspect == null || aspect <= 4f / 3f + 0.01f) f.delete()
            else f.writeText("%.3f".format(java.util.Locale.ROOT, aspect))
        }
    }

    /**
     * Writes [text] as dir/[FILE_NAME]: into a temporary file first, then moved over the old copy in one step, so the core never
     * reads a half-written script. Refused (null, nothing written, the old copy kept) when it's empty, over [MAX_BYTES], or not a
     * channel preload ([speaksChannel]). Only [dir] is written.
     */
    fun stageText(dir: java.io.File, text: String): java.io.File? {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > MAX_BYTES || !speaksChannel(text)) return null
        return try {
            dir.mkdirs()
            val tmp = java.io.File(dir, "$FILE_NAME.tmp")
            tmp.outputStream().use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            val dst = java.io.File(dir, FILE_NAME)
            java.nio.file.Files.move(
                tmp.toPath(), dst.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
            dst
        } catch (e: java.io.IOException) {
            null
        }
    }

    /** The preload defines the channel side for [SusanooChannel.PROTOCOL] (its CHANNEL_PROTOCOL constant). */
    fun speaksChannel(text: String): Boolean =
        Regex("""(?m)^\s*CHANNEL_PROTOCOL\s*=\s*${SusanooChannel.PROTOCOL}\b""").containsMatchIn(text)

    /** What keeps the companion from running in a game (null when it does): the status of the hand-over, the staged copy, and the channel. */
    enum class Gap { NO_PRELOAD, NO_SETTER, NO_CHANNEL }

    /**
     * The gap for one game: [status] is [SusanooCore.preloadStatus], [staged] whether a copy was handed, [protocol] the core's channel
     * ([SusanooCore.companionProtocol]) once it's loaded. Null when the companion can run.
     */
    fun gap(status: Int, staged: Boolean, protocol: Int): Gap? = when {
        !staged -> Gap.NO_PRELOAD
        status == SusanooChannel.PRELOAD_HANDED && protocol == SusanooChannel.PROTOCOL -> null
        status == SusanooChannel.PRELOAD_HANDED -> Gap.NO_CHANNEL
        else -> Gap.NO_SETTER
    }
}
