package com.pokedaisy.app.companion.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pokedaisy.app.GameInfoDetails
import com.pokedaisy.app.companion.SaveFiles
import com.pokedaisy.app.companion.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A PC game's SAVES tab, in the SETTINGS tab's OPTION-screen language (white title window, grey framed list windows,
 * grey / red pixel text) straight over the game's backdrop: the game's own save files and the host's backups, and one SAVE
 * key for the game's own save routine.
 *
 * A save is the game's file, never a snapshot of the emulated memory. A row whose file the game names as one of its own saves
 * is loaded by the game itself (LOAD, those very bytes, no file written); a host backup is restored and the game started
 * again from it (RESTART). A file the game has no way to load says so instead of promising a continue it can't place. The
 * screen asks before either ([OptionConfirm]) and never loads on a stray tap.
 *
 * The list is read on the IO dispatcher, never on the UI thread: once on the way in, again as soon as the game says something
 * changed (a save written, a load started), and every few seconds for a save the game made by itself. The read is never cut
 * short by a newer reason to read.
 */
@Composable
fun SaveFilesScreen(saves: SaveFiles?, initialRows: List<SaveFiles.Row>? = null) {
    val m = rememberGbaTextMetrics()
    val small = rememberGbaTextMetrics(textScale = 1f)
    if (saves == null) {
        Column {
            OptionTitleWindow(tr("SAVES"), m)
            Spacer(Modifier.height(m.u * 4))
            OptionListWindow(m, Modifier.fillMaxWidth()) {
                GbaText(tr("NO GAME RUNNING"), OptionColors.label, OptionColors.labelShadow, m, Modifier.padding(m.u * 4))
            }
        }
        return
    }
    // (initialRows lets a screenshot show the list before a single file has been read.)
    var rows by remember(saves) { mutableStateOf(initialRows) }
    LaunchedEffect(saves) {
        while (true) {
            val revision = saves.revision
            rows = withContext(Dispatchers.IO) { saves.list() }
            // A save or a load at once; a save the game made by itself within REREAD_MS (its own automatic one).
            withTimeoutOrNull(REREAD_MS) {
                snapshotFlow { saves.revision }.first { it != revision }
            }
        }
    }
    var confirm by remember(saves) { mutableStateOf<SaveFiles.Row?>(null) }
    val blocked = saves.blocked
    val busy = saves.saving || saves.loading
    val last = saves.last
    val listed = rows

    Column(Modifier.fillMaxSize()) {
        OptionTitleWindow(tr("SAVES"), m)
        Spacer(Modifier.height(m.u * 4))
        OptionListWindow(m, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = m.u * 2, vertical = m.u * 2)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OptionButton(
                        tr("SAVE"), m,
                        onClick = { saves.requestSave() },
                        // The game's own gate: the button is never enabled where the game would refuse, and the line says why.
                        enabled = blocked == null && !busy,
                        emphasis = true, rainbow = false, focusStart = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(m.u * 3))
                }
                Spacer(Modifier.height(m.u * 2))
                GbaText(
                    statusLine(blocked, saves.saving, saves.loading, last, saves.savingTo),
                    if (busy || last != null) OptionColors.value else if (blocked != null) OptionColors.muted else OptionColors.label,
                    if (busy || last != null) OptionColors.valueShadow else OptionColors.labelShadow,
                    small, maxLines = 3,
                    modifier = Modifier.padding(horizontal = m.u * 2),
                )
            }
        }
        Spacer(Modifier.height(m.u * 4))
        when {
            // Nothing listed yet: no "no saves" claim before the folder has been read.
            listed == null -> Unit
            listed.isEmpty() -> OptionListWindow(m, Modifier.fillMaxWidth()) {
                GbaText(tr("NO SAVES YET"), OptionColors.label, OptionColors.labelShadow, small, Modifier.padding(m.u * 4))
            }
            else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                var group: SaveFiles.Row.Kind? = null
                for (row in listed) {
                    if (row.kind != group) {
                        group = row.kind
                        GroupTitle(groupTitle(row.kind), m)
                    }
                    SaveRow(row, m, small, enabled = !busy, onLoad = { confirm = row })
                }
            }
        }
        // After the tab's own content: the confirmation is a full-screen overlay (OptionOverlay), so emitted before the
        // content it was painted underneath it and its buttons could not be seen or reached.
        confirm?.let { row ->
            val restart = row.load == SaveFiles.Row.Load.RESTART
            OptionConfirm(
                title = if (restart) tr("RESTART WITH THESE SAVES") else tr("LOAD SAVE"),
                message = if (restart) {
                    tr("The game closes and starts again, and its own Continue picks up from these saves. Your current saves are kept in the backups folder.")
                } else {
                    tr("The game loads this save now, through its own load. Progress you have not saved is lost, and your save files stay as they are.")
                },
                confirmLabel = if (restart) tr("RESTART") else tr("LOAD"),
                m = m,
                onConfirm = { confirm = null; if (!busy) saves.requestLoad(row.id) },
                onDismiss = { confirm = null },
            )
        }
    }
}

