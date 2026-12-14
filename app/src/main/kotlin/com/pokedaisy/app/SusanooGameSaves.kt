package com.pokedaisy.app

import com.pokedaisy.app.companion.SaveFiles
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A Susanoo game's own saves, on the host (docs/specs/susanoo-backend.md, "Saves"): the game's save files in the save folder
 * (`pc/susanoo/saves/s-<key>/`, recursive, as the game wrote them), the backups (`pc/susanoo/backups/s-<key>/<stamp>/`), and
 * restoring one. Everything here works on plain folders, so it's tested without Android. Nothing is ever written into a game's
 * folder: the only writes are into the save folder and its backups.
 */
object SusanooGameSaves {
    /** One file of a save folder: [rel] is its path inside that folder, with `/` between segments. */
    data class SaveFile(val rel: String, val file: File, val size: Long, val modified: Long)

    /** A backup: its folder's stamp (`yyyyMMdd-HHmmss`) and the game's save files it holds, newest first. */
    data class Backup(val stamp: String, val dir: File, val files: List<SaveFile>) {
        val modified: Long get() = files.maxOfOrNull { it.modified } ?: dir.lastModified()
    }

    /** Why a restore didn't happen (nothing was copied in, nothing removed). */
    enum class Refusal { NOTHING_TO_RESTORE, UNSAFE_NAME, BACKUP_FAILED, COPY_FAILED }

    sealed class Restore {
        /**
         * [copied] files went into the save folder and [removed] game saves that the backup doesn't have were taken out of it
         * (only ever those whose bytes are kept in a backup). [backup] is the new stamp the previous saves were kept under, or
         * null when nothing new was made; [matched] is the existing backup that already held them, when nothing new was made.
         */
        class Restored(val copied: Int, val removed: Int, val backup: String?, val matched: String?) : Restore()
        class Refused(val why: Refusal) : Restore()
    }

    /**
     * The files the engine and the host keep in the save folder that are not the game's saves: the host's own configuration
     * (`susanoo-libretro.json`, written at every start), and anything named `susanoo-` (the engine's own). Never listed, backed up,
     * restored over, or removed.
     */
    val ENGINE_FILES: Set<String> = setOf("susanoo-libretro.json")

    /** Whether the file at [rel] (inside a save folder) is a game save: not an engine file, not a dot-file or a temporary. */
    fun isGameSave(rel: String): Boolean {
        val name = rel.substringAfterLast('/')
        return name !in ENGINE_FILES && !name.startsWith("susanoo-") && !name.startsWith(".")
    }

    /**
     * The extensions a RPG Maker game's save files have: RGSS's Marshal dumps - `.rxdata` (XP, and every Essentials game),
     * `.rvdata` (VX), `.rvdata2` (VX Ace). The SAVES list offers these only: a game keeps other files in the same folder
     * (Infinite Fusion copies `keybindings.mkxp1` into its data directory), and those aren't saves.
     */
    val SAVE_EXTENSIONS: Set<String> = setOf("rxdata", "rvdata", "rvdata2")

