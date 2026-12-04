package com.pokedaisy.app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pokedaisy.app.companion.BattleInput
import com.pokedaisy.app.companion.Spoilers
import com.pokedaisy.app.companion.data.BATTLE_INPUT_ACTION_SELECT
import com.pokedaisy.app.companion.data.BATTLE_INPUT_MOVE_SELECT
import com.pokedaisy.app.companion.data.CoachPlan
import com.pokedaisy.app.companion.data.CoachVerdict
import com.pokedaisy.app.companion.data.DamageRange
import com.pokedaisy.app.companion.data.MonView
import com.pokedaisy.app.companion.data.MoveView
import com.pokedaisy.app.companion.i18n.tr
import com.pokedaisy.app.companion.ui.theme.AppColors

/** BATTLE COCKPIT's two looks: BATTLE STYLE's GEN 4 (HeartGold's cards and keys) or GEN 5 (Black's charcoal plates). */
internal enum class CockpitLook { GEN4, GEN5 }

/**
 * BATTLE COCKPIT (SETTINGS > BATTLE, [com.pokedaisy.app.Prefs.battleCockpit]): the BATTLE tab's menu as one page, top to
 * bottom the foe's card (who moves first, its best hit on you), your four moves with their numbers (a tap uses one, a
 * hold previews it over the foe's card), a plan in one line, the keys (BAG / RUN / POKéMON, LAST BALL and UNDO where on)
 * and the FOE TEAM with INFO. [CockpitLayouts] decides what fits; BATTLE HINTS off leaves the facts alone (HP, types,
 * power, PP). The game's other screens (party, bag, target) stay [BattleControlsScreen]'s / [Gen5BattleControls]'.
 */
@Composable
internal fun BattleCockpitPage(
    you: MonView?,
    foe: MonView?,
    battleInput: BattleInput?,
    battleInputState: Int,
    busy: Boolean,
    showHints: Boolean,
    battleInfo: Boolean,
    look: CockpitLook,
    foeParty: List<MonView>,
    seenFoes: Set<Int>,
    onSelectFoe: (Int) -> Unit,
    /** POKéMON opens the companion's party pane; null = the game's own (HIDE BATTLE MENU, or no switch read). */
    onPokemon: (() -> Unit)?,
    onShowInfo: () -> Unit,
    modifier: Modifier = Modifier,
    /** Hold to preview's card as if move [previewHeld] were held (screenshot tests). */
    previewHeld: Int? = null,
) {
    val m = rememberGbaTextMetrics()
    val small = rememberGbaTextMetrics(1f)
    val u = m.u
    val action = battleInputState == BATTLE_INPUT_ACTION_SELECT
    val moveMenu = battleInputState == BATTLE_INPUT_MOVE_SELECT
    val enabled = battleInput != null && !busy
    // The game's own FIGHT is open (a real button): B / BACK closes it, as the move grid's CANCEL does.
    CompanionBackHandler(enabled = moveMenu && enabled) { battleInput?.back() }
    val cursor = rememberBattleCursor(battleInput).takeIf { !busy } ?: -1
    // The action menu's cursor on FIGHT frames the moves (they're FIGHT here); on the game's move menu it's a move.
    val gridLit = action && cursor == 0
    val moveCursor = if (moveMenu) cursor else -1
    val keyCursor = if (action) cursor else -1
    val numbers = showHints && you != null && foe != null
    val moves = you?.moves.orEmpty()
    val (damage, best) = rememberMoveNumbers(moves, you, foe, showHints)
    val plan = remember(you, foe, numbers, Spoilers.hiding) {
        if (numbers) com.pokedaisy.app.companion.data.coachPlan(you!!, foeForPreview(foe!!)) else null
    }
    val held = rememberHeldRow()
    val shown = (held.value ?: previewHeld)?.takeIf { numbers }
    val hasTeam = foeParty.isNotEmpty() || battleInfo
    BoxWithConstraints(modifier.fillMaxSize()) {
        val text = CockpitLayouts.Text(line = m.lineHeight / u, small = small.lineHeight / u)
        val w = maxWidth / u
        val h = maxHeight / u
        val short = LocalShortCompanion.current
        val l = remember(w, h, text, numbers, hasTeam, short) { CockpitLayouts.layout(w, h, text, numbers, hasTeam, short) }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(u * CockpitLayouts.GAP)) {
            // The foe's card, and the held move's what-if over it.
            Box(Modifier.fillMaxWidth().height(u * l.foeH)) {
                if (foe != null) CockpitFoeCard(you, foe, l, showHints, look, m, small, Modifier.fillMaxSize())
                if (shown != null) MoveWhatIfCard(moves, shown, you!!, foe!!, m, Modifier.fillMaxSize())
            }
            CockpitMoves(
                moves, battleInput, busy, showHints, look, l, damage, best, moveCursor, gridLit, held, numbers, shown,
                enabled = enabled && (action || moveMenu), m = m,
                modifier = Modifier.fillMaxWidth().height(u * l.gridH),
            )
            if (l.coach) CockpitCoach(plan, look, small, Modifier.fillMaxWidth().height(u * l.coachH))
            CockpitKeys(battleInput, enabled && action, keyCursor, look, onPokemon, u, Modifier.fillMaxWidth().height(u * l.keysH))
            if (l.team) CockpitTeam(foeParty, seenFoes, battleInfo, small, m, onSelectFoe, onShowInfo, Modifier.fillMaxWidth().height(u * l.teamH))
        }
    }
}

