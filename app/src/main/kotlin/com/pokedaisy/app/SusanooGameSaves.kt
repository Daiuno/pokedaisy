package com.pokedaisy.app

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A Susanoo game's own saves, on the host (docs/specs/susanoo-backend.md, "Saves"): the current save files in the save
 * folder (`pc/susanoo/saves/s-<key>/`, recursive, as the game wrote them), the backups (`pc/susanoo/backups/s-<key>/<stamp>/`),
 * and restoring one. Everything here works on plain folders, so it's tested without Android. Nothing is ever written into a
 * game's folder: the only writes are into the save folder and its backups.
 */
object SusanooGameSaves {
    /** One file of a save folder: [rel] is its path inside that folder, with `/` between segments. */
    data class SaveFile(val rel: String, val file: File, val size: Long, val modified: Long)

    /** A backup: its folder's stamp (`yyyyMMdd-HHmmss`) and the files it holds, newest first. */
    data class Backup(val stamp: String, val dir: File, val files: List<SaveFile>) {
        val modified: Long get() = files.maxOfOrNull { it.modified } ?: dir.lastModified()
    }

    /** Why a restore didn't happen (nothing was copied in). */
    enum class Refusal { NOTHING_TO_RESTORE, UNSAFE_NAME, BACKUP_FAILED, COPY_FAILED }

    sealed class Restore {
        /** [copied] files went into the save folder; [backup] is the stamp the previous saves were kept under, if any. */
        class Restored(val copied: Int, val backup: String?) : Restore()
        class Refused(val why: Refusal) : Restore()
    }

    /** The save files as they are now, newest first (dot-files and temporaries left out). */
    fun currentSaves(saves: File): List<SaveFile> = listFiles(saves)

    /** The backups, newest first (their folders are named by the stamp, so the names sort by time). */
    fun backups(backups: File): List<Backup> =
        backups.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
            .sortedByDescending { it.name }
            .map { Backup(it.name, it, listFiles(it)) }

    private fun listFiles(root: File): List<SaveFile> {
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") }
            .map { SaveFile(it.relativeTo(root).invariantSeparatorsPath, it, it.length(), it.lastModified()) }
            .sortedByDescending { it.modified }
            .toList()
    }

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

    /** What a restore of [source] copies: a save file is one piece (its own name), a backup folder all its files. */
    fun pieces(source: File): List<Pair<String, File>> = when {
        source.isFile -> listOf(source.name to source)
        source.isDirectory -> listFiles(source).map { it.rel to it.file }
        else -> emptyList()
    }

    /**
     * Restores [source] (a save file, or a backup folder) into [saves]. The saves as they are are backed up first, under
     * [stamp] in [backups] (the start's backup scheme: nothing is copied if they already match the newest backup). Then every
     * piece is copied into a temporary beside its target and moved into place. Nothing is written when the backup fails or a
     * name is refused; [source] is only read, and nothing outside [saves] and [backups] is written.
     */
    fun restore(saves: File, backups: File, source: File, stamp: String): Restore {
        val all = pieces(source)
        if (all.isEmpty()) return Restore.Refused(Refusal.NOTHING_TO_RESTORE)
        val targets = ArrayList<Pair<File, File>>() // source file -> target
        for ((rel, file) in all) {
            val target = targetIn(saves, rel) ?: return Restore.Refused(Refusal.UNSAFE_NAME)
            // A save file restored over itself is no copy at all.
            if (runCatching { target.canonicalPath == file.canonicalPath }.getOrDefault(false)) continue
            targets += file to target
        }
        if (!SusanooSaves.backup(saves, backups, stamp)) return Restore.Refused(Refusal.BACKUP_FAILED)
        val backedUp = if (currentSaves(saves).isEmpty()) null else stamp
        val staged = ArrayList<Pair<File, File>>() // temporary -> target
        try {
            for ((from, target) in targets) {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, ".${target.name}.restore")
                from.copyTo(tmp, overwrite = true)
                staged += tmp to target
            }
            for ((tmp, target) in staged) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            return Restore.Restored(staged.size, backedUp)
        } catch (e: IOException) {
            staged.forEach { it.first.delete() }
            return Restore.Refused(Refusal.COPY_FAILED)
        }
    }
}

/**
 * SAVE NOW (docs/specs/susanoo-backend.md, "SAVE NOW"): the request to the game, polled to its answer, and what the player is
 * told. Pure: the JNI calls and the timing are the caller's.
 */
object SusanooSaveNow {
    enum class Outcome { SAVED, NOT_NOW, CANT_SAVE, FAILED }

    /** One poll's step: wait for the next, or the outcome. */
    sealed class Step {
        object Wait : Step()
        class Done(val outcome: Outcome) : Step()
    }

    /** How often the answer is polled, and how long before the player is told it's not now. */
    const val POLL_MS = 100L
    const val TIMEOUT_MS = 5_000L

    /** The request's own status (SUSANOO_REQUEST_*): null when it was accepted, else the outcome it means. */
    fun refused(status: Int): Outcome? = when (status) {
        SusanooRequestCodes.OK -> null
        SusanooRequestCodes.BUSY -> Outcome.NOT_NOW
        SusanooRequestCodes.NO_GAME -> Outcome.CANT_SAVE
        else -> Outcome.FAILED
    }

    /** The answer's code (SUSANOO_ANSWER_*) as the player is told it. */
    fun answered(code: Int): Outcome = when (code) {
        SusanooRequestCodes.ANSWER_OK -> Outcome.SAVED
        SusanooRequestCodes.ANSWER_NOT_NOW, SusanooRequestCodes.ANSWER_EXPIRED -> Outcome.NOT_NOW
        SusanooRequestCodes.ANSWER_UNSUPPORTED -> Outcome.CANT_SAVE
        else -> Outcome.FAILED
    }

    /**
     * One poll: [status] is the answer call's (pending, answered, or an error such as an unknown id), [code] the answer, [elapsedMs]
     * since the request. Pending past [TIMEOUT_MS] is not now: the game didn't take it on the field.
     */
    fun step(status: Int, code: Int, elapsedMs: Long): Step = when (status) {
        SusanooRequestCodes.PENDING -> if (elapsedMs >= TIMEOUT_MS) Step.Done(Outcome.NOT_NOW) else Step.Wait
        SusanooRequestCodes.ANSWERED -> Step.Done(answered(code))
        else -> Step.Done(Outcome.FAILED)
    }
}

/** The request and answer codes of the core's game-request ABI (pk_susanoo.h's SUSANOO_REQUEST_* / SUSANOO_ANSWER_*). */
object SusanooRequestCodes {
    const val SAVE = 1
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
