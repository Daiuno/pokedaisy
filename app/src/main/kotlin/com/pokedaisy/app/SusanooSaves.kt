package com.pokedaisy.app

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Susanoo backend's save folders (docs/specs/susanoo-backend.md). Each game's in-game saves go to their own folder in
 * the game's folder, `susanoo/saves/`, so they travel with the game; a game whose folder refuses the write (a read-only
 * card) keeps them in the app's `pc/susanoo/saves/<key>` instead. The key is the game's identity ([key]), and the mkxp-z backend's
 * `pc/saves/mkxp-z/Saves/<title>` is only read, and only in the explicit
 * migration. Folders from the earlier title-keyed scheme are never read or changed. Everything here takes plain folders, so
 * it runs (and is tested) without Android.
 */
object SusanooSaves {
    const val BACKUPS_KEPT = 10

    /** The folder-name prefix of an identity key: a title-derived folder (the earlier scheme) never starts with it. */
    const val KEY_PREFIX = "s-"

    /**
     * A game's stable identity: the canonical path of its Game.ini. Symlinks and `..` are resolved, so two ways to one folder
     * are one game; two folders with the same Title= are two games.
     */
    fun identity(ini: File): String = runCatching { ini.canonicalPath }.getOrElse { ini.absolutePath }

    /**
     * The save folder name for [ini]: [KEY_PREFIX] and 16 hex digits of SHA-256 over [identity]. It carries no title, so a
     * game retitled in its Game.ini keeps its saves, and no title can collide with another game's.
     */
    fun key(ini: File): String = KEY_PREFIX + sha256Hex(identity(ini)).take(16)

    private fun sha256Hex(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * The mkxp-z backend's save folder for the game whose Game.ini says exactly [title] (`Title=`, as the core named its
     * folder): [legacyRoot] is `pc/saves/mkxp-z/Saves`. The title must be one plain path segment (no separator, no `.` or
     * `..`, no NUL, no surrounding spaces); the folder must sit directly in [legacyRoot] once symlinks are resolved. Nothing
     * is normalized or searched for: an exact name or null. Read-only: nothing is created.
     */
    fun legacySaves(legacyRoot: File, title: String?): File? {
        val t = title ?: return null
        if (t.isEmpty() || t == "." || t == ".." || t != t.trim() || t.any { it == '/' || it == '\\' || it == '\u0000' }) return null
        val root = runCatching { legacyRoot.canonicalFile }.getOrNull() ?: return null
        val resolved = runCatching { File(root, t).canonicalFile }.getOrNull() ?: return null
        if (resolved.parentFile != root || resolved.name != t) return null
        return resolved.takeIf { it.isDirectory }
    }

    /** The core's save directory for [key]: the app's own copy, used when the game's folder can't take the saves. */
    fun savesOf(root: File, key: String): File = File(root, "saves/$key")

    /** Inside the game's folder: where the saves go so they travel with the game. */
    const val IN_GAME = "susanoo"
    const val IN_GAME_SAVES = "saves"

    /**
     * The save folder the game carries with it: `<game>/susanoo/saves`. Null when the game's folder refuses it (a card that's
     * read-only, a folder this app may not write), and the caller keeps [savesOf]'s folder in the app's storage instead.
     */
    fun inGameSaves(gameIni: File): File? {
        val game = gameIni.absoluteFile.parentFile ?: return null
        val dir = File(File(game, IN_GAME), IN_GAME_SAVES)
        return dir.takeIf { writable(it) }
    }

    /**
     * [dir] made and proven writable with a probe file: a card mounted read-only, or an exFAT folder, answers `canWrite` and
     * still refuses the write a game would do.
     */
    internal fun writable(dir: File): Boolean {
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val probe = File(dir, ".susanoo-write-test")
        return try {
            probe.writeText("")
            true
        } catch (e: Exception) {
            false
        } finally {
            probe.delete()
        }
    }

    /**
     * Carries the app's saves for this game ([appDir]) into the game's own folder ([dest]): the first start after the saves moved
     * with the game. Only game saves ([SusanooGameSaves.gameFiles]), never over a file already there, and [appDir] is read, not
     * moved or deleted. Returns how many files were carried.
     */
    fun carrySaves(appDir: File, dest: File): Int {
        if (!appDir.isDirectory) return 0
        val same = runCatching { appDir.canonicalPath == dest.canonicalPath }.getOrDefault(false)
        if (same) return 0
        var carried = 0
        for (save in SusanooGameSaves.gameFiles(appDir)) {
            val to = File(dest, save.rel)
            if (to.exists()) continue
            try {
                to.parentFile?.mkdirs()
                save.file.copyTo(to, overwrite = false)
                carried++
            } catch (e: Exception) {
                // The game's folder is what runs: a save that can't be carried stays in the app's folder.
            }
        }
        return carried
    }

