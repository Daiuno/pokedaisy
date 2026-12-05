package com.pokedaisy.app.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pokedaisy.app.companion.Spoilers
import com.pokedaisy.app.companion.data.CoachPlan
import com.pokedaisy.app.companion.data.CoachVerdict
import com.pokedaisy.app.companion.data.MonView
import com.pokedaisy.app.companion.data.TurnOrder
import com.pokedaisy.app.companion.data.TurnOutcome
import com.pokedaisy.app.companion.data.coachPlan
import com.pokedaisy.app.companion.data.foeThreat
import com.pokedaisy.app.companion.data.moveWhatIf
import com.pokedaisy.app.companion.data.switchRank
import com.pokedaisy.app.companion.data.turnOrder
import com.pokedaisy.app.companion.i18n.tr

/*
 * ONE-TAP MOVES with BATTLE HINTS against a single foe: what the battle numbers say, on the one page that also acts.
 * A strip over the moves (who moves first, the foe's hardest hit on you, the coach's plan), each move card's turn result
 * without holding (KO FIRST / YOU SURVIVE / MAY FAINT / FAINTS), and the party's better switch-in on POKéMON.
 * SPOILERS keeps the foe's Speed and moves out of all of it, as INFO does.
 */

/** What the strip and the cards show for [you] against [foe]; nothing where BATTLE HINTS is off or a side is unread. */
internal class OneTapNumbers(
    /** Who moves first; null where the foe's Speed is hidden or unread. */
    val order: TurnOrder?,
    /** The foe's hardest hit on you, in words ("40-47% 3HKO"); null where its moves are hidden or unread. */
    val threat: String?,
    /** The coach's line; null where the numbers can't pick a move. */
    val coach: String?,
    /** Each move's turn result, by place (null = nothing to say). */
    val outcomes: List<TurnOutcome?>,
    /** A party Pokémon that does better than staying in, for POKéMON; null where staying in is as good. */
    val switchTo: MonView?,
) {
}

@Composable
internal fun rememberOneTapNumbers(you: MonView?, foe: MonView?, party: List<MonView>, active: List<MonView>, showHints: Boolean): OneTapNumbers? =
    remember(you, foe, party, active, showHints, Spoilers.hiding) {
        if (!showHints || you == null || foe == null || gen1Buttons) null else oneTapNumbers(you, foe, party, active)
    }

internal fun oneTapNumbers(you: MonView, foe: MonView, party: List<MonView>, active: List<MonView>): OneTapNumbers {
    // SPOILERS: the foe's moves and Speed stay hidden, so no threat, no turn order, and a plan from your side only.
    val seen = foeForPreview(foe)
    val order = if (Spoilers.hiding) null else turnOrder(you, foe)
    val threat = foeThreat(seen, you)?.second?.takeIf { it.maxPct > 0 }?.let { damageWords(it) }
    val plan = coachPlan(you, seen)
    // The party's best is a switch only when it beats staying in on the same race (staying takes no free hit).
    val stay = switchRank(you, seen, staying = true)
    val switchTo = party.filter { canSendIn(it, active) }
        .mapNotNull { m -> switchRank(m, seen)?.let { m to it } }
        .maxByOrNull { it.second }
        ?.takeIf { (_, r) -> r.tier >= 2 && (stay == null || r > stay) }?.first
    // SPOILERS: a turn result is the foe's moves and Speed (KO FIRST says who's faster), so none.
    val outcomes = if (Spoilers.hiding) emptyList() else you.moves.map { mv -> if (mv.pp > 0) moveWhatIf(you, seen, mv)?.outcome else null }
    return OneTapNumbers(order, threat, plan?.let { coachWords(it, switchTo) }, outcomes, switchTo)
}

/** [plan] in words: which move, how many hits, and who wins the race; a losing race names the better switch-in. */
internal fun coachWords(plan: CoachPlan, switchTo: MonView? = null): String {
    val line = coachLine(plan, switchTo)
    // A plan that rests on a move that can miss says how often it hits.
    return if (plan.accuracy < 100 && plan.verdict != CoachVerdict.LOSES) "$line ${tr("It hits {0}% of the time.", plan.accuracy)}" else line
}