    /** Whether [name] is one of the game's save files by its extension ([SAVE_EXTENSIONS]). */
    fun isSaveSlot(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in SAVE_EXTENSIONS

    /**
     * The save files the list offers as NOW: the game's save files at the top of its save folder (its slots: `File A.rxdata` ...),
     * newest first. Subfolders are the game's own data, not slots: the game keeps its own backups in `backups/`, and those are
     * never listed one by one (they are kept whole by the host's backups and restores, see [gameFiles]).
     */
    fun currentSaves(saves: File): List<SaveFile> {
        if (!saves.isDirectory) return emptyList()
        return saves.listFiles().orEmpty()
            .filter { it.isFile && isGameSave(it.name) }
            .map { SaveFile(it.name, it, it.length(), it.lastModified()) }
            .sortedByDescending { it.modified }
    }

    /**
     * The player's save slots: [currentSaves] narrowed to the save files themselves ([isSaveSlot]). The whole folder stays
     * [gameFiles]' business (backups, restores, the fingerprint), so a file the game keeps beside its saves is still kept -
     * it just isn't offered as a save.
     */
    fun saveSlots(saves: File): List<SaveFile> = currentSaves(saves).filter { isSaveSlot(it.rel) }

    /** The backups, newest first (their folders are named by the stamp, so the names sort by time). */
    fun backups(backups: File): List<Backup> =
        backups.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
            .sortedByDescending { it.name }
            .map { Backup(it.name, it, gameFiles(it)) }

    /**
     * The game saves under [root], at any depth (the game's own subfolders included), newest first. Used where the whole of a
     * folder counts: a backup's contents, what the host's backup keeps, what a backup restore makes equal, and the match check.
     */
    fun gameFiles(root: File): List<SaveFile> {
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .filter { it.isFile }
            .map { SaveFile(it.relativeTo(root).invariantSeparatorsPath, it, it.length(), it.lastModified()) }
            .filter { isGameSave(it.rel) }
            .sortedByDescending { it.modified }
            .toList()
    }

    /**
     * The folder a "kept" note names for the current saves: the newest backup that already holds exactly them (their stamp's
     * folder), else [backups] itself (where a new backup goes). Null when there are no saves to keep.
     */
    fun keptFolder(saves: File, backups: File): File? {
        if (gameFiles(saves).isEmpty()) return null
        return newestMatch(saves, backups)?.let { File(backups, it.stamp) } ?: backups
    }

    /**
     * The newest backup, when it holds exactly the current game saves (the only one a backup compares with: an older match
     * doesn't count, so the note and the backup agree), else null.
     */
    fun newestMatch(saves: File, backups: File): Backup? =
        backups(backups).firstOrNull()?.takeIf { b -> sameGameSaves(saves, b.dir) }

    /** Whether the game saves under [a] and [b] are the same files with the same bytes (engine files left out on both sides). */
    fun sameGameSaves(a: File, b: File): Boolean {
        val fa = gameFiles(a).associateBy { it.rel }
        val fb = gameFiles(b).associateBy { it.rel }
        return fa.keys == fb.keys && fa.all { (k, f) -> sameBytes(f.file, fb.getValue(k).file) }
    }

    fun sameBytes(a: File, b: File): Boolean =
        a.isFile && b.isFile && a.length() == b.length() && a.readBytes().contentEquals(b.readBytes())

    /** A relative name a restore may write: plain segments, no absolute path, no `..`, no backslash, no NUL, no dot-files. */
    fun safeRelative(rel: String): Boolean {
        if (rel.isEmpty() || rel.startsWith("/") || rel.contains('\\') || rel.contains('\u0000')) return false
        return rel.split('/').all { it.isNotEmpty() && !it.startsWith(".") }
    }

    /** Where [rel] goes inside [saves], or null: refused unless it's a safe name whose folder is inside [saves] (symlinks resolved). */
    fun targetIn(saves: File, rel: String): File? {
        if (!safeRelative(rel)) return null
        val root = runCatching { saves.canonicalFile }.getOrNull() ?: return null
        val target = File(saves, rel)
        val folder = runCatching { target.parentFile?.canonicalFile }.getOrNull() ?: return null
        if (folder != root && !folder.path.startsWith(root.path + File.separator)) return null
        val resolved = runCatching { target.canonicalFile }.getOrNull() ?: return null
        if (resolved.parentFile != folder) return null // a symlink in the way points elsewhere
        return target
    }

    /** What a restore of [source] copies: a save file is one piece (its own name), a backup folder its game saves. */
    fun pieces(source: File): List<Pair<String, File>> = when {
        source.isFile -> listOf(source.name to source)
        source.isDirectory -> gameFiles(source).map { it.rel to it.file }
        else -> emptyList()
    }

    /**
     * Restores [source] into [saves]. A backup folder makes the game's saves equal to it: the saves as they are are backed up
     * first (under [stamp], unless they already match the newest backup), the backup's files are copied in, and the game saves the
     * backup doesn't have are removed, after their bytes are checked to be kept in that backup. A single save file is copied in
     * alone; nothing else is touched. Nothing is written when the backup fails or a name is refused; [source] is only read, and
     * nothing outside [saves] and [backups] is written.
     */
    fun restore(saves: File, backups: File, source: File, stamp: String): Restore {
        val replace = source.isDirectory
        val all = pieces(source)
        if (all.isEmpty()) return Restore.Refused(Refusal.NOTHING_TO_RESTORE)
        if (source.isFile && !isGameSave(source.name)) return Restore.Refused(Refusal.UNSAFE_NAME)
        val targets = ArrayList<Pair<File, File>>() // source file -> target
        for ((rel, file) in all) {
            val target = targetIn(saves, rel) ?: return Restore.Refused(Refusal.UNSAFE_NAME)
            // A save file restored over itself is no copy at all.
            if (runCatching { target.canonicalPath == file.canonicalPath }.getOrDefault(false)) continue
            targets += file to target
        }
        val keep = SusanooSaves.backupOutcome(saves, backups, stamp)
        if (keep is SusanooSaves.BackupOutcome.Failed) return Restore.Refused(Refusal.BACKUP_FAILED)
        val keptIn: File? = when (keep) {
            is SusanooSaves.BackupOutcome.Kept -> File(backups, keep.stamp)
            is SusanooSaves.BackupOutcome.Matches -> File(backups, keep.stamp)
            else -> null
        }
        val names = all.map { it.first }.toSet()
        val extras = if (replace) gameFiles(saves).map { it.rel }.filter { it !in names } else emptyList()
        // A game save is removed only where its very bytes are kept: in the backup just made, or in the one that already held them.
        if (extras.isNotEmpty()) {
            val kept = keptIn ?: return Restore.Refused(Refusal.BACKUP_FAILED)
            if (!extras.all { sameBytes(File(saves, it), File(kept, it)) }) return Restore.Refused(Refusal.BACKUP_FAILED)
        }
        val staged = ArrayList<Pair<File, File>>() // temporary -> target
        try {
            for ((from, target) in targets) {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, ".${target.name}.restore")
                from.copyTo(tmp, overwrite = true)
                tmp.setLastModified(from.lastModified())
                staged += tmp to target
            }
            for ((tmp, target) in staged) {
                // The temporary is moved into place, so the game never reads a half-written save. Atomic where the file
                // system can (a failed atomic move on a FUSE volume answered "device or resource busy" and the whole
                // restore was refused); a plain replace where it cannot.
                try {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (e: IOException) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        } catch (e: IOException) {
            staged.forEach { it.first.delete() }
            return Restore.Refused(Refusal.COPY_FAILED)
        }
        var removed = 0
        for (rel in extras) {
            val file = File(saves, rel)
            if (file.delete()) removed++
            // a folder the removal left empty goes too, up to the save folder itself
            var folder = file.parentFile
            while (folder != null && folder != saves && folder.listFiles()?.isEmpty() == true) {
                folder.delete()
                folder = folder.parentFile
            }
        }
        return Restore.Restored(
            copied = staged.size,
            removed = removed,
            backup = (keep as? SusanooSaves.BackupOutcome.Kept)?.stamp,
            matched = (keep as? SusanooSaves.BackupOutcome.Matches)?.stamp,
        )
    }
}

/** Singular or plural of a count: the translations carry each form, the code chooses by the count. */
enum class Plural {
    ONE, MANY;

    companion object {
        fun of(count: Int): Plural = if (count == 1) ONE else MANY
    }
}

/**
 * SAVE NOW (docs/specs/susanoo-backend.md, "SAVE NOW"): the request to the game, polled to its answer, and what the player is
 * told. Pure: the JNI calls and the timing are the caller's.
 */
object SusanooSaveNow {
    /**
     * A request's answer, named for every request (SAVE NOW, HEAL, PC, the field actions), not only the save's.
     * [EXPIRED] is "no answer": the game took the request and never came back (the core's own expiry) or the host stopped
     * waiting - unlike [NOT_NOW], which is the game itself saying no.
     */
    enum class Outcome { OK, NOT_NOW, EXPIRED, UNSUPPORTED, FAILED }

    /** One poll's step: wait for the next, or the outcome. */
    sealed class Step {
        object Wait : Step()
        class Done(val outcome: Outcome) : Step()
    }

    /**
     * How often the answer is polled, and how long before the player is told it's not now. The core answers an untaken request
     * EXPIRED itself after ten seconds of wall-clock time (susanoo_companion.h), so this waits a little longer than that: the
     * core's answer is the one the player gets, and a request is never left queued behind a player who gave up.
     */
    const val POLL_MS = 100L
    const val TIMEOUT_MS = 12_000L

    /** The request's own status (SUSANOO_REQUEST_*): null when it was accepted, else the outcome it means. */
    fun refused(status: Int): Outcome? = when (status) {
        SusanooRequestCodes.OK -> null
        SusanooRequestCodes.BUSY -> Outcome.NOT_NOW
        SusanooRequestCodes.NO_GAME -> Outcome.UNSUPPORTED
        else -> Outcome.FAILED
    }

    /**
     * The answer's code (SUSANOO_ANSWER_*) as it is judged. The game's own NOT NOW is kept apart from the core's EXPIRED: the
     * first is a refusal (nothing ran), the second is no answer at all (the routine may have run and not returned in time).
     */
    fun answered(code: Int): Outcome = when (code) {
        SusanooRequestCodes.ANSWER_OK -> Outcome.OK
        SusanooRequestCodes.ANSWER_NOT_NOW -> Outcome.NOT_NOW
        SusanooRequestCodes.ANSWER_EXPIRED -> Outcome.EXPIRED
        SusanooRequestCodes.ANSWER_UNSUPPORTED -> Outcome.UNSUPPORTED
        else -> Outcome.FAILED
    }

    /** The outcome's neutral name, for the log (one line per request, whatever the request): OK, NOT_NOW, UNSUPPORTED, FAILED. */
    fun label(outcome: Outcome): String = outcome.name

    /**
     * One poll: [status] is the answer call's (pending, answered, or an error such as an unknown id), [code] the answer, [elapsedMs]
     * since the request. Pending past the timeout is not now (the game didn't take it on the field); [timeoutMs] is longer for
     * a load, which the game answers after it has loaded rather than as it starts.
     */
    fun step(status: Int, code: Int, elapsedMs: Long, timeoutMs: Long = TIMEOUT_MS): Step = when (status) {
        // Its own clock running out is no answer either: the game may still be saving (see Outcome.EXPIRED).
        SusanooRequestCodes.PENDING -> if (elapsedMs >= timeoutMs) Step.Done(Outcome.EXPIRED) else Step.Wait
        SusanooRequestCodes.ANSWERED -> Step.Done(answered(code))
        else -> Step.Done(Outcome.FAILED)
    }

    /**
     * How long a load may take before the player is told it's not happening: the game answers after its own `Game.load` has
     * returned (a map setup and its load hooks), not as it starts.
     */
    const val LOAD_TIMEOUT_MS = 30_000L

    /**
     * One SAVE's verdict. The save file decides, not the game's word: a file that changed counts as saved even when the
     * routine returned something else or no answer came (EXPIRED: the game took the save and is still at it). The game's own
     * refusal (NOT NOW) is different: nothing ran there, so a file that changed in the same couple of minutes is its automatic
     * save, not this one. An answer with no changed file is a failure.
     */
    fun saveVerdict(outcome: Outcome, written: String?, blocked: SaveFiles.Blocked?): SaveFiles.Result = when (outcome) {
        Outcome.UNSUPPORTED -> SaveFiles.Result.Unavailable
        Outcome.NOT_NOW -> SaveFiles.Result.Refused(blocked)
        Outcome.EXPIRED -> if (written != null) SaveFiles.Result.Saved(written) else SaveFiles.Result.Refused(blocked)
        Outcome.OK, Outcome.FAILED -> if (written != null) SaveFiles.Result.Saved(written) else SaveFiles.Result.Failed
    }

    /**
     * One LOAD's verdict: the game's own load answers after it ran, so an OK means those bytes are the session's now. No
     * answer or a failed load is a failed load - never read as a save.
     */
    fun loadVerdict(outcome: Outcome, name: String, blocked: SaveFiles.Blocked?): SaveFiles.Result = when (outcome) {
        Outcome.OK -> SaveFiles.Result.Loaded(name)
        Outcome.NOT_NOW -> SaveFiles.Result.Refused(blocked)
        Outcome.UNSUPPORTED -> SaveFiles.Result.NotLoadable
        Outcome.EXPIRED, Outcome.FAILED -> SaveFiles.Result.LoadFailed
    }
}

/** The request and answer codes of the core's game-request ABI (pk_susanoo.h's SUSANOO_REQUEST_* / SUSANOO_ANSWER_*). */
object SusanooRequestCodes {
    const val SAVE = 1

    /** The game loads one of its own save files (the preload's `REQUEST_LOAD_SLOT`: the argument is the slot's index). */
    const val LOAD_SLOT = 12
    const val OK = 0
    const val BAD_ARG = -2
    const val BAD_CODE = -3
    const val BUSY = -40
    const val NO_GAME = -42
    const val PENDING = 1
    const val ANSWERED = 0
    const val UNKNOWN_ID = -41
    const val ANSWER_OK = 0
    const val ANSWER_NOT_NOW = -1
    const val ANSWER_UNSUPPORTED = -2
    const val ANSWER_FAILED = -3
    const val ANSWER_EXPIRED = -4
}
