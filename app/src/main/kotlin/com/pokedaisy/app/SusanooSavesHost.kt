package com.pokedaisy.app

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import com.pokedaisy.app.companion.i18n.tr
import com.pokedaisy.app.companion.ui.GbaTextMetrics
import com.pokedaisy.app.companion.ui.OptionSelector
import com.pokedaisy.app.companion.ui.LibraryLoadSaveDialog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    /** The current save files (newest first), then the backups (newest first): what SAVES offers. */
    fun choices(context: Context, ini: File): List<Choice> {
        val (saves, backups) = dirs(context, ini)
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val now = SusanooGameSaves.currentSaves(saves).map { f ->
            Choice(tr("NOW: {0} · {1}", f.rel, date.format(Date(f.modified))), f.file, current = true, stamp = null)
        }
        val kept = SusanooGameSaves.backups(backups).map { b ->
            Choice(tr("BACKUP {0} · {1} files", b.stamp, b.files.size), b.dir, current = false, stamp = b.stamp)
        }
        return now + kept
    }

    /**
     * The restore of [source] into the game's saves, for the launch's `prepare` (run once the old process has ended): the
     * current saves are backed up first, then the source is copied in. False (and logged) when it couldn't be done; the game
     * then doesn't start.
     */
    fun restorer(context: Context, ini: File, source: File): () -> Boolean = {
        val (saves, backups) = dirs(context, ini)
        when (val r = SusanooGameSaves.restore(saves, backups, source, SusanooSaves.stampNow())) {
            is SusanooGameSaves.Restore.Restored -> {
                Log.i(TAG, "restore: ${r.copied} file(s) from ${source.name} (the saves were kept under ${r.backup ?: "nothing"})")
                true
            }
            is SusanooGameSaves.Restore.Refused -> {
                Log.w(TAG, "restore refused: ${r.why} (${source.path})")
                false
            }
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

/** The shared LOAD confirmation for one choice: its name is the replacement's source, the backups folder keeps the saves. */
@Composable
fun SusanooLoadConfirm(
    game: String, choice: SusanooSavesHost.Choice, currentSaves: Boolean, backupsName: String, m: GbaTextMetrics,
    onDismiss: () -> Unit, onConfirm: () -> Unit,
) {
    LibraryLoadSaveDialog(
        game = game,
        source = choice.label,
        keepPreviousAs = if (currentSaves) backupsName else null,
        m = m,
        keptInFolder = true,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}
