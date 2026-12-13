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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pokedaisy.app.GameInfoDetails
import com.pokedaisy.app.companion.SaveFiles
import com.pokedaisy.app.companion.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * A PC game's SAVES tab, in the SETTINGS tab's OPTION-screen language (white title window, grey framed list windows,
 * grey / red pixel text) straight over the game's backdrop: the game's own save files and the host's backups, and one SAVE
 * key for the game's own save routine.
 *
 * A save is the game's file, never a snapshot of the emulated memory, so LOAD is a restore followed by a restart into the
 * game's own Continue: the screen asks first ([OptionConfirm]) and never loads on a stray tap.
 *
 * [tick] is the snapshot's frame counter: the list is read again on the IO dispatcher whenever it changes (a save the game
 * made by itself, an automatic one, shows up without leaving the tab), never on the UI thread.
 */
@Composable
fun SaveFilesScreen(saves: SaveFiles?, tick: Long, initialRows: List<SaveFiles.Row>? = null) {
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
    // Listing stats a handful of files: off the UI thread, once on the way in and again whenever the sample ticks.
    // (initialRows lets a screenshot show the list before a single file has been read.)
    var rows by remember(saves) { mutableStateOf(initialRows) }
    LaunchedEffect(saves, tick) {
        rows = withContext(Dispatchers.IO) { saves.list() }
    }
    var confirm by remember(saves) { mutableStateOf<SaveFiles.Row?>(null) }
    val blocked = saves.blocked
    val saving = saves.saving
    val last = saves.last
    val listed = rows

    confirm?.let { row ->
        OptionConfirm(
            title = tr("LOAD SAVE"),
            message = tr("The game restarts and continues from this save. Your current saves are kept in the backups folder."),
            confirmLabel = tr("LOAD"),
            m = m,
            onConfirm = { confirm = null; if (!saving) saves.requestLoad(row.id) },
            onDismiss = { confirm = null },
        )
    }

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
                        enabled = blocked == null && !saving,
                        emphasis = true, rainbow = false, focusStart = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(m.u * 3))
                }
                Spacer(Modifier.height(m.u * 2))
                GbaText(
                    statusLine(blocked, saving, last, saves.savingTo),
                    if (saving || last != null) OptionColors.value else if (blocked != null) OptionColors.muted else OptionColors.label,
                    if (saving || last != null) OptionColors.valueShadow else OptionColors.labelShadow,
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
                    SaveRow(row, m, small, enabled = !saving, onLoad = { confirm = row })
                }
            }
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
            }
            Spacer(Modifier.width(u * 3))
            OptionButton(tr("LOAD"), small, onClick = onLoad, enabled = enabled, rainbow = false)
        }
    }
}

/** The line under SAVE: the file it writes, the refusal, that it's writing, or what came of it. */
private fun statusLine(blocked: SaveFiles.Blocked?, saving: Boolean, last: SaveFiles.Result?, savingTo: String?): String = when {
    saving -> tr("SAVING…")
    last is SaveFiles.Result.Saved -> tr("SAVED TO {0}", last.name)
    last is SaveFiles.Result.Refused -> last.why?.let { SaveFiles.blockedText(it) } ?: tr("NOT NOW: TRY AGAIN")
    last is SaveFiles.Result.Failed -> tr("THE SAVE FAILED")
    last is SaveFiles.Result.Unavailable -> tr("THIS GAME CAN'T SAVE")
    blocked != null -> SaveFiles.blockedText(blocked)
    savingTo != null -> tr("SAVES TO {0}", savingTo)
    else -> tr("SAVES TO THE GAME'S OWN FILE")
}
