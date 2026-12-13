package com.pokedaisy.app

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * Where a Susanoo game's save states live and when one may be loaded (docs/specs/susanoo-backend.md). Native code writes and
 * reads the blob ([SusanooCore.stateSave] / [stateLoad], opaque, compressed, atomic); this holds the names, the publication of a
 * blob with its sidecar, and the rule that keeps a state from bringing older progress back over newer saves.
 *
 * A state is a pair, published under a generation and committed by ONE atomic step:
 *
 *     states/s-<key>/slot<N>.<gen>.state   the core's blob (opaque; compressed by the native writer)
 *     states/s-<key>/slot<N>.<gen>.txt     saves=<fingerprint>\nfile=<sha256 of the .state>\nslot=<N>\ngen=<gen>\n
 *     states/s-<key>/slot<N>.cur           "<gen>\n": the commit point, replaced by an atomic rename
 *
 * A save writes a NEW generation (the previous pair stays as it is), hashes the blob it just wrote, writes that generation's
 * sidecar, and only then renames the pointer. A crash or failure at any point before the rename leaves the pointer on the older,
 * complete pair; a sidecar that doesn't belong to the blob beside it (a crash between the two files of a pair, an edited file) is
 * refused because the sidecar names the blob's SHA-256. Nothing large is copied: the hash is streamed over the file the native
 * writer produced, and a new generation is a new file, not a copy of the old one.
 *
 * `<key>` is the game's identity ([SusanooSaves.key], the same one its save folder has), so two games never share states and a
 * retitled game keeps them.
 *
 * **Nothing calls this any more** (2026-12-13): a PC game's companion tab is its own SAVES ([SaveFiles], the game's save files),
 * and a state is a copy of the emulated memory taken and put back behind the game's save system. This stays as the core's
 * capability, with its tests, for a core that has a real serializer of its own.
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

    /** One generation's blob; null for a slot outside [SLOTS] or a generation that isn't a positive number. */
    fun stateFile(statesDir: File, slot: Int, generation: Int): File? =
        if (slot in SLOTS && generation > 0) File(statesDir, "slot$slot.$generation.state") else null

    /** A slot's thumbnail (`slot<N>.png`), beside the generations: what the STATES screen draws. */
    fun thumbFor(statesDir: File, slot: Int): File? = if (slot in SLOTS) File(statesDir, "slot$slot.png") else null

    /** That blob's sidecar, beside it. */
    fun sidecarFor(state: File): File = File(state.parentFile, state.nameWithoutExtension + ".txt")

    /** The game's commit point for [slot]: the generation number its `.state`/`.txt` pair is the current one. */
    fun pointerFor(statesDir: File, slot: Int): File? = if (slot in SLOTS) File(statesDir, "slot$slot.cur") else null

    /** A blob is only ever one of ours: `slot<N>.<gen>.state`, a slot in [SLOTS]. */
    fun isStateFile(f: File): Boolean = Regex("""slot[0-9]\.[1-9][0-9]*\.state""").matches(f.name)

    /** The generation a state file's name carries, or null when it isn't one of ours. */
    fun generationOf(f: File): Int? =
        Regex("""slot[0-9]\.([1-9][0-9]*)\.state""").matchEntire(f.name)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * The game's saves as they are now: the authoritative save files only ([SusanooGameSaves.gameFiles]: the game's own slots and
     * its own subfolders, the engine's `susanoo-libretro.json` and `susanoo-*` files and dot-files left out), each one's path,
     * size and bytes, in a stable order, as hex CRC32. Boot metadata changing between two starts therefore leaves the
     * fingerprint as it was: a resume isn't invalidated by the engine rewriting its own file.
     */
    fun fingerprint(saves: File): String {
        val crc = CRC32()
        SusanooGameSaves.gameFiles(saves).sortedBy { it.rel }.forEach { save ->
            crc.update(save.rel.toByteArray())
            crc.update(save.size.toString().toByteArray())
            save.file.inputStream().use { input ->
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

    /** A file's SHA-256, streamed (a state blob is never loaded into memory for this), as hex. */
    fun sha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val b = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(b)
                if (n <= 0) break
                digest.update(b, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** A sidecar's contents: which saves the state was taken with, and which blob it belongs to. */
    data class Sidecar(val saves: String, val file: String, val slot: Int, val generation: Int)

    /** The sidecar as it is written: plain lines, so it needs no JSON and reads the same everywhere. */
    fun sidecarText(slot: Int, generation: Int, savesFingerprint: String, blobSha256: String): String =
        "saves=$savesFingerprint\nfile=$blobSha256\nslot=$slot\ngen=$generation\n"

    /** A sidecar read back, or null when any of its lines is missing or isn't one of ours. */
    fun parseSidecar(text: String): Sidecar? {
        val v = text.lineSequence().mapNotNull { line ->
            val i = line.indexOf('=')
            if (i <= 0) null else line.substring(0, i) to line.substring(i + 1).trim()
        }.toMap()
        val saves = v["saves"]?.takeIf { it.isNotEmpty() } ?: return null
        val file = v["file"]?.takeIf { it.length == 64 } ?: return null
        val slot = v["slot"]?.toIntOrNull()?.takeIf { it in SLOTS } ?: return null
        val gen = v["gen"]?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Sidecar(saves, file, slot, gen)
    }

    /** A slot's current pair: the pointer's generation, with its blob and sidecar; null when nothing is committed there. */
    data class Slot(val slot: Int, val generation: Int, val state: File, val sidecar: File)

    /** The pair [slot]'s pointer commits to (no validity check: see [mayLoad]); null when the pointer or its pair is missing. */
    fun current(statesDir: File, slot: Int): Slot? {
        val pointer = pointerFor(statesDir, slot) ?: return null
        val gen = runCatching { pointer.readText().trim().toIntOrNull() }.getOrNull()?.takeIf { it > 0 } ?: return null
        val state = stateFile(statesDir, slot, gen)?.takeIf { it.isFile } ?: return null
        val sidecar = sidecarFor(state).takeIf { it.isFile } ?: return null
        return Slot(slot, gen, state, sidecar)
    }

    /**
     * The state file [slot] may be loaded now, or null: the pointer's pair must be complete, its sidecar must name the current
     * saves ([savesNow]) and the very blob beside it (its SHA-256). A sidecar left over an older blob, a blob edited or half
     * written, or newer in-game saves all answer null: nothing is loaded on a guess.
     */
    fun mayLoad(statesDir: File, slot: Int, savesNow: String): File? {
        val pair = current(statesDir, slot) ?: return null
        val text = runCatching { pair.sidecar.readText() }.getOrNull() ?: return null
        val sidecar = parseSidecar(text) ?: return null
        if (sidecar.slot != slot || sidecar.generation != pair.generation) return null
        if (sidecar.saves != savesNow) return null
        return pair.state.takeIf { sha256(it) == sidecar.file }
    }

    /** The next generation to publish in [statesDir]: one past any blob there (1 when there is none). */
    fun nextGeneration(statesDir: File): Int =
        (statesDir.listFiles().orEmpty().mapNotNull { generationOf(it) }.maxOrNull() ?: 0) + 1

    /** Remove the commit point first, then clean only this slot's files. Called between frames, like [publish]. */
    fun delete(statesDir: File, slot: Int): Boolean {
        val pointer = pointerFor(statesDir, slot) ?: return false
        if (pointer.exists() && !pointer.delete()) return false
        prune(statesDir, slot)
        runCatching { thumbFor(statesDir, slot)?.delete() }
        return true
    }

    private fun prune(statesDir: File, slot: Int, keep: Int? = null) {
        statesDir.listFiles().orEmpty()
            .filter { it.name.startsWith("slot$slot.") && generationOf(it)?.let { g -> g != keep } == true }
            .forEach { old ->
                runCatching { old.delete() }
                runCatching { sidecarFor(old).delete() }
            }
    }

    /**
     * Publishes [slot] as a new generation. [writeBlob] writes the core's blob to the path it is given (the native save, atomic
     * itself); then the blob is hashed, its sidecar written, and the pointer replaced in one atomic rename. False, and the
     * pointer left where it was, when any step fails: the generation's own files are removed, so the older complete pair is
     * still the slot's. Older generations are removed once the new one is committed.
     */
    fun publish(
        statesDir: File,
        slot: Int,
        savesNow: String,
        generation: Int,
        writeBlob: (File) -> Boolean,
    ): Boolean {
        val state = stateFile(statesDir, slot, generation) ?: return false
        val sidecar = sidecarFor(state)
        val pointer = pointerFor(statesDir, slot) ?: return false
        statesDir.mkdirs()
        val fail = {
            runCatching { state.delete() }
            runCatching { sidecar.delete() }
            false
        }
        if (!runCatching { writeBlob(state) }.getOrDefault(false) || !state.isFile) return fail()
        val hash = sha256(state) ?: return fail()
        val tmp = File(sidecar.path + ".tmp")
        if (!runCatching {
                tmp.writeText(sidecarText(slot, generation, savesNow, hash))
                tmp.renameTo(sidecar)
            }.getOrDefault(false) || !sidecar.isFile) {
            runCatching { tmp.delete() }
            return fail()
        }
        val ptmp = File(pointer.path + ".tmp")
        val wasPointer = runCatching { pointer.takeIf { it.isFile }?.readText() }.getOrNull()
        if (!runCatching {
                ptmp.writeText("$generation\n")
                ptmp.renameTo(pointer)
            }.getOrDefault(false) || current(statesDir, slot)?.generation != generation) {
            runCatching { ptmp.delete() }
            // the pointer stays where it was (or goes back to it, should the rename have landed and the pair not be there)
            runCatching {
                if (wasPointer != null) pointer.writeText(wasPointer) else pointer.delete()
            }
            return fail() // the older pair is untouched and still loads
        }
        // Only this slot's older generations are no longer reachable.
        prune(statesDir, slot, keep = generation)
        return true
    }
}