private fun coachLine(plan: CoachPlan, switchTo: MonView?): String {
    val move = plan.move
    // SPOILERS: who's faster is the foe's Speed, which INFO keeps hidden; the plan says only that it can knock it out.
    if (Spoilers.hiding && plan.verdict == CoachVerdict.KO_NOW) return tr("{0} can knock it out in one hit.", move)
    return when (plan.verdict) {
        CoachVerdict.KO_NOW -> tr("{0} knocks it out before it can move.", move)
        CoachVerdict.WINS -> if (plan.hits == 1) tr("{0} knocks it out, and it can't beat you first.", move)
            else tr("{0} wins: {1} hits, it needs {2} on you.", move, plan.hits, plan.foeHits ?: 0)
        CoachVerdict.LOSES -> switchTo?.let { tr("Careful: it beats you first. {0} would do better.", it.shownName) }
            ?: tr("Careful: it beats you before {0} does. Think about switching.", move)
        CoachVerdict.CLOSE -> tr("{0} in {1} hits, it needs {2}: a close race.", move, plan.hits, plan.foeHits ?: 0)
        CoachVerdict.UNKNOWN -> if (plan.hits == 1) tr("{0} can knock it out in one hit.", move)
            else tr("{0} is your best hit: {1} hits to knock it out.", move, plan.hits)
    }
}

/** BATTLE COCKPIT's coach line, in the party balls' row at the top of the action menu (one or two lines). */
@Composable
internal fun CoachRow(text: String, modifier: Modifier = Modifier) {
    val m = rememberGbaTextMetrics(1f)
    OptionListWindow(m, modifier.fillMaxWidth().heightIn(min = 34.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.u * 4)) {
            CoachBulb(OptionColors.labelShadow, m)
            GbaText(text, OptionColors.label, OptionColors.labelShadow, m, maxLines = 2)
        }
    }
}

/** The coach line's mark: SUGGESTIONS' light bulb, lit, so the line reads as advice and not the game's own text. */
@Composable
internal fun CoachBulb(shadow: Color, m: GbaTextMetrics, cell: Dp = m.u) =
    ShadowedPixelIcon(PixelIcons.bulb, CoachBulbLit, shadow, m, cell = cell)

private val CoachBulbLit = Color(0xFFF8C800)

/** The strip over BATTLE COCKPIT's cards: who moves first and the foe's hardest hit (the coach's line is at the top). */
@Composable
internal fun OneTapStrip(n: OneTapNumbers, modifier: Modifier = Modifier) {
    val m = rememberGbaTextMetrics(1f)
    OptionListWindow(m, modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.u * 3)) {
            when (n.order) {
                TurnOrder.YOU_FIRST -> VerdictPill(tr("YOU MOVE FIRST"), verdictColor(200))
                TurnOrder.FOE_FIRST -> VerdictPill(tr("IT MOVES FIRST"), verdictColor(50))
                TurnOrder.TIE -> VerdictPill(tr("SPEED TIE"), VerdictGrey)
                null -> {}
            }
            n.threat?.let { GbaText(tr("ITS BEST HIT ON YOU {0}", it), OptionColors.value, OptionColors.valueShadow, m) }
        }
    }
}

/** The strip only where the cards keep their room: a pane as tall as the Thor's (280 dp; the Duo Lite's is 236), never a short companion. */
internal fun stripShown(n: OneTapNumbers?, room: androidx.compose.ui.unit.Dp, short: Boolean): Boolean =
    n != null && (n.order != null || n.threat != null) && !short && room >= STRIP_ROOM

private val STRIP_ROOM = 260.dp

/** A move card's turn result tag ([moveWhatIf]'s), short for the card: KO FIRST / SAFE / MAY FAINT / FAINTS. */
@Composable
internal fun OutcomeTag(o: TurnOutcome) = VerdictPill(outcomeTagWords(o), outcomeColor(o))

internal fun outcomeTagWords(o: TurnOutcome): String = if (o == TurnOutcome.SURVIVE) tr("SAFE") else outcomeWords(o, switching = false)
