package com.pokedaisy.app.companion.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.pokedaisy.app.Prefs
import com.pokedaisy.app.companion.i18n.tk
import com.pokedaisy.app.companion.i18n.tr
import com.pokedaisy.app.companion.kits.GameKit
import com.pokedaisy.app.companion.kits.GameKitRegistry
import com.pokedaisy.app.companion.kits.GameKitStore
import com.pokedaisy.app.companion.kits.KitError
import com.pokedaisy.app.companion.kits.KitPackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Platform hooks for [GameKitsPage]: preferences, version, file storage, and system file picker. */
interface GameKitsHost {
    val prefs: Prefs
    val appVersion: String
    fun list(): List<GameKitStore.Stored>
    fun add(files: Map<String, ByteArray>): GameKit
    fun delete(id: String)
    fun setOff(id: String, off: Boolean)
    fun pick()
}

/**
 * Settings > LIBRARY > GAME KITS (docs/plans/game-kits.md): the kept kits, each OFFICIAL / ON / OFF / CAN'T READ,
 * ADD A GAME KIT (after the one-time notice that kits are other people's), and a kit's own window (TURN OFF / ON,
 * DELETE). Imports run off the UI thread.
 */
class GameKitsPage(private val host: GameKitsHost) {
    private val ui = CoroutineScope(Dispatchers.Main)
    private var work: Job? = null
    private var revision by mutableIntStateOf(0)
    private var notice by mutableStateOf<Pair<String, String>?>(null)
    private var asking by mutableStateOf(false)
    private var open by mutableStateOf<String?>(null)
    private var deleting by mutableStateOf<String?>(null)

    /** A kit read and checked, waiting on ADD (what it is, who made it, and the notice the first time). */
    private class Offer(val files: Map<String, ByteArray>, val kit: GameKit)
    private var offer by mutableStateOf<Offer?>(null)

    /** The row on LIBRARY's page: how many kits are on. */
    fun value(): String {
        @Suppress("UNUSED_EXPRESSION") revision
        val n = GameKitRegistry.kits.size
        return if (n == 0) tk("NONE") else n.toString()
    }

    /** Re-reads the list (e.g. after background official kit sync). */
    fun refresh() {
        revision++
    }

    /** ADD A GAME KIT: the notice first (once), then the file picker. */
    fun add() {
        if (host.prefs.gameKitsNoticeSeen) host.pick() else asking = true
    }

