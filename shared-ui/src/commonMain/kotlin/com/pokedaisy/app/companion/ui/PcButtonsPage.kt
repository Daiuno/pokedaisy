package com.pokedaisy.app.companion.ui

import com.pokedaisy.app.companion.PcAction
import com.pokedaisy.app.companion.PcButtons
import com.pokedaisy.app.companion.PcPadButton
import com.pokedaisy.app.companion.i18n.tk

/**
 * SETTINGS > CONTROLS > PC GAME BUTTONS, the same on both screens: a row per controller button with what it does in a
 * PC fan game ([PcButtons]); a tap opens the screen's pick-list of [PcAction]s ([pick]), then RESET TO DEFAULTS.
 */
fun pcButtonRows(buttons: PcButtons, pick: (PcPadButton) -> Unit, reset: () -> Unit): List<SettingRow> =
    PcPadButton.entries.map { b ->
        val action = buttons.action(b)
        SettingRow(b.label, action.label, subtitle = action.hint, labelWeight = 0.4f) { pick(b) }
    } + SettingRow(tk("RESET TO DEFAULTS"), null, enabled = !buttons.isDefault) { reset() }

/** The pick-list's labels, in the order it shows them. */
fun pcActionLabels(): List<String> = PcAction.entries.map { it.label }

/** [buttons] with [button] set to the action labelled [label] (a [pcActionLabels] entry). */
fun pcButtonsPicked(buttons: PcButtons, button: PcPadButton, label: String): PcButtons =
    PcAction.entries.firstOrNull { it.label == label }?.let { buttons.with(button, it) } ?: buttons

/** The CONTROLS row's NEW tag. */
fun pcButtonsBadge(): String? = com.pokedaisy.app.companion.NewFeatures.badge(com.pokedaisy.app.companion.NewFeatures.PC_BUTTONS)
