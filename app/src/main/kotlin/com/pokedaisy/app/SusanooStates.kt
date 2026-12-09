package com.pokedaisy.app

import android.content.Context
import java.io.File
import java.util.zip.CRC32

/**
 * Where a Susanoo game's save states live and when one may be loaded (docs/specs/susanoo-backend.md). Native code writes and
 * reads the blob ([SusanooCore.stateSave] / [stateLoad], opaque, compressed, atomic); this holds the file names and the rule that
 * keeps a state from bringing older progress back over newer saves.
 *
 * Layout, apart from the game's own saves and from the mkxp-z backend's `pc/states/`:
 *
 *     pc/susanoo/states/s-<key>/slot<N>.state   the blob (the core's, wrapped, never parsed here)
 *     pc/susanoo/states/s-<key>/slot<N>.txt     "saves=<fingerprint>\nslot=<N>\n": the game's saves when it was taken
 *
 * `<key>` is the game's identity ([SusanooSaves.key], the same one its save folder has), so two games never share states and a
 * retitled game keeps them. No UI offers any of this yet: nothing in the app calls [file] or [mayLoad].
 */
object SusanooStates {
    /** PokeDaisy's state slots (the companion's 0..9). */
    val SLOTS = 0..9

    /** `pc/susanoo/states`, under the app's storage next to the game's saves. */
    fun root(context: Context): File = root(SusanooBackend.root(context))

    /** The same, over the app's susanoo root: the form the tests and the native side's caller use. */
    fun root(susanooRoot: File): File = File(susanooRoot, "states")

    /** A game's own state folder: `states/s-<key>`, its identity the same as its save folder's. */
    fun dirFor(statesRoot: File, ini: File): File = File(statesRoot, SusanooSaves.key(ini))

    fun dirFor(context: Context, ini: File): File = dirFor(root(context), ini)

    /** The state of [slot] for the game whose Game.ini is [ini]; null for a slot outside [SLOTS]. */
    fun file(statesRoot: File, ini: File, slot: Int): File? =
        if (slot in SLOTS) File(dirFor(statesRoot, ini), "slot$slot.state") else null

    fun file(context: Context, ini: File, slot: Int): File? = file(root(context), ini, slot)

    /** That state's sidecar, beside it. */
    fun sidecarFor(state: File): File = File(state.parentFile, state.nameWithoutExtension + ".txt")

    /** A state is only ever one of ours: `slot<N>.state` for a slot in [SLOTS]. */
    fun isStateFile(f: File): Boolean = Regex("""slot[0-9]\.state""").matches(f.name)

    /**
     * The game's saves as they are now: every file's path, size and bytes, in a stable order, as hex CRC32 (the mkxp-z backend's
     * rule, over [SusanooSaves.savesOf]'s folder). Two folders with the same saves give the same fingerprint.
     */
    fun fingerprint(saves: File): String {
        val crc = CRC32()
        saves.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(saves).invariantSeparatorsPath }.forEach { f ->
            crc.update(f.relativeTo(saves).invariantSeparatorsPath.toByteArray())
            crc.update(f.length().toString().toByteArray())
            f.inputStream().use { input ->
                val b = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(b)
                    if (n <= 0) break
                    crc.update(b, 0, n)
                }
            }
        }
        return "%08x".format(crc.value)
    }

    /** A state's sidecar as it is written: plain lines, so it needs no JSON and reads the same everywhere. */
    fun sidecarText(slot: Int, savesFingerprint: String): String = "saves=$savesFingerprint\nslot=$slot\n"

    /** The fingerprint a sidecar text carries, or null when it isn't one of ours. */
    fun sidecarFingerprint(text: String): String? =
        text.lineSequence().firstOrNull { it.startsWith("saves=") }?.removePrefix("saves=")?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Whether the state at [state] may be loaded now. It must exist and be one of ours, have a sidecar of ours, and that
     * sidecar's saves fingerprint must equal [savesNow]: a state taken before newer in-game saves would bring older progress
     * back, and a save made from it would write that progress over them. A missing or unreadable sidecar is a no.
     */
    fun mayLoad(state: File, savesNow: String): Boolean {
        if (!state.isFile || !isStateFile(state)) return false
        val text = runCatching { sidecarFor(state).readText() }.getOrNull() ?: return false
        return sidecarFingerprint(text) == savesNow
    }

    /** Writes a state's sidecar after the state itself is in place (native code wrote it atomically); false if it can't. */
    fun writeSidecar(state: File, slot: Int, savesFingerprint: String): Boolean = runCatching {
        val tmp = File(sidecarFor(state).path + ".tmp")
        tmp.writeText(sidecarText(slot, savesFingerprint))
        tmp.renameTo(sidecarFor(state))
    }.getOrDefault(false)
}