    /** The backups of [key]'s saves, one folder a time (`<stamp>`). */
    fun backupsOf(root: File, key: String): File = File(root, "backups/$key")

    /** The core's system directory (GET_SYSTEM_DIRECTORY). */
    fun systemOf(root: File): File = File(root, "system")

    /**
     * Copies [saves] to [backups] as `<stamp>` when it differs from the newest copy there, keeping the newest [keep]. Nothing
     * to back up counts as done. False if a copy failed: the game then stays closed, as the mkxp-z backend's saves do.
     */
    /** What a backup did: a new folder [Kept] under its stamp; the saves already [Matches] the newest backup (its stamp); nothing to keep; or [Failed]. */
    sealed class BackupOutcome {
        class Kept(val stamp: String) : BackupOutcome()
        class Matches(val stamp: String) : BackupOutcome()
        object NothingToKeep : BackupOutcome()
        object Failed : BackupOutcome()
    }

    /**
     * Copies the game's saves (engine files left out, [SusanooGameSaves.isGameSave]) into [backups] as [stamp], when they differ
     * from the newest copy there; keeps the newest [keep]. The outcome says which of the four happened, so a caller never names
     * a folder that wasn't made.
     */
    fun backupOutcome(saves: File, backups: File, stamp: String, keep: Int = BACKUPS_KEPT): BackupOutcome {
        if (SusanooGameSaves.gameFiles(saves).isEmpty()) return BackupOutcome.NothingToKeep
        backups.mkdirs()
        val copies = backups.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name }.orEmpty()
        copies.lastOrNull()?.let { newest ->
            if (SusanooGameSaves.sameGameSaves(saves, newest)) return BackupOutcome.Matches(newest.name)
        }
        val tmp = File(backups, ".$stamp.tmp")
        try {
            tmp.deleteRecursively()
            tmp.mkdirs()
            for (save in SusanooGameSaves.gameFiles(saves)) {
                val to = File(tmp, save.rel)
                to.parentFile?.mkdirs()
                save.file.copyTo(to, overwrite = true)
                to.setLastModified(save.modified)
            }
            // Two backups can want the same second's stamp (a restore, then the game's own start backup, or a relaunch's
            // retry). renameTo onto the taken folder failed and refused the whole restore (BACKUP_FAILED on the emulator),
            // so a taken name gets a suffix and the caller is told the folder's real name.
            var dest = File(backups, stamp)
            var n = 2
            while (dest.exists()) {
                dest = File(backups, "$stamp-$n")
                n++
            }
            check(tmp.renameTo(dest))
            (copies + dest).sortedBy { it.name }.dropLast(keep).forEach { it.deleteRecursively() }
            return BackupOutcome.Kept(dest.name)
        } catch (e: Exception) {
            // A refused backup leaves nothing behind: an orphaned .<stamp>.tmp was found after a refused restore.
            tmp.deleteRecursively()
            return BackupOutcome.Failed
        }
    }

    /** [backupOutcome] as a yes or no: true unless it failed. */
    fun backup(saves: File, backups: File, stamp: String, keep: Int = BACKUPS_KEPT): Boolean =
        backupOutcome(saves, backups, stamp, keep) !is BackupOutcome.Failed

    /** [backup]'s stamp for now: sortable, one a second. */
    fun stampNow(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    sealed class Migration {
        /** The mkxp-z saves can be copied in: the Susanoo folder is empty and the mkxp-z one has saves. */
        object Copy : Migration()

        class Skip(val why: String) : Migration()
    }

    /**
     * Whether [legacy] (the mkxp-z backend's `Saves/<title>`) may be copied into [dest] (the Susanoo folder). Only into an
     * empty folder from a folder with saves: never over a save, never a folder that has nothing.
     */
    fun migrationPlan(legacy: File, dest: File): Migration = when {
        !legacy.isDirectory || legacy.walkTopDown().none { it.isFile } -> Migration.Skip("no saves in the mkxp-z folder")
        dest.walkTopDown().any { it.isFile } -> Migration.Skip("the Susanoo folder already has saves")
        else -> Migration.Copy
    }

    /**
     * Copies [legacy] into [dest] when [migrationPlan] says so, through a temporary folder renamed into place. Reads [legacy]
     * only: it is never moved, changed or deleted. False when the plan skips it or a copy fails.
     */
    fun migrate(legacy: File, dest: File): Boolean {
        if (migrationPlan(legacy, dest) !is Migration.Copy) return false
        return try {
            val tmp = File(dest.parentFile, ".${dest.name}.migrating")
            tmp.deleteRecursively()
            legacy.copyRecursively(tmp, overwrite = true)
            dest.deleteRecursively()
            dest.parentFile?.mkdirs()
            check(tmp.renameTo(dest))
            true
        } catch (e: Exception) {
            false
        }
    }

}
