package com.pokedaisy.app

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Susanoo backend's save folders (docs/specs/susanoo-backend.md). Each game's in-game saves go to their own folder
 * `pc/susanoo/saves/<key>` (the core's save directory), never into the game's folder and never into the mkxp-z backend's
 * `pc/saves/mkxp-z/Saves/<title>`, which this code doesn't write at all. Everything here takes plain folders, so it runs
 * (and is tested) without Android.
 */
object SusanooSaves {
    const val BACKUPS_KEPT = 10

    /**
     * A game's save folder name: its Game.ini title (the name the mkxp-z backend's save folder has too), else its folder,
     * with anything a file name can't take turned into `_`, no leading or trailing dots or spaces, never empty.
     */
    fun key(title: String?, folder: String): String {
        val raw = title?.takeIf { it.isNotBlank() } ?: folder
        val clean = raw.map { if (it.isLetterOrDigit() || it == ' ' || it == '.' || it == '_' || it == '-') it else '_' }
            .joinToString("").trim(' ', '.')
        return clean.ifEmpty { "game" }.take(80)
    }

    /** The core's save directory for [key]. */
    fun savesOf(root: File, key: String): File = File(root, "saves/$key")

    /** The backups of [key]'s saves, one folder a time (`<stamp>`). */
    fun backupsOf(root: File, key: String): File = File(root, "backups/$key")

    /** The core's system directory (GET_SYSTEM_DIRECTORY). */
    fun systemOf(root: File): File = File(root, "system")

    /**
     * Copies [saves] to [backups] as `<stamp>` when it differs from the newest copy there, keeping the newest [keep]. Nothing
     * to back up counts as done. False if a copy failed: the game then stays closed, as the mkxp-z backend's saves do.
     */
    fun backup(saves: File, backups: File, stamp: String, keep: Int = BACKUPS_KEPT): Boolean {
        if (!saves.isDirectory || saves.walkTopDown().none { it.isFile }) return true
        return try {
            backups.mkdirs()
            val copies = backups.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
            if (copies.lastOrNull()?.let { sameFiles(saves, it) } == true) return true
            val tmp = File(backups, ".$stamp.tmp")
            tmp.deleteRecursively()
            saves.copyRecursively(tmp, overwrite = true)
            check(tmp.renameTo(File(backups, stamp)))
            (copies + File(backups, stamp)).sortedBy { it.name }.dropLast(keep).forEach { it.deleteRecursively() }
            true
        } catch (e: Exception) {
            false
        }
    }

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

    private fun sameFiles(a: File, b: File): Boolean {
        val fa = a.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(a).path }
        val fb = b.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(b).path }
        return fa.keys == fb.keys && fa.all { (k, f) ->
            val g = fb.getValue(k)
            f.length() == g.length() && f.readBytes().contentEquals(g.readBytes())
        }
    }
}