/** The foe's card: [BattlerCard] (its picture where [CockpitLayouts.Layout.foePicture]), then the threat line. */
@Composable
private fun CockpitFoeCard(
    you: MonView?, foe: MonView, l: CockpitLayouts.Layout, showHints: Boolean, look: CockpitLook,
    m: GbaTextMetrics, small: GbaTextMetrics, modifier: Modifier,
) {
    val u = m.u
    val order = if (you != null) infoTurnOrder(listOf(you), listOf(foe), showHints) else null
    CockpitPanel(look, u, modifier) {
        Column(Modifier.fillMaxSize().padding(horizontal = u * 4, vertical = u * 2), verticalArrangement = Arrangement.SpaceBetween) {
            BattlerCard(foe, compact = !l.foePicture, side = "FOE", state = "", m = m, small = small, threats = emptyList(), order = order)
            if (l.threat && you != null) {
                val line = remember(you, foe, Spoilers.hiding) { threatLine(you, foe) }
                if (line.isNotEmpty()) GbaText(line, OptionColors.muted, OptionColors.mutedShadow, small)
            }
        }
    }
}

/** "SPEED 18 VS YOUR 27  ITS BEST HIT ON YOU 46-54% 2HKO": what the foe can do, kept from the player under SPOILERS. */
private fun threatLine(you: MonView, foe: MonView): String {
    if (Spoilers.hiding) return ""
    val parts = mutableListOf<String>()
    val a = foe.battleStats?.getOrNull(2)?.takeIf { it > 0 }
    val b = you.battleStats?.getOrNull(2)?.takeIf { it > 0 }
    if (a != null && b != null) parts += tr("SPEED {0} VS YOUR {1}", a, b)
    com.pokedaisy.app.companion.data.foeThreat(foe, you)?.let { (_, d) -> if (d.maxPct > 0) parts += tr("ITS BEST HIT ON YOU {0}", damageWords(d)) }
    return parts.joinToString("   ")
}