    /** Reads a kit's unzipped files off the UI thread, then offers it for confirmation. */
    fun read(files: () -> Map<String, ByteArray>) {
        work?.cancel()
        work = ui.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val f = files()
                    Offer(f, KitPackage.read(f, host.appVersion)) to null
                } catch (e: KitError) {
                    null to (tk("THAT KIT CAN'T BE ADDED") to (e.message ?: ""))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null to (tk("THAT KIT CAN'T BE ADDED") to tr("That file couldn't be read"))
                }
            }
            offer = result.first
            notice = result.second
        }
    }

    fun close() {
        work?.cancel()
        work = null
    }

    private fun keep(o: Offer) {
        work?.cancel()
        work = ui.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val kit = host.add(o.files)
                    tk("KIT ADDED") to tr(
                        "{0} by {1}, for {2}. Its game reads with it from its next start.",
                        kit.info.name, kit.info.author, kit.game.title,
                    )
                } catch (e: KitError) {
                    tk("THAT KIT CAN'T BE ADDED") to (e.message ?: "")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    tk("THAT KIT CAN'T BE ADDED") to tr("That file couldn't be read")
                }
            }
            notice = result
            revision++
        }
    }

    @Composable
    fun Screen(m: GbaTextMetrics, small: GbaTextMetrics) {
        @Suppress("UNUSED_EXPRESSION") revision
        val kits = remember(revision) { host.list() }
        val prefs = host.prefs
        Column(Modifier.fillMaxWidth()) {
            PageHint(
                tr("A game kit teaches PokéDaisy a game it doesn't support yet. Kits are made by other players: add only kits you trust. OFFICIAL kits are ours."),
                m, small,
            )
            OptionListWindow(m, Modifier.fillMaxWidth().weight(1f, fill = false)) {
                if (kits.isEmpty()) {
                    GbaText(
                        tr("NO GAME KITS"), OptionColors.muted, OptionColors.mutedShadow, m,
                        modifier = Modifier.padding(horizontal = m.u * 8, vertical = m.u * 4),
                    )
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        kits.forEachIndexed { i, k ->
                            val kit = k.kit
                            OptionLine(
                                kit?.info?.name ?: k.id,
                                when {
                                    kit == null -> tk("CAN'T READ")
                                    k.off -> tk("OFF")
                                    kit.official -> tk("OFFICIAL")
                                    else -> tk("ON")
                                },
                                selected = false, m, labelWeight = 0.7f, divider = i < kits.lastIndex,
                                subtitle = kit?.let { tr("{0} by {1}", it.game.title, it.info.author) } ?: k.error,
                            ) { open = k.id }
                        }
                    }
                }
            }
            Spacer(Modifier.height(m.u * 4))
            Row {
                // OFFICIAL KITS: our signed kits fetched now and then, or not at all.
                OptionButton(tr("OFFICIAL KITS: {0}", if (prefs.officialKitsAuto) tk("AUTO") else tk("OFF")), m, onClick = {
                    prefs.officialKitsAuto = !prefs.officialKitsAuto
                    if (prefs.officialKitsAuto) prefs.officialKitsCheckedAt = 0L
                    revision++
                })
                Spacer(Modifier.weight(1f))
                OptionButton(tk("ADD A GAME KIT"), m, onClick = { add() })
            }
        }
    }

    @Composable
    fun Dialogs(m: GbaTextMetrics) {
        val prefs = host.prefs
        if (asking) {
            OptionConfirm(
                title = tk("GAME KITS"),
                message = tr("Game kits are made by other people. PokéDaisy doesn't make, check, host or support them, and isn't responsible for what they do or hold. Add only kits you trust and have the right to use. A game played with a kit isn't a supported game: report its problems to the kit's author."),
                confirmLabel = tk("I UNDERSTAND"),
                m = m,
                onDismiss = { asking = false },
                onConfirm = { asking = false; prefs.gameKitsNoticeSeen = true; host.pick() },
            )
        }
        open?.let { id ->
            val k = remember(id, revision) { host.list().firstOrNull { it.id == id } }
            val kit = k?.kit
            if (k == null) open = null else OptionConfirm(
                title = kit?.info?.name ?: id,
                message = if (kit == null) (k.error ?: "") else listOfNotNull(
                    tr("For {0}{1}", kit.game.title, kit.game.gameVersion?.let { " ($it)" } ?: ""),
                    tr("By {0}, version {1}", kit.info.author, kit.info.version.toString()),
                    if (kit.official) tr("An official kit, signed by PokéDaisy.") else tr("Made by its author, not by PokéDaisy."),
                ).joinToString("\n"),
                confirmLabel = if (kit == null) tk("DELETE") else if (k.off) tk("TURN ON") else tk("TURN OFF"),
                m = m,
                cancelLabel = if (kit == null) tk("CLOSE") else tk("DELETE"),
                onDismiss = { open = null },
                onCancel = { if (kit == null) open = null else { open = null; deleting = id } },
                onConfirm = {
                    open = null
                    if (kit == null) deleting = id else { host.setOff(id, !k.off); revision++ }
                },
            )
        }
        deleting?.let { id ->
            OptionConfirm(
                title = tk("DELETE THIS KIT?"),
                message = tr("Its game goes back to how PokéDaisy reads it without the kit."),
                confirmLabel = tk("DELETE"),
                m = m,
                onDismiss = { deleting = null },
                onConfirm = { deleting = null; host.delete(id); revision++ },
            )
        }
        offer?.let { o ->
            val k = o.kit
            OptionConfirm(
                title = tk("ADD THIS KIT?"),
                message = listOfNotNull(
                    tr("{0} by {1}, for {2}.", k.info.name, k.info.author, k.game.title),
                    if (k.official) tr("An official kit, signed by PokéDaisy.") else tr("Made by its author, not by PokéDaisy."),
                    // Opened from a file, the one-time notice is here (the picker showed it before picking).
                    if (prefs.gameKitsNoticeSeen || k.official) null else tr("Game kits are made by other people. PokéDaisy doesn't make, check, host or support them, and isn't responsible for what they do or hold. Add only kits you trust and have the right to use. A game played with a kit isn't a supported game: report its problems to the kit's author."),
                ).joinToString("\n\n"),
                confirmLabel = tk("ADD"),
                m = m,
                onDismiss = { offer = null },
                onConfirm = { offer = null; prefs.gameKitsNoticeSeen = true; keep(o) },
            )
        }
        notice?.let { (title, message) ->
            OptionConfirm(title, message, tk("OK"), m, onConfirm = { notice = null }, onDismiss = { notice = null }, cancelLabel = null)
        }
    }
}
