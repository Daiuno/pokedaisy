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

    /** A whole-folder backup, or a live file ([slot] is its basename, never a restore source). */
    data class Choice(val label: String, val source: File, val slot: String? = null)

    /** The save folder and the backups folder of the game whose Game.ini is [ini]: the saves travel with the game ([home]), the
     * backups stay in the app's storage. */
    fun dirs(context: Context, ini: File): Pair<File, File> {
        val base = SusanooBackend.root(context)
        val key = SusanooSaves.key(ini)
        return savesDir(context, ini) to SusanooSaves.backupsOf(base, key)
    }

    /** Where a game's saves live: in the game's own folder, or - when it can't take them - in the app's. */
    sealed class Home {
        /** `<game>/susanoo/saves`; [carried] is how many of the app's saves were brought over on this start. */
        class InGame(val dir: File, val carried: Int) : Home()

        /** `pc/susanoo/saves/s-<key>`: the game's folder refused the write (a read-only card, no permission). */
        class InApp(val dir: File) : Home()
    }

    /**
     * The game's saves home. The game's own folder is tried first, so its saves travel with it; the app's saves for this game are
     * carried over once, never over a file already there ([SusanooSaves.carrySaves]).
     */
    fun home(context: Context, ini: File): Home {
        val base = SusanooBackend.root(context)
        val appDir = SusanooSaves.savesOf(base, SusanooSaves.key(ini))
        val inGame = SusanooSaves.inGameSaves(ini) ?: return Home.InApp(appDir).also {
            Log.w(TAG, "saves: ${ini.parentFile} can't take susanoo/saves; they stay in ${appDir.path}")
        }
        val carried = SusanooSaves.carrySaves(appDir, inGame)
        if (carried > 0) Log.i(TAG, "saves: carried $carried save file(s) from ${appDir.path} into ${inGame.path}")
        return Home.InGame(inGame, carried)
    }

    /** [home]'s folder. */
    fun savesDir(context: Context, ini: File): File = when (val h = home(context, ini)) {
        is Home.InGame -> h.dir
        is Home.InApp -> h.dir
    }

    /** The label of a backup with [files] game saves: singular or plural, by the count (the translations carry each form). */
    fun backupLabel(stamp: String, files: Int): String =
        if (Plural.of(files) == Plural.ONE) tr("BACKUP {0} · 1 file", stamp)
        else tr("BACKUP {0} · {1} files", stamp, files)

    /** The library adds live files above the restorable backups; the in-game restart picker stays backup-only. */
    fun choices(context: Context, ini: File, includeLive: Boolean = false): List<Choice> {
        val (saves, backups) = dirs(context, ini)
        val files = if (includeLive) {
            SusanooGameSaves.saveSlots(saves).filterNot { SusanooSaveList.ownBackup(it.rel) }.map { save ->
                val date = AndroidGameInfo.dateLabel(save.modified)
                val size = android.text.format.Formatter.formatShortFileSize(context, save.size)
                Choice("${save.rel} · $date · $size", save.file, slot = save.rel)
            }
        } else emptyList()
        val copies = SusanooGameSaves.backups(backups).filter { it.files.isNotEmpty() }.map { b ->
            Choice(backupLabel(b.stamp, b.files.size), b.dir)
        }
        return files + copies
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
