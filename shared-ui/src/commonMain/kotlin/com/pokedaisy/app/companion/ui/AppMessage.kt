package com.pokedaisy.app.companion.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A short message over a screen, where Android would show a toast (the ZOOM step, a DS LAYOUT's name, "Library refreshed:
 * ..."): the app's white title window ([OptionTitleWindow]'s frame and fill) with the text in FONT TYPE's font, so it follows
 * THEME, VIEW, DARK MODE and a game's colours like every other window; MODERN floats it on its soft shadow. Up to four
 * lines, at most [maxWidth] wide.
 *
 * Hosted by the game's stage (PokeDaisyActivity's `showHud`) and by the other screens' `AppToast`: a system toast can't
 * take the app's font.
 */
@Composable
fun AppMessage(text: String, modifier: Modifier = Modifier, maxWidth: Dp = 420.dp) {
    val m = rememberGbaTextMetrics(1f)
    val u = m.u
    Box(
        modifier
            .widthIn(max = maxWidth)
            .drawBehind {
                val r = 2 * u.toPx()
                if (modernView) CompanionSkins.MODERN.dropShadow?.let { drawSoftShadow(it, r) }
                drawLayeredBox(OptionColors.headerLayers.inPx(u.toPx()), OptionColors.headerFill, radius = r)
            }
            .padding(horizontal = u * 10, vertical = u * 5),
    ) {
        // KeepCaps: the caller's sentence as written (MODERN's sentence case would lower "ZOOM" and the setting names).
        KeepCaps { GbaText(text, OptionColors.headerText, OptionColors.headerShadow, m, maxLines = 4) }
    }
}
