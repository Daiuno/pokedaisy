package com.pokedaisy.app

import java.io.File
import java.util.zip.CRC32

/**
 * Save states on the Susanoo backend (docs/specs/susanoo-backend.md): `pc/susanoo/states/<identity>.state`, the core's
 * `retro_serialize` bytes, with the save folder's fingerprint beside them. Offered only where the core has states
 * (`retro_serialize_size` > 0, [supported]); a state is loaded only while the saves are still the ones it was made from, so a
 * resumed state can't bring older progress over a newer in-game save.
 *
 * Pure (paths, CRC, decisions): the core calls are the activity's, so this is tested without a device.
 */
object SusanooStates {
    /** The state file [identity]'s game keeps, in [dir]. */
    fun fileFor(dir: File, identity: String): File = File(dir, "$identity.state")

    /** The fingerprint that belongs to [state]. */
    fun sidecarFor(state: File): File = File(state.path + ".fingerprint")

    /** A core with states: `retro_serialize_size` is positive. */
    fun supported(size: Long): Boolean = size > 0

    /** The save folder [saves] as it is now: every file's path, length and bytes. */
    fun fingerprint(saves: File): String {
        val crc = CRC32()
        if (saves.isDirectory) {
            saves.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(saves).path }.forEach { f ->
                crc.update(f.relativeTo(saves).path.toByteArray())
                crc.update(f.length().toString().toByteArray())
                f.inputStream().use { input ->
                    val b = ByteArray(65536)
                    while (true) {
                        val n = input.read(b)
                        if (n <= 0) break
                        crc.update(b, 0, n)
                    }
                }
            }
        }
        return "%08x".format(crc.value)
    }

    /**
     * Whether [state] may be loaded now: the core has states, the file is there, and the fingerprint recorded with it ([made])
     * is the saves' current one ([now]). Null [made] (a state written by an older build) is not loaded.
     */
    fun mayLoad(size: Long, state: File, made: String?, now: String): Boolean =
        supported(size) && state.isFile && made != null && made == now
}