/** The four moves: a 2 x 2 or one a row ([CockpitLayouts]), each with its numbers and a bar of the foe's HP it takes. */
@Composable
private fun CockpitMoves(
    moves: List<MoveView>, battleInput: BattleInput?, busy: Boolean, showHints: Boolean, look: CockpitLook,
    l: CockpitLayouts.Layout, damage: List<DamageRange?>, best: Int?, moveCursor: Int, gridLit: Boolean,
    held: androidx.compose.runtime.MutableState<Int?>, numbers: Boolean, shown: Int?, enabled: Boolean, m: GbaTextMetrics,
    modifier: Modifier,
) {
    val u = m.u
    val gap = u * CockpitLayouts.GAP
    @Composable fun Move(i: Int, place: Modifier) {
        val mv = moves.getOrNull(i)
        // While one is held the others step back, so the held one is the one lit.
        val dim = shown != null && shown != i
        val cell = place.alpha(if (dim) 0.4f else 1f).holdRow(numbers && mv != null, i, held)
        val d = damage.getOrNull(i)
        when {
            look == CockpitLook.GEN5 -> Gen5MoveRow(
                mv, u, 0.dp, enabled && mv != null && mv.pp > 0, pressesGame = true, cursor = moveCursor == i, showHints = showHints,
                modifier = cell, damage = d, best = i == best,
            ) { battleInput?.selectMove(i) }
            l.columns == 1 -> CockpitMoveLine(mv, battleInput, i, busy, d, i == best, moveCursor == i, showHints, l.typeRow, m, cell)
            else -> Box(cell) {
                MoveCard(
                    mv, battleInput, i, busy, showHints, Modifier.fillMaxSize(), compact = l.rowH < 44f,
                    highlighted = moveCursor == i, damage = d, best = i == best,
                )
                if (d != null && mv != null) DamageBar(d, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = u * 8, end = u * 8, bottom = u * 5).height(u * 2))
            }
        }
    }
    Column(
        modifier.drawWithContent {
            drawContent()
            // FIGHT under the game's cursor (HIDE BATTLE MENU): the moves framed, as HeartGold frames its panel.
            if (gridLit) drawRect(SuggestGold, style = Stroke(u.toPx() * 2))
        },
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (l.columns == 2) for (row in 0..1) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (col in 0..1) Move(row * 2 + col, Modifier.weight(1f).fillMaxHeight())
        } else for (i in 0..3) Move(i, Modifier.fillMaxWidth().weight(1f))
    }
}

/**
 * A move one a row: its name, BEST and PP, then (with [typeLine]) its type, damage or PWR and the verdict - a narrow
 * pane's has the first line only, its damage beside the name - in the move card's type colour, a bar of the foe's HP
 * it takes along its foot.
 */
@Composable
private fun CockpitMoveLine(
    mv: MoveView?, battleInput: BattleInput?, i: Int, busy: Boolean, d: DamageRange?, best: Boolean, lit: Boolean,
    showHints: Boolean, typeLine: Boolean, m: GbaTextMetrics, modifier: Modifier,
) {
    if (mv == null) return BattlePlaceholder(modifier)
    val small = rememberGbaTextMetrics(1f)
    val u = m.u
    val frame = AppColors.typeColors[mv.type] ?: AppColors.slotFrame
    val ink = Color(0xFF383830)
    PlatinumButton(
        fill = frame, frame = androidx.compose.ui.graphics.lerp(frame, Color.Black, 0.5f), modifier = modifier,
        enabled = mv.pp > 0 && battleInput != null && !busy, battleButton = true, highlighted = lit,
        contentPadding = PaddingValues(horizontal = u * 2, vertical = u * 2), pressesGame = true, onClick = { battleInput?.selectMove(i) },
    ) {
        Box(Modifier.fillMaxSize().background(MoveCardFill)) {
            Column(Modifier.fillMaxSize().padding(horizontal = u * 4), verticalArrangement = Arrangement.SpaceEvenly) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GbaText(mv.name, ink, MoveTextShadow, m, Modifier.weight(1f))
                    if (best) { BestMoveTag(); Spacer(Modifier.width(u * 3)) }
                    if (!typeLine) { GbaText(d?.label ?: tr("PWR {0}", powerLabel(mv.power)), ink, MoveTextShadow, small); Spacer(Modifier.width(u * 4)) }
                    GbaText(tr("PP {0}", mv.pp), ink, MoveTextShadow, small)
                }
                if (typeLine) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 3)) {
                    TypeBadge(mv.type)
                    GbaText(d?.let { damageWords(it) } ?: tr("PWR {0}", powerLabel(mv.power)), if (d != null) ink else OptionColors.muted, MoveTextShadow, small, Modifier.weight(1f))
                    if (showHints && mv.power > 0) mv.vs.firstOrNull()?.let { v -> MultiplierChip(v.label, v.pct) }
                }
            }
            if (d != null) DamageBar(d, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = u * 2, vertical = u).height(u * 2))
        }
    }
}

/** How much of the foe's HP a move takes: solid to its lowest roll, faded to its highest, red once it knocks out. */
@Composable
private fun DamageBar(d: DamageRange, modifier: Modifier) {
    val color = when {
        d.knocksOut -> verdictColor(200)
        d.mayKnockOut -> SuggestGold
        else -> AppColors.hpColor(50, 100)
    }
    Box(
        modifier.drawBehind {
            drawRect(Color(0x55000000))
            val lo = (d.minPct.coerceIn(0, 100) / 100f) * size.width
            val hi = (d.maxPct.coerceIn(0, 100) / 100f) * size.width
            drawRect(color.copy(alpha = 0.45f), Offset(lo, 0f), Size(hi - lo, size.height))
            drawRect(color, Offset.Zero, Size(lo, size.height))
        },
    )
}

