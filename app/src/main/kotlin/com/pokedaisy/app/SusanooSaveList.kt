package com.pokedaisy.app

import com.pokedaisy.app.companion.SaveFiles
import java.io.File

/**
 * The SAVES tab's rows and its save-file verdict, on plain folders (docs/specs/susanoo-backend.md, "SAVES"): which of the
 * game's own files the list shows, which file a SAVE actually wrote, and how a row's LOAD can honestly work.
 *
 * A save's verdict is the file's, not the game's answer: Essentials' `Game.save` can return something other than `true`
 * while writing the save, and a save can outlive the core's ten-second request expiry. Only a save file that really changed
 * counts as saved ([written]); nothing is ever decided from the game's word alone.
 *
 * A LOAD is the game's own when the game names the file as one of its save slots ([Loadable.slots], loaded through its own
 * `Game.load`): those bytes are what the session then plays. A file the game doesn't name is never promised as a continue: the
 * host's whole-folder backups are restored and the game started again (the newest save in them is what its Continue reads), and
 * anything else says it can't be loaded ([SaveFiles.Row.Load]).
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
     * timestamp resolution is still seen as written. -1 = not hashed.
     */
    data class Entry(val rel: String, val modified: Long, val size: Long, val crc: Long = -1L)

    /**
     * What the game says it can load (the snapshot's `save.load`): the save files its own load screen offers, by name and in
     * its order; whether it can load one into the running session; and the file its Continue reads on a new start, when that
     * can be told. Empty = a game with no game-side LOAD at all (an older preload, or an engine without the API).
     */
    data class Loadable(
        val slots: List<String> = emptyList(),
        val api: Boolean = false,
        val continueName: String? = null,
    ) {
        /** The slot index a row's file name stands for, or null when the game doesn't name it as one of its saves. */
        fun slotOf(name: String): Int? = slots.indexOf(name).takeIf { it >= 0 }
    }

    /** The game's save slots under [saves], by the extensions above (never a subfolder's file). */
    fun entries(saves: File): List<Entry> = SusanooGameSaves.saveSlots(saves).map { Entry(it.rel, it.modified, it.size) }

    /**
     * What the folder held before a save, compared with what it holds after it: the save slots, with the write time, size and
     * a CRC32 of every file's bytes, and every game file in the folder with its time and size ([Fallback]). The slots are a
     * handful of files of a few hundred KB; the folder-wide part is a walk, no bytes read. Both on the IO thread.
     */
    data class Snapshot(val slots: Map<String, Entry>, val all: Map<String, Entry>)

    fun snapshot(saves: File): Snapshot = Snapshot(
        slots = entries(saves).associate { e -> e.rel to e.copy(crc = crcOf(File(saves, e.rel))) },
        all = allEntries(saves),
    )

    /** Every file of the game's in the folder, at any depth, by time and size (the engine's own files excluded). */
    fun allEntries(saves: File): Map<String, Entry> =
        SusanooGameSaves.gameFiles(saves).associate { it.rel to Entry(it.rel, it.modified, it.size) }

    private fun crcOf(file: File): Long = runCatching {
        if (!file.isFile) return -1L
        val crc = java.util.zip.CRC32()
        file.inputStream().use { input ->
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
     * The file the game wrote between [before] and [after] among the entries given: one that is new or changed (its write
     * time, size or bytes). A file that was already there and isn't one of the game's own backups wins (the slot the player
     * was playing), then a new one, then a backup, each newest first. Null when nothing changed at all.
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

    /**
     * Reads [saves] again and names the save file the game wrote since [before], or null.
     *
     * The listed save files decide first. When none of them changed, the whole folder does: a game whose saves the list's
     * rule doesn't name (a plugin writing another extension, or into a subfolder) still saved, and its SAVE mustn't read as a
     * failure. The game's own `backups/` folders are not saves and are left out of that second look.
     */
    fun written(saves: File, before: Snapshot): String? {
        val after = snapshot(saves)
        changed(before.slots, after.slots)?.let { return it.rel }
        // The game's own backup folders are not saves: they are left out before the folder-wide look, not after it.
        return changed(before.all.filterKeys(::notABackupFolder), after.all.filterKeys(::notABackupFolder))?.rel
    }

    private fun notABackupFolder(rel: String): Boolean = rel.split('/').none { it == "backups" }

    /** The game's own backup of a slot, by the name its engine gives it (Essentials writes `Backup000.rxdata`). */
    fun ownBackup(rel: String): Boolean = rel.substringAfterLast('/').startsWith("Backup")

    /**
     * The rows the SAVES tab lists, in the order it groups them: the game's own files, then its own backups, then the host's
     * backups, each newest first. [gameFileHint] is the file the game's engine names (the snapshot's `save.file`), tagged as
     * the current one until this session saves or loads; [sessionFile] is the file this session wrote or loaded. [loadable] is
     * what the game says it can load, which decides each row's [SaveFiles.Row.Load].
     */
    fun rows(
        saves: File, backups: File, gameFileHint: String?, sessionFile: String?, loadable: Loadable = Loadable(),
    ): List<SaveFiles.Row> {
        val files = entries(saves)
        fun current(rel: String) = rel == sessionFile || (sessionFile == null && rel == gameFileHint)
        fun loadOf(rel: String): SaveFiles.Row.Load = when {
            // The game names this file as one of its saves and can load one: it loads those very bytes itself.
            loadable.api && loadable.slotOf(rel) != null -> SaveFiles.Row.Load.SLOT
            // Its Continue reads exactly this file on the next start (a game with one save file).
            rel == loadable.continueName -> SaveFiles.Row.Load.RESTART
            // Its own backups and anything else it doesn't name: listed, read, never promised as a continue.
            else -> SaveFiles.Row.Load.NONE
        }
        fun row(e: Entry, kind: SaveFiles.Row.Kind) = SaveFiles.Row(
            id = e.rel, name = e.rel, savedAtMillis = e.modified, sizeBytes = e.size, kind = kind, current = current(e.rel),
            load = loadOf(e.rel),
        )
        val own = files.filter { ownBackup(it.rel) }.map { row(it, SaveFiles.Row.Kind.OWN_BACKUP) }
        val games = files.filter { !ownBackup(it.rel) }.map { row(it, SaveFiles.Row.Kind.GAME) }
        // A backup that held only the engine's files has no game save to restore: it isn't offered.
        val kept = SusanooGameSaves.backups(backups).filter { it.files.isNotEmpty() }.map { b ->
            SaveFiles.Row(
                id = BACKUP_PREFIX + b.stamp,
                name = SusanooSavesHost.backupLabel(b.stamp, b.files.size),
                savedAtMillis = b.modified,
                sizeBytes = b.files.sumOf { it.size },
                kind = SaveFiles.Row.Kind.HOST_BACKUP,
                files = b.files.size,
                // The folder becomes exactly this backup; the game's own Continue then reads the newest save in it.
                load = SaveFiles.Row.Load.RESTART,
            )
        }
        return games + own + kept
    }

    /** The slot a row's [id] stands for in what the game says it can load, or null (a host backup, its own backup). */
    fun slotOf(id: String, loadable: Loadable): Int? =
        if (id.startsWith(BACKUP_PREFIX)) null else loadable.slotOf(id)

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
