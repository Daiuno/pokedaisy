package com.pokedaisy.app.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pokedaisy.app.companion.i18n.tr

/** ADD A PC GAME (the app's PcLibrary.import) as its window shows it: [working] 0..1 while it unpacks, then [title] or [error]. */
class PcImportView(val working: Float? = null, val title: String? = null, val error: String? = null)

/** ADD A PC GAME's window: the game's archive unpacking, then PLAY (or what went wrong). CANCEL stops it. */
@Composable
fun PcImportWindow(view: PcImportView, m: GbaTextMetrics, small: GbaTextMetrics, onPlay: () -> Unit, onClose: () -> Unit) {
    val busy = view.working != null
    OptionOverlay(onDismiss = { if (!busy) onClose() }, modifier = Modifier.widthIn(max = 620.dp)) {
        Column {
            OptionTitleWindow(tr("ADD A PC GAME"), m, onBack = onClose.takeIf { !busy })
            Spacer(Modifier.height(m.u * 4))
            OptionListWindow(m, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = m.u * 6, vertical = m.u * 2)) {
                    when {
                        busy -> {
                            GbaText(tr("Putting the game in place… {0}%", ((view.working ?: 0f) * 100).toInt()), OptionColors.label, OptionColors.labelShadow, m)
                            Spacer(Modifier.height(m.u * 3))
                            SetupProgressBar(view.working ?: 0f, m)
                            Spacer(Modifier.height(m.u * 3))
                            GbaText(tr("A big game takes a few minutes. Keep PokéDaisy open meanwhile."), OptionColors.label, OptionColors.labelShadow, small, maxLines = Int.MAX_VALUE)
                        }
                        view.error != null ->
                            GbaText(view.error, OptionColors.value, OptionColors.valueShadow, small, maxLines = Int.MAX_VALUE)
                        else ->
                            GbaText(tr("{0} is in your library now.", view.title.orEmpty()), OptionColors.label, OptionColors.labelShadow, small, maxLines = Int.MAX_VALUE)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = m.u * 6, bottom = m.u * 2),
                        horizontalArrangement = Arrangement.spacedBy(m.u * 4),
                    ) {
                        when {
                            busy -> OptionButton(tr("CANCEL"), m, modifier = Modifier.weight(1f), onClick = onClose)
                            view.error != null -> OptionButton(tr("OK"), m, emphasis = true, modifier = Modifier.weight(1f), onClick = onClose)
                            else -> {
                                OptionButton(tr("OK"), m, modifier = Modifier.weight(1f), onClick = onClose)
                                OptionButton(tr("PLAY"), m, emphasis = true, modifier = Modifier.weight(1f), onClick = onPlay)
                            }
                        }
                    }
                }
            }
        }
    }
}