/** The plan in one line ([com.pokedaisy.app.companion.data.coachPlan]); nothing where there's no plan to give. */
@Composable
private fun CockpitCoach(plan: CoachPlan?, look: CockpitLook, small: GbaTextMetrics, modifier: Modifier) {
    val words = plan?.let { coachWords(it) } ?: return
    CockpitPanel(look, small.u, modifier) {
        Box(Modifier.fillMaxSize().padding(horizontal = small.u * 4), contentAlignment = Alignment.CenterStart) {
            val color = if (look == CockpitLook.GEN5) Color.White else OptionColors.label
            val shadow = if (look == CockpitLook.GEN5) Color(0xFF505050) else OptionColors.labelShadow
            GbaText(words, color, shadow, small)
        }
    }
}

/** [plan] in words: which move, how many hits, and who wins the race. */
internal fun coachWords(plan: CoachPlan): String {
    val move = plan.move
    // SPOILERS: who's faster is the foe's Speed, which INFO keeps hidden; the plan says only that it can knock it out.
    if (Spoilers.hiding && plan.verdict == CoachVerdict.KO_NOW) return tr("{0} can knock it out in one hit.", move)
    return when (plan.verdict) {
        CoachVerdict.KO_NOW -> tr("{0} knocks it out before it can move.", move)
        CoachVerdict.WINS -> if (plan.hits == 1) tr("{0} knocks it out, and it can't beat you first.", move)
            else tr("{0} wins: {1} hits, it needs {2} on you.", move, plan.hits, plan.foeHits ?: 0)
        CoachVerdict.LOSES -> tr("Careful: it beats you before {0} does. Think about switching.", move)
        CoachVerdict.CLOSE -> tr("{0} in {1} hits, it needs {2}: a close race.", move, plan.hits, plan.foeHits ?: 0)
        CoachVerdict.UNKNOWN -> if (plan.hits == 1) tr("{0} can knock it out in one hit.", move)
            else tr("{0} is your best hit: {1} hits to knock it out.", move, plan.hits)
    }
}

/** BAG / RUN / POKéMON in HeartGold's order left to right (the hidden menu's D-pad steers them so), LAST BALL and UNDO first. */
@Composable
private fun CockpitKeys(
    battleInput: BattleInput?, enabled: Boolean, cursor: Int, look: CockpitLook, onPokemon: (() -> Unit)?, u: Dp, modifier: Modifier,
) {
    val hasBag = com.pokedaisy.app.companion.data.battleHasBag
    val gap = u * CockpitLayouts.GAP
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
        battleInput?.lastBall?.let { ball -> LastBallButton(ball, enabled, Modifier.fillMaxHeight().aspectRatio(1f)) { battleInput.throwBall() } }
        battleInput?.undoTurns?.takeIf { it > 0 }?.let { n -> UndoTurnButton(n, enabled, Modifier.fillMaxHeight().aspectRatio(1f)) { battleInput.undoTurn() } }
        val pokemon = { onPokemon?.invoke() ?: battleInput?.selectAction(2) }
        if (look == CockpitLook.GEN5) {
            @Composable fun Key(word: Gen5Word, label: String, lit: Boolean, pressesGame: Boolean, onClick: () -> Unit) = Box(
                Modifier.weight(1f).fillMaxHeight().litFrame(lit, u),
            ) {
                Gen5ActionButton(word, label, iconH = 9999.dp, icon = {}, u = u, h = u * 1000, wordRoom = 0, enabled = enabled,
                    pressesGame = pressesGame, edge = 0.dp, modifier = Modifier.fillMaxSize(), onClick = onClick)
            }
            if (hasBag) Key(Gen5Word.BAG, tr("BAG"), cursor == 1, true) { battleInput?.selectAction(1) }
            Key(Gen5Word.RUN, tr("RUN"), cursor == 3, true) { battleInput?.selectAction(3) }
            Key(Gen5Word.POKEMON, tr("POKéMON"), cursor == 2, onPokemon == null) { pokemon() }
        } else {
            val side = PaddingValues(horizontal = 4.dp)
            val label = (u.value * 15).sp
            if (hasBag) PlatinumButton(
                fill = HgOrange, frame = HgOrangeLow, modifier = Modifier.weight(1f).fillMaxHeight(), enabled = enabled, battleButton = true,
                highlighted = cursor == 1, contentPadding = side, pressesGame = true, onClick = { battleInput?.selectAction(1) },
            ) { ButtonLabel(tr("BAG"), label, outlined = true) }
            PlatinumButton(
                fill = HgBlue, frame = HgBlueLow, modifier = Modifier.weight(1f).fillMaxHeight(), enabled = enabled, battleButton = true,
                highlighted = cursor == 3, contentPadding = side, pressesGame = true, onClick = { battleInput?.selectAction(3) },
            ) { ButtonLabel(tr("RUN"), label, outlined = true) }
            PlatinumButton(
                fill = HgGreen, frame = HgGreenLow, modifier = Modifier.weight(1f).fillMaxHeight(), enabled = enabled, battleButton = true,
                highlighted = cursor == 2, contentPadding = side, pressesGame = onPokemon == null, onClick = { pokemon() },
            ) { ButtonLabel(tr("POKéMON"), label, outlined = true) }
        }
    }
}

