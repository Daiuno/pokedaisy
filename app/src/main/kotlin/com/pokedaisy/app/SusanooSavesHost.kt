package com.pokedaisy.app

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import com.pokedaisy.app.companion.i18n.tr
import com.pokedaisy.app.companion.ui.GbaTextMetrics
import com.pokedaisy.app.companion.ui.OptionSelector
import com.pokedaisy.app.companion.ui.LibraryLoadSaveDialog
import java.io.File

/**
 * The Susanoo game's SAVES on the host, shared by the running game (SusanooGameActivity) and the library's PC game menu:
 * the choices the list offers (the current save files, and the backups), the restore that runs once the old process has
 * ended ([restorer], the launch's `prepare`), and the picker. Its folders are `pc/susanoo/saves/s-<key>/` and
 * `pc/susanoo/backups/s-<key>/`; nothing is written into a game's folder.
 */
object SusanooSavesHost {
    private const val TAG = "pokedaisy/susanoo"

    /** One thing the list offers: a save file now in the folder, or a backup (restored whole). */
    data class Choice(val label: String, val source: File, val current: Boolean, val stamp: String?)

    /** The save folder and the backups folder of the game whose Game.ini is [ini]. */
    fun dirs(context: Context, ini: File): Pair<File, File> {
        val base = SusanooBackend.root(context)
        val key = SusanooSaves.key(ini)
        return SusanooSaves.savesOf(base, key) to SusanooSaves.backupsOf(base, key)
    }

    /** The label of a backup with [files] game saves: singular or plural, by the count (the translations carry each form). */
    fun backupLabel(stamp: String, files: Int): String =
        if (Plural.of(files) == Plural.ONE) tr("BACKUP {0} · 1 file", stamp)
        else tr("BACKUP {0} · {1} files", stamp, files)

    /**
     * The backups, newest first: what this list offers. **Only whole-folder backups**: a restore makes the save folder
     * exactly the backup, and the game's own Continue then reads the newest save in it - a promise a single file can't keep
     * (Continue picks its own slot). A game's own save files are loaded where that can be honest: the companion's SAVES tab,
     * through the game's own load for the files it names ([SusanooSaveList.rows]' `load`).
     */
    fun choices(context: Context, ini: File): List<Choice> {
        val (_, backups) = dirs(context, ini)
        // A backup that held only the engine's files has no game save to restore: it isn't offered.
        return SusanooGameSaves.backups(backups).filter { it.files.isNotEmpty() }.map { b ->
            Choice(backupLabel(b.stamp, b.files.size), b.dir, current = false, stamp = b.stamp)
        }
    }

    /** The folder the LOAD confirmation names as where the current saves are kept (see [SusanooGameSaves.keptFolder]), or null. */
    fun keptPath(context: Context, ini: File): String? {
        val (saves, backups) = dirs(context, ini)
        return SusanooGameSaves.keptFolder(saves, backups)?.path
    }

    /**
     * The restore of [source] into the game's saves, for the launch's `prepare` (run once the old process has ended): the
     * current saves are backed up first, then the source is copied in. False (and logged) when it couldn't be done; the game
     * then doesn't start.
     */
    fun restorer(context: Context, ini: File, source: File): () -> Boolean = {
        val (saves, backups) = dirs(context, ini)
        // One restore at a time per save folder: a relaunch can be asked for twice (the game's activity closing starts
        // one, and a second request is not the player's), and two restores copying the same temporaries into place made
        // each other fail (COPY_FAILED, seen on the emulator). The second one finds the folder equal and copies nothing.
        val lock = restoreLocks.computeIfAbsent(saves.path) { Any() }
        val done = synchronized(lock) { restoreLocked(saves, backups, source) }
        done
    }

    /** The save folders a restore is running in now: one lock each, so two restores never copy over each other. */
    private val restoreLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    private fun restoreLocked(saves: File, backups: File, source: File): Boolean =
        when (val r = SusanooGameSaves.restore(saves, backups, source, SusanooSaves.stampNow())) {
            is SusanooGameSaves.Restore.Restored -> {
                // Only the folder that exists is named: a new backup, or the existing one that already held the saves.
                val kept = when {
                    r.backup != null -> "kept under backup ${r.backup}"
                    r.matched != null -> "already matched backup ${r.matched}, nothing new kept"
                    else -> "no saves to keep"
                }
                Log.i(TAG, "restore: ${r.copied} file(s) from ${source.name}, ${r.removed} game save(s) removed; $kept")
                true
            }
            is SusanooGameSaves.Restore.Refused -> {
                Log.w(TAG, "restore refused: ${r.why} (${source.path})")
                false
            }
        }
}

/**
 * SAVES' picker, with the shared option list ([OptionSelector]); its pick goes to the shared LOAD confirmation
 * ([LibraryLoadSaveDialog]) before anything is copied. [choices] is non-empty.
 */
@Composable
fun SusanooSavesPicker(
    game: String, choices: List<SusanooSavesHost.Choice>, m: GbaTextMetrics,
    onPick: (SusanooSavesHost.Choice) -> Unit, onDismiss: () -> Unit,
) {
    OptionSelector(
        title = tr("SAVES: {0}", game), options = choices, selected = choices.first(),
        label = { it.label }, m = m, onPick = onPick, onDismiss = onDismiss,
    )
}

/** The shared LOAD confirmation for one choice: its name is the replacement's source, [keptPath] where the current saves go. */
@Composable
fun SusanooLoadConfirm(
    game: String, choice: SusanooSavesHost.Choice, keptPath: String?, m: GbaTextMetrics,
    onDismiss: () -> Unit, onConfirm: () -> Unit,
) {
    LibraryLoadSaveDialog(
        game = game,
        source = choice.label,
        keepPreviousAs = keptPath,
        m = m,
        keptInFolder = true,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}