/** The heading of one group of rows (the game's files, its own backups, the host's backups). */
@Composable
private fun GroupTitle(label: String, m: GbaTextMetrics) {
    val style = OptionColors.style
    if (style != null) {
        StyledGroupTitle(label, m, first = false, style = style, modifier = Modifier)
        return
    }
    GbaText(
        label, OptionColors.value, OptionColors.valueShadow, rememberGbaTextMetrics(1f),
        modifier = Modifier.fillMaxWidth().padding(start = m.u * 4, top = m.u * 4, bottom = m.u * 2),
    )
}

private fun groupTitle(kind: SaveFiles.Row.Kind): String = when (kind) {
    SaveFiles.Row.Kind.GAME -> tr("THE GAME'S OWN SAVES")
    SaveFiles.Row.Kind.OWN_BACKUP -> tr("THE GAME'S OWN BACKUPS")
    SaveFiles.Row.Kind.HOST_BACKUP -> tr("BACKUPS")
}

/** One save: its name, when and how big it is, a CURRENT tag on this session's save, and the LOAD that replaces it. */
@Composable
private fun SaveRow(row: SaveFiles.Row, m: GbaTextMetrics, small: GbaTextMetrics, enabled: Boolean, onLoad: () -> Unit) {
    val u = m.u
    val dates = DeviceDates.current
    val when_ = dates?.shortDateTime(row.savedAtMillis).orEmpty()
    val size = GameInfoDetails.sizeLabel(row.sizeBytes)
    Spacer(Modifier.height(u * 2))
    OptionListWindow(m, Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = u * 2, vertical = u * 2),
        ) {
            Column(Modifier.weight(1f)) {
                GbaText(row.name, OptionColors.label, OptionColors.labelShadow, m, maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GbaText(
                        if (when_.isEmpty()) size else "$when_ · $size",
                        OptionColors.muted, OptionColors.mutedShadow, small, maxLines = 1,
                    )
                    if (row.current) {
                        Spacer(Modifier.width(u * 3))
                        OptionBadge(tr("CURRENT"), small)
                    }
                }
                // A file the game has no way to load says so where the button would be, so a listed row never reads as missed.
                if (row.load == SaveFiles.Row.Load.NONE) {
                    GbaText(
                        tr("THE GAME WON'T LOAD THIS FILE"), OptionColors.muted, OptionColors.mutedShadow, small, maxLines = 2,
                        modifier = Modifier.padding(top = u),
                    )
                }
            }
            Spacer(Modifier.width(u * 3))
            when (row.load) {
                SaveFiles.Row.Load.SLOT -> OptionButton(tr("LOAD"), small, onClick = onLoad, enabled = enabled, rainbow = false)
                SaveFiles.Row.Load.RESTART -> OptionButton(tr("RESTART"), small, onClick = onLoad, enabled = enabled, rainbow = false)
                SaveFiles.Row.Load.NONE -> Unit
            }
        }
    }
}

/** How long a list read stands before it's read again for a save the game made by itself. */
private const val REREAD_MS = 5_000L

/** The line under SAVE: the file it writes, the refusal, that it's writing or loading, or what came of it. */
private fun statusLine(
    blocked: SaveFiles.Blocked?, saving: Boolean, loading: Boolean, last: SaveFiles.Result?, savingTo: String?,
): String = when {
    saving -> tr("SAVING…")
    loading -> tr("LOADING…")
    // A reason that holds right now is the answer, not what the last attempt came to: with the pause menu open after a
    // field save the line said "SAVED TO File A.rxdata" while SAVE was disabled (seen on the emulator).
    last is SaveFiles.Result.Refused -> last.why?.let { SaveFiles.blockedText(it) } ?: tr("NOT NOW: TRY AGAIN")
    blocked != null -> SaveFiles.blockedText(blocked)
    last is SaveFiles.Result.Saved -> tr("SAVED TO {0}", last.name)
    last is SaveFiles.Result.Loaded -> tr("LOADED {0}", last.name)
    last is SaveFiles.Result.Failed -> tr("THE SAVE FAILED")
    last is SaveFiles.Result.LoadFailed -> tr("THE GAME COULDN'T LOAD IT")
    last is SaveFiles.Result.NotLoadable -> tr("THE GAME WON'T LOAD THIS FILE")
    last is SaveFiles.Result.Unavailable -> tr("THIS GAME CAN'T SAVE")
    savingTo != null -> tr("SAVES TO {0}", savingTo)
    else -> tr("SAVES TO THE GAME'S OWN FILE")
}