/** The game's cursor on a key that draws none of its own (GEN 5's plates): a gold frame round it. */
private fun Modifier.litFrame(lit: Boolean, u: Dp): Modifier =
    if (!lit) this else drawWithContent { drawContent(); drawRect(SuggestGold, style = Stroke(u.toPx() * 2)) }

/** The FOE TEAM (a trainer's party: balls till seen; a tap opens INFO on one) and INFO's key. */
@Composable
private fun CockpitTeam(
    foeParty: List<MonView>, seenFoes: Set<Int>, battleInfo: Boolean, small: GbaTextMetrics, m: GbaTextMetrics,
    onSelectFoe: (Int) -> Unit, onShowInfo: () -> Unit, modifier: Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.u * CockpitLayouts.GAP)) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (foeParty.isNotEmpty()) FoeTeamStrip(foeParty, seenFoes, shown = -1, small = small, onSelect = { i ->
                onSelectFoe(i)
                if (battleInfo) onShowInfo()
            })
        }
        if (battleInfo) OptionButton(tr("INFO"), small, onClick = onShowInfo, pixelIcon = PixelIcons.chevronRight)
    }
}

/** A panel behind the foe's card and the plan: the menus' list window (GEN 4) or a charcoal plate (GEN 5). */
@Composable
private fun CockpitPanel(look: CockpitLook, u: Dp, modifier: Modifier, content: @Composable () -> Unit) {
    if (look == CockpitLook.GEN5) Box(
        modifier.drawBehind {
            drawRect(Color.Black)
            val e = u.toPx()
            drawRect(Gen5PanelFill, Offset(e, e), Size(size.width - 2 * e, size.height - 2 * e))
        },
    ) { content() }
    else Box(modifier.background(OptionColors.listFill, PixelRoundedShape(u * 3))) { content() }
}

private val Gen5PanelFill = Color(0xFF2C2C30)

/**
 * BATTLE COCKPIT in a double battle: read-only (the game picks there). Both foes' cards side by side, your battler's
 * moves with what each does to the left and the right foe, a plan naming its target, the keys greyed and a note to
 * pick in the game. [player] is your side, [foes] theirs, left to right.
 */
