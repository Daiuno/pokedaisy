package com.pokedaisy.app

import com.pokedaisy.app.companion.SaveFiles
import java.io.File

/**
 * The SAVES tab's rows and its save-file verdict, on plain folders (docs/specs/susanoo-backend.md, "SAVES"): which of the
 * game's own files the list shows, which file a SAVE actually wrote, and where a LOAD's `id` points.
 *
 * A save's verdict is the file's, not the game's answer: Essentials' `Game.save` can return something other than `true`
 * while writing the save, and a save can outlive the core's ten-second request expiry. Only a save file that really changed
 * counts as saved ([written]); nothing is ever decided from the game's word alone.
 *
 * The extensions are RGSS's own Marshal dumps: `.rxdata` (XP, and Essentials), `.rvdata` (VX), `.rvdata2` (VX Ace). Anything
 * else in the save folder is the game's or the engine's business, not a slot - Infinite Fusion copies `keybindings.mkxp1`
 * into the folder its save lives in.
 *
 * Pure: no Android, no core, so the rules are tested on temporary folders.
 */
object SusanooSaveList {
    /** The prefix a host backup's row id carries: `backup:<stamp>`. */
    const val BACKUP_PREFIX = "backup:"

    /**
     * One save file as the list sees it: its name in the save folder, its write time and its size, and ([crc], from
     * [snapshot] only) a CRC32 of its bytes, so a save that rewrites the same number of bytes within the file system's
     * timestamp resolution is still seen as written. -1 = not hashed (a list read never hashes a file).
     */
    data class Entry(val rel: String, val modified: Long, val size: Long, val crc: Long = -1L)

    /** The game's save slots under [saves], by the extensions above (never a subfolder's file). */
    fun entries(saves: File): List<Entry> = SusanooGameSaves.saveSlots(saves).map { Entry(it.rel, it.modified, it.size) }

    /**
     * What the folder holds, read before a save and compared with after it: each save file's name, write time, size and a
     * CRC32 of its bytes (a handful of files, a few hundred KB each, read on the IO thread).
     */
    fun snapshot(saves: File): Map<String, Entry> = entries(saves).associate { e -> e.rel to e.copy(crc = crcOf(e.rel, saves)) }

    private fun crcOf(rel: String, saves: File): Long = runCatching {
        val crc = java.util.zip.CRC32()
        File(saves, rel).inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                crc.update(buf, 0, n)
            }
        }
        crc.value
    }.getOrDefault(-1L)

    /**
     * The save file the game wrote between [before] and [after]: one that is new or changed (its write time, size or bytes).
     * A file that was already there and isn't one of the game's own backups wins (the slot the player was playing), then a
     * new one, then a backup, each newest first. Null when nothing changed at all.
     */
    fun changed(before: Map<String, Entry>, after: Map<String, Entry>): Entry? {
        val moved = after.values.filter { now ->
            val was = before[now.rel]
            was == null || was.modified != now.modified || was.size != now.size || was.crc >= 0 && was.crc != now.crc
        }
        if (moved.isEmpty()) return null
        val slots = moved.filter { !ownBackup(it.rel) }
        return slots.filter { before.containsKey(it.rel) }.maxByOrNull { it.modified }
            ?: slots.maxByOrNull { it.modified }
            ?: moved.maxByOrNull { it.modified }
    }

    /** Reads [saves] again and names the save file the game wrote since [before], or null (see [changed]). */
    fun written(saves: File, before: Map<String, Entry>): String? = changed(before, snapshot(saves))?.rel

    /** The game's own backup of a slot, by the name its engine gives it (Essentials writes `Backup000.rxdata`). */
    fun ownBackup(rel: String): Boolean = rel.substringAfterLast('/').startsWith("Backup")

    /**
     * The rows the SAVES tab lists, in the order it groups them: the game's own files, then its own backups, then the host's
     * backups, each newest first. [gameFileHint] is the file the game's engine names (the snapshot's `save.file`), tagged as
     * the current one until this session saves; [sessionFile] is the file this session's own save wrote.
     */
    fun rows(saves: File, backups: File, gameFileHint: String?, sessionFile: String?): List<SaveFiles.Row> {
        val slots = entries(saves)
        fun current(rel: String) = rel == sessionFile || (sessionFile == null && rel == gameFileHint)
        fun row(e: Entry, kind: SaveFiles.Row.Kind) = SaveFiles.Row(
            id = e.rel, name = e.rel, savedAtMillis = e.modified, sizeBytes = e.size, kind = kind, current = current(e.rel),
        )
        val own = slots.filter { ownBackup(it.rel) }.map { row(it, SaveFiles.Row.Kind.OWN_BACKUP) }
        val games = slots.filter { !ownBackup(it.rel) }.map { row(it, SaveFiles.Row.Kind.GAME) }
        // A backup that held only the engine's files has no game save to restore: it isn't offered.
        val kept = SusanooGameSaves.backups(backups).filter { it.files.isNotEmpty() }.map { b ->
            SaveFiles.Row(
                id = BACKUP_PREFIX + b.stamp,
                name = SusanooSavesHost.backupLabel(b.stamp, b.files.size),
                savedAtMillis = b.modified,
                sizeBytes = b.files.sumOf { it.size },
                kind = SaveFiles.Row.Kind.HOST_BACKUP,
                files = b.files.size,
            )
        }
        return games + own + kept
    }

    /**
     * Where a row's [id] points: one of the game's save files in [saves], or (with [BACKUP_PREFIX]) one of the host's backup
     * folders. Null for anything else - a name outside either folder, a link, a subfolder or a file that isn't there.
     */
    fun source(saves: File, backups: File, id: String): File? {
        if (id.startsWith(BACKUP_PREFIX)) {
            val stamp = id.removePrefix(BACKUP_PREFIX)
            if (stamp.isEmpty() || stamp.startsWith(".") || stamp.contains('/') || stamp.contains('\\')) return null
            return File(backups, stamp).takeIf { it.isDirectory }
        }
        if (id.contains('/') || id.contains('\\') || !SusanooGameSaves.isSaveSlot(id)) return null
        return File(saves, id).takeIf { it.isFile }
    }
}