@Composable
fun BattleCockpitDouble(player: List<MonView>, foes: List<MonView>, showHints: Boolean, modifier: Modifier = Modifier) {
    val m = rememberGbaTextMetrics()
    val small = rememberGbaTextMetrics(1f)
    val u = m.u
    var which by remember { mutableIntStateOf(0) }
    val you = player.getOrNull(which) ?: player.firstOrNull()
    val gap = u * CockpitLayouts.GAP
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            foes.take(2).forEachIndexed { i, foe ->
                CockpitPanel(CockpitLook.GEN4, u, Modifier.weight(1f)) {
                    Box(Modifier.padding(u * 3)) {
                        BattlerCard(foe, compact = true, side = if (i == 0) "L" else "R", state = "", m = m, small = small, threats = emptyList())
                    }
                }
            }
        }
        // Whose moves: your two battlers, by name.
        if (player.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            player.forEachIndexed { i, mon -> OptionButton(mon.shownName, small, onClick = { which = i }, emphasis = i == which) }
        }
        Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
            for (i in 0..3) {
                val mv = you?.moves?.getOrNull(i)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (mv == null) BattlePlaceholder(Modifier.fillMaxSize())
                    else DoubleMoveRow(mv, you, foes, showHints, m, small, Modifier.fillMaxSize())
                }
            }
        }
        if (showHints && you != null) {
            val tip = remember(you, foes, Spoilers.hiding) { doublePlan(you, foes) }
            if (tip != null) CockpitPanel(CockpitLook.GEN4, u, Modifier.fillMaxWidth().height(u * (small.lineHeight / u + 6f))) {
                Box(Modifier.fillMaxSize().padding(horizontal = u * 4), contentAlignment = Alignment.CenterStart) {
                    GbaText(tip, OptionColors.label, OptionColors.labelShadow, small)
                }
            }
        }
        // The keys greyed: the game's own menu picks in a double battle.
        Row(Modifier.fillMaxWidth().height(u * 26), horizontalArrangement = Arrangement.spacedBy(gap)) {
            val label = (u.value * 11).sp
            for ((word, colors) in listOf(tr("BAG") to (HgOrange to HgOrangeLow), tr("RUN") to (HgBlue to HgBlueLow), tr("POKéMON") to (HgGreen to HgGreenLow))) {
                PlatinumButton(fill = colors.first, frame = colors.second, modifier = Modifier.weight(1f).fillMaxHeight(), enabled = false,
                    battleButton = true, contentPadding = PaddingValues(horizontal = 4.dp), onClick = {}) { ButtonLabel(word, label, outlined = true) }
            }
        }
        GbaText(tr("In a double battle you pick in the game"), OptionColors.muted, OptionColors.mutedShadow, small, Modifier.align(Alignment.CenterHorizontally))
    }
}

/** A move in the double battle's list: its name and PP, then what it does to each foe (L / R). */
@Composable
private fun DoubleMoveRow(mv: MoveView, you: MonView, foes: List<MonView>, showHints: Boolean, m: GbaTextMetrics, small: GbaTextMetrics, modifier: Modifier) {
    val frame = AppColors.typeColors[mv.type] ?: AppColors.slotFrame
    Row(
        modifier.background(androidx.compose.ui.graphics.lerp(frame, Color.Black, 0.5f), PixelRoundedShape(m.u * 3)).padding(m.u)
            .background(MoveCardFill, PixelRoundedShape(m.u * 2)).padding(horizontal = m.u * 4),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.u * 3),
    ) {
        TypeBadge(mv.type, fontSize = 14.sp)
        FittedText(mv.name, AppColors.text, androidx.compose.ui.text.TextStyle(fontFamily = com.pokedaisy.app.companion.ui.theme.pixelFontFamily()),
            maxSize = 24, minSize = 14, modifier = Modifier.weight(1f))
        if (showHints) foes.take(2).forEachIndexed { i, foe ->
            val d = remember(mv, you, foe) { com.pokedaisy.app.companion.data.damageRange(you, foe, mv) }
            if (d != null) GbaText("${if (i == 0) "L" else "R"} ${d.label}", AppColors.text, Color.Transparent, small)
        } else GbaText(tr("PWR {0}", powerLabel(mv.power)), AppColors.muted, Color.Transparent, small)
        GbaText(tr("PP {0}", mv.pp), AppColors.text, Color.Transparent, small)
    }
}

/** A double battle's plan: the move that knocks a foe out in the fewest hits, and which. */
private fun doublePlan(you: MonView, foes: List<MonView>): String? {
    val picks = foes.take(2).mapIndexedNotNull { i, foe ->
        com.pokedaisy.app.companion.data.bestMoveIndex(you, foe)?.let { mi ->
            com.pokedaisy.app.companion.data.damageRange(you, foe, you.moves[mi])?.takeIf { it.hitsMax > 0 }?.let { Triple(i, mi, it) }
        }
    }
    val (side, mi, d) = picks.minByOrNull { it.third.hitsMax } ?: return null
    val target = if (side == 0) tr("the left foe") else tr("the right foe")
    return if (d.hitsMax == 1) tr("{0} on {1} knocks it out.", you.moves[mi].name, target)
        else tr("{0} on {1}: {2} hits.", you.moves[mi].name, target, d.hitsMax)
}
