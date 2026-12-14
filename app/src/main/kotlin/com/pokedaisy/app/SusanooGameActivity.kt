package com.pokedaisy.app

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.roundToInt
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.pokedaisy.app.companion.CompanionSettings
import com.pokedaisy.app.companion.PrefsCompanionSettings
import com.pokedaisy.app.companion.SharedSetting
import com.pokedaisy.app.companion.StoredCompanionSettings
import com.pokedaisy.app.companion.FieldHudStyle
import com.pokedaisy.app.companion.QuickAction
import com.pokedaisy.app.companion.SaveFiles
import com.pokedaisy.app.companion.TouchButton
import com.pokedaisy.app.companion.data.CoreKey
import com.pokedaisy.app.companion.data.GameKind
import com.pokedaisy.app.companion.data.SnapshotView
import com.pokedaisy.app.companion.data.activeGame
import com.pokedaisy.app.companion.i18n.tr
import com.pokedaisy.app.companion.BattleStyle
import com.pokedaisy.app.companion.battleButtonsWanted
import com.pokedaisy.app.companion.ui.AppBackdrop
import com.pokedaisy.app.companion.ui.BattleButtons
import com.pokedaisy.app.companion.ui.CompanionBack
import com.pokedaisy.app.companion.ui.CompanionKeys
import com.pokedaisy.app.companion.ui.CompanionScreen
import com.pokedaisy.app.companion.ui.COMPACT_TEXT_INCHES
import com.pokedaisy.app.companion.ui.FieldHud
import com.pokedaisy.app.companion.ui.MenuKey
import com.pokedaisy.app.companion.ui.OptionColors
import com.pokedaisy.app.companion.ui.OptionTitleWindow
import com.pokedaisy.app.companion.ui.OwnItemNames
import com.pokedaisy.app.companion.ui.QuickActions
import com.pokedaisy.app.companion.ui.QuickMenu
import com.pokedaisy.app.companion.ui.QuickMenuState
import com.pokedaisy.app.companion.ui.rememberBattleButtonsRead
import com.pokedaisy.app.companion.ui.TouchControls
import com.pokedaisy.app.companion.ui.TouchInput
import com.pokedaisy.app.companion.ui.rememberGbaTextMetrics
import com.pokedaisy.app.companion.ui.theme.AppTheme
import java.io.File
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.concurrent.thread

/**
 * A PC fan game on the Susanoo libretro core ([SusanooBackend], docs/specs/susanoo-backend.md): one game, drawn on this
 * activity's GL thread, in the `:susanoo` process of its own ([SusanooProcess]). Its companion is the PokeDaisy companion,
 * fed through the core's channel ([SusanooFeed], [SusanooPanel], [SusanooBattleInput]) instead of the mkxp-z mailbox: the
 * same parser ([PcCompanion]), the same screens ([CompanionScreen] on a second screen, [PcCompanionWindow] over the game
 * on one), the same HUD ([FieldHud]), the QUICK MENU's tiles this backend runs, FAST FORWARD and ZOOM (host-side), and RESTART
 * (a new process, [SusanooRelaunchActivity]). Not here: EXPAND (the engine can't do it yet;
 * [SusanooCapabilities]). BACK held closes the game, and closing ends the process.
 *
 * Its saves are its own, in `pc/susanoo/saves/<game>` ([SusanooSaves]), backed up before each start: the companion's STATES
 * tab is that list (labelled SAVES, [SaveFiles]), SAVE goes through the game's own routine and LOAD restores a file and
 * starts the game again. There are no save states here ([SusanooCapabilities.SAVE_STATES]).
 */
class SusanooGameActivity : ComponentActivity() {

    companion object {
        /** The game's Game.ini. */
        const val EXTRA_GAME = "game"
        /** The save file or backup folder a restart restores first (SAVES), or absent for a plain restart. */
        const val EXTRA_RESTORE = "restore"
        /** The save file to load once the engine is up (the library's SAVES, PLAY's own continue): its name in the save folder. */
        const val EXTRA_LOAD_FILE = "loadFile"
        /** Start and load the newest save of the game's own slots (PLAY, and a restored backup): no title menu to walk. */
        const val EXTRA_LOAD_NEWEST = "loadNewest"
        private const val TAG = "pokedaisy/susanoo"
        /** BACK held this long closes the game (one screen). */
        private const val BACK_HOLD_MS = 600L
        /** How often the companion reads the channel and the picture's place (the preload's rate is 4 a second). */
        private const val FEED_MS = 250L
    }

    private var gl: GLSurfaceView? = null
    private var audio: AudioTrack? = null
    @Volatile private var started = false
    @Volatile private var closing = false
    @Volatile private var resumed = false
    private var keyMask = 0
    private var stickMask = 0
    /** The on-screen controls' buttons held, as RetroPad bits. */
    @Volatile private var touchMask = 0
    /** A real button played the game: AUTO's on-screen controls step aside. */
    private var physicalPadUsed by mutableStateOf(false)
    private var backDownAt = 0L
    private var backHeld = false

    /** What the overlay says (loading, an error), null once the game shows. */
    private var notice by mutableStateOf<String?>(tr("LOADING..."))
    private var touchStyle by mutableStateOf(com.pokedaisy.app.companion.TouchControlsStyle())
    /** The on-screen controls are up ([Touch]). */
    private var shownTouch by mutableStateOf(false)
    /** FAST FORWARD is on (the game runs [ffSpeed] / 100 frames a step; the sound plays on at its own speed). */
    private var fastForwardOn by mutableStateOf(false)

    /** Settings and the quick menu change the same session state, not the console backend's preference. */
    private fun setFastForward(on: Boolean) {
        if (fastForwardOn == on) return
        fastForwardOn = on
        if (started) applyFastForward()
    }

    /** FF SPEED as a percentage of the game's rate (0 = unlimited), SETTINGS > FF SPEED. */
    @Volatile private var ffSpeed = 300

    /** The game's own speed-up stages (Marin's plugin: 3 for Infinite Fusion), 0 when it has none. */
    @Volatile private var speedupStages = 0

    /**
     * FAST FORWARD: on a game with its own speed-up stages (its snapshot says so) the *game* runs faster and the host keeps
     * pacing at the game's rate; the game then draws 40 frames a second and runs three game frames per drawn one, so the
     * picture stays smooth while the world moves three times as fast. Otherwise the host paces itself: it runs several
     * steps per refresh (the previous behaviour).
     */
    private fun applyFastForward() {
        val stage = when {
            !fastForwardOn -> 1
            ffSpeed == 0 -> speedupStages.coerceAtLeast(2)
            else -> (ffSpeed / 100).coerceIn(1, maxOf(speedupStages, 1))
        }
        if (speedupStages > 1 && Prefs(this).ffGameSpeedup) {
            SusanooCore.fastForward(100) // the game's own pacing: the host does not multiply on top
            requestField(QuickAction.FF, SusanooFieldRequests.REQUEST_SPEEDUP, stage) { ok ->
                if (!ok && fastForwardOn) SusanooCore.fastForward(ffSpeed) // no stages after all: the host paces
            }
        } else {
            SusanooCore.fastForward(if (fastForwardOn) ffSpeed else 100)
        }
    }
    /** ZOOM's level (R3 steps it, as PC games do); the picture zooms on the field only ([applyZoom]). */
    private var zoomLevel = 0
    /** A restart was asked (RESTART GAME, or a restore from SAVES): the game closes, and [SusanooRelaunchActivity] starts it again. */
    private var relaunching = false
    /** The save or backup to restore before that start (SAVES), or null for a plain restart. */
    private var restoreFrom: File? = null
    /** The core's game requests exist (SAVE NOW), read once the game is open. */
    @Volatile private var requestsAvailable = false
    /** SAVES: what the tab shows changed (a save written, a restore started): Compose state, so the tab follows it. */
    private var saveRevision by mutableStateOf(0L)
    /** SAVES: a save is being written, or a load is running. */
    private var saveInProgress by mutableStateOf(false)
    private var loadInProgress by mutableStateOf(false)
    /** SAVES: the last save's or load's verdict, null before the first. */
    private var lastSave by mutableStateOf<SaveFiles.Result?>(null)
    /** The save file this session wrote or loaded, for the list's CURRENT tag. */
    @Volatile private var sessionSaveFile: String? = null
    /** The rows as [saveFiles] last listed them (by [requestLoad] to know how a row loads, without reading the folders again). */
    @Volatile private var listedRows: List<SaveFiles.Row> = emptyList()

    /** What the game says it can load (the snapshot's `save.load`), or nothing: a game with no game-side load. */
    private val loadable: SusanooSaveList.Loadable
        get() = companion?.saveNow?.let { SusanooSaveList.Loadable(it.slots, it.loadApi, it.continueName) }
            ?: SusanooSaveList.Loadable()

    /**
     * SAVES (the STATES tab of a PC game): the game's own save files and the host's backups, the game's own save routine, and
     * a LOAD that is the game's own for the files it names (its save slots, through its own load) and a restore-then-restart
     * for a host backup. Every file read happens on the IO thread ([SaveFiles.list]); the game's gate comes from the channel's
     * snapshot ([PcCompanion.saveNow]), so the disabled line and the game's own answer agree.
     */
    private val saveFiles = object : SaveFiles {
        override fun list(): List<SaveFiles.Row> {
            val game = ini ?: return emptyList()
            val (saves, backups) = SusanooSavesHost.dirs(this@SusanooGameActivity, game)
            return SusanooSaveList.rows(saves, backups, companion?.saveNow?.file, sessionSaveFile, loadable)
                .also { listedRows = it }
        }

        override val revision get() = saveRevision
        override val blocked get() = companion?.saveNow?.blocked
        override val savingTo get() = companion?.saveNow?.file
        override val saving get() = saveInProgress
        override val loading get() = loadInProgress
        override val last get() = lastSave

        override fun requestSave() = runOnUiThread { saveGame(notify = false) }

        override fun requestLoad(id: String) {
            // The row as it was listed: its load kind is what decides, and that came from the game's own snapshot.
            val row = listedRows.firstOrNull { it.id == id }
            runOnUiThread {
                if (row == null) lastSave = SaveFiles.Result.NotLoadable else loadSave(row)
            }
        }
    }
    /** SAVES' list while it's open in SETTINGS: the choices, and the one the player picked (its LOAD confirmation). */
    private var savesChoices by mutableStateOf<List<SusanooSavesHost.Choice>?>(null)
    private var savesConfirm by mutableStateOf<SusanooSavesHost.Choice?>(null)
    /** The on-screen controls' buttons (px): the HUD's corners move off them. */
    private var touchRects by mutableStateOf<List<androidx.compose.ui.geometry.Rect>>(emptyList())
    /** The game's own picture in the view ([SusanooCore.picture]): the HUD keeps to it. */
    private var picture by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    /** The picture's own aspect, for the touch layout's stage: the game's 4:3, or EXPAND's wider one. */
    private var gameAspect by mutableStateOf(4f / 3f)
    /** EXPAND's aspect x 1000 the preload was last asked for (0 = off, -1 = not yet), so a toggle is sent once. */
    @Volatile private var expandWidth = -1

    // ---- the companion ----
    /** The app's staged preload (SusanooPreload.stage), handed to the core when the game opens; null if none could be staged. */
    private var preloadFile: File? = null
    private var ini: File? = null
    /** The game's companion parser ([PcCompanion]), made when the game starts (the art cache, the town map). */
    private var companion: PcCompanion? = null
    /** The channel's reader: the snapshot and its header, newer than the last one kept. Null until the game runs. */
    private var feed: SusanooFeed? = null
    /** The context of the snapshot the companion presents ([SusanooPanel]): a pick names it. */
    private val panel = SusanooPanel()
    /** The companion's battle buttons: typed picks on the panel's context ([SusanooBattleInput]). */
    private val battleInput = SusanooBattleInput(panel = { panel.context }, send = { SusanooChannelCalls.Native.submit(it) })

    init {
        // A move tapped at the command menu waits for the game's fight menu: the panel tells it of every snapshot it presents.
        panel.onPresented = battleInput::onPresented
    }
    /** What the companion shows (LOADING until the game's first snapshot). */
    private var snapshot by mutableStateOf(SnapshotView(connected = true, game = GameKind.ESSENTIALS))
    /** The map's wild Pokémon, the HUD's WILD ([PcCompanion.hudWild]). */
    private var hudWild by mutableStateOf<List<com.pokedaisy.app.companion.ui.HudWild>?>(null)
    /** The player walks the map with nothing in the way ([PcCompanion.onField]): the HUD shows only then. */
    private var onField by mutableStateOf(false)
    private var hudOn by mutableStateOf(true)
    private var hudStyle by mutableStateOf(FieldHudStyle())
    /** BATTLE BUTTONS (Prefs): the shared overlay over the picture while the game waits at its command menu. */
    private var battleButtonsOn by mutableStateOf(true)
    private var battleHints by mutableStateOf(false)
    private var battleStyle by mutableStateOf(BattleStyle.GEN4)
    /** One screen: the companion's window over the game, which keeps running under it. */
    private var windowOpen by mutableStateOf(false)
    /** The companion is on a second screen; else it's [windowOpen] over the game. */
    private var secondScreen by mutableStateOf(false)
    private var presentation: DualScreenPresentation? = null
    private var windowView: ComposeView? = null
    private val companionBack = CompanionBack()
    private val companionKeys = CompanionKeys()
    /** The stick's directions the window last had, so a push is one step. */
    private var stickKeys = 0
    // ---- the QUICK MENU: the tiles this backend runs (SusanooQuickMenu); L3 opens it on the pad ----
    private val quickMenu = QuickMenuState().also { q ->
        q.onRun = { action -> runQuick(action) }
        q.onClose = { applyZoom() }
        // REPEL doesn't go through run(): the shared menu asks for the kind it picked (its list, or the only one in the bag), as
        // the GBA host's GameQuickActions wires it. The kind goes in the request's arg.
        q.onRepel = { itemId -> repelChosen(itemId) }
    }
    /** The field actions a core may take through the channel; none yet ([SusanooFieldActions.Unsupported]). */
    /** The field actions the game refused (-2) this session: they stop being offered, as the mkxp-z host's absent ones are. */
    @Volatile private var refusedActions: Set<QuickAction> = emptySet()
    private val fieldActions: SusanooFieldActions
        get() = if (requestsAvailable) {
            SusanooFieldActions.ByRequests({ action -> requestsAvailable && action !in refusedActions }, ::sendFieldRequest)
        } else SusanooFieldActions.Unsupported
    /** TURBO A is on: A is held on the pad every frame, as PokeDaisy's TURBO A latch does. */
    @Volatile private var turboOn = false
    private val quickActions = object : QuickActions {
        override fun offered(action: QuickAction) =
            SusanooQuickMenu.offered(action, oneScreen = !secondScreen, field = fieldActions::offered)
        override fun run(action: QuickAction) = runQuick(action)
        // REPEL's "still working" and FLASH's "it isn't dark here": the game's own numbers from the snapshot (absent from an older
        // preload: 0 and null, which don't block).
        override fun repelSteps(): Int = companion?.repelSteps ?: 0
        override fun flashDark(): Boolean? = companion?.darkHere
        // BIKE reads GET OFF while the game says the player is riding (the tile still dismounts through the game either way).
        override fun riding(): Boolean = companion?.riding ?: false
        override fun turbo() = turboOn
    }
    /** The tiles the player chose to show (QUICK MENU in SETTINGS); the menu draws the ones this backend offers. */
    private var quickShown by mutableStateOf<Set<QuickAction>>(emptySet())

    /** A HUD panel (BAG, MAP, WILD, a summary) is open: BACK closes it first, the game's buttons wait. */
    private var hudPanelOpen by mutableStateOf(false)
    private val hudBack = CompanionBack()
    /** The HUD is up (with its COMPANION button on one screen): the window's edge tab steps aside meanwhile. */
    private var hudShown by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        goImmersive()
        val root = FrameLayout(this)
        // The app's own touch controls over the game (TOUCH CONTROLS' style), the HUD over both, the companion's window
        // (one screen), then the notice over all.
        root.addView(ComposeView(this).apply { setContent { AppTheme { Touch() } } })
        root.addView(CompanionColors.track(ComposeView(this)).apply { setContent { AppTheme { Hud() } } })
        root.addView(CompanionColors.track(ComposeView(this)).also { windowView = it }.apply { setContent { AppTheme { Window() } } })
        root.addView(ComposeView(this).apply { setContent { AppTheme { Notice() } } })
        root.addView(ComposeView(this).apply { setContent { AppTheme { SavesOverlay() } } })
        setContentView(root)

        val ini = intent?.getStringExtra(EXTRA_GAME)?.let { File(it) }
        this.ini = ini
        if (ini == null || !ini.isFile) {
            notice = tr("NO GAME FOUND")
            return
        }
        when (SusanooBackend.refusal(this)) {
            null -> {}
            SusanooBackend.Refusal.API_TOO_OLD -> return showNotice(tr("THIS PC BACKEND NEEDS ANDROID 9 OR NEWER"))
            SusanooBackend.Refusal.ABI_UNSUPPORTED -> return showNotice(tr("THIS PC BACKEND NEEDS A 64-BIT DEVICE"))
            SusanooBackend.Refusal.NOT_PACKAGED, SusanooBackend.Refusal.OFF -> return showNotice(tr("THE SUSANOO CORE ISN'T IN THIS BUILD"))
        }
        val corePath = SusanooBackend.corePath(this)
            ?: return showNotice(tr("THE SUSANOO CORE ISN'T IN THIS BUILD"))
        val base = SusanooBackend.root(this)
        val key = SusanooSaves.key(ini)
        // The saves travel with the game (susanoo/saves in its folder); a game folder that refuses the write keeps them in the
        // app's own folder, and the player is told which.
        val home = SusanooSavesHost.home(this, ini)
        val saves = when (home) {
            is SusanooSavesHost.Home.InGame -> home.dir
            is SusanooSavesHost.Home.InApp -> home.dir
        }
        val system = SusanooSaves.systemOf(base).apply { mkdirs() }
        if (home is SusanooSavesHost.Home.InApp) {
            Log.w(TAG, "saves: the game's folder refused susanoo/saves; they stay in ${home.dir.path}")
            Toast.makeText(this, tr("SAVES STAY IN POKÉDAISY: the game's folder can't be written"), Toast.LENGTH_LONG).show()
        }
        thread(name = "susanoo-prepare") {
            saves.mkdirs()
            val backedUp = SusanooSaves.backup(saves, SusanooSaves.backupsOf(base, key), SusanooSaves.stampNow())
            // The app's own copy of the companion preload, staged in private storage (a failure is a game without its companion).
            val slot = intent?.getStringExtra(EXTRA_LOAD_FILE)
            val newest = intent?.getBooleanExtra(EXTRA_LOAD_NEWEST, false) == true
            val preload = SusanooPreload.stage(this, slot, newest)
            SusanooPreload.writeWideAspect(filesDir, wideAspectOrNull())
            runOnUiThread {
                preloadFile = preload
                if (!backedUp) showNotice(tr("COULDN'T BACK UP THE SAVES: the game stays closed"))
                else startGame(root, corePath, ini, system, saves)
            }
        }
    }

    private fun showNotice(text: String) {
        notice = text
    }

    private fun startGame(root: FrameLayout, corePath: String, ini: File, system: File, saves: File) {
        companion = PcCompanion(ini.parentFile ?: filesDir, filesDir)
        feed = SusanooFeed(SusanooChannelCalls.Native)
        val view = GLSurfaceView(this)
        view.setEGLContextClientVersion(3)
        view.preserveEGLContextOnPause = true
        view.setRenderer(object : GLSurfaceView.Renderer {
            private var w = 1
            private var h = 1
            private var buf = ShortArray(0)

            override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
                if (started) {
                    // The GL context went: the core's textures with it. Close rather than draw garbage.
                    Log.w(TAG, "GL context lost: closing the game")
                    runOnUiThread { finish() }
                    return
                }
                val preload = preloadFile
                // The engine's data root: the app's own filesDir, so nothing it writes (its path cache) lands in the game's
                // folder. Handed before the game loads, when the core has the setter (SusanooCore.dataDirStatus says).
                val ok = SusanooCore.open(corePath, ini.path, system.path, saves.path, preload?.path, filesDir.absolutePath)
                val dataDir = SusanooCore.dataDirStatus()
                if (ok && dataDir != SusanooChannel.DATA_DIR_HANDED && dataDir != SusanooChannel.DATA_DIR_NOT_REQUESTED) {
                    Log.w(TAG, "data dir: status $dataDir: the engine's files may land outside ${filesDir.absolutePath}")
                }
                started = ok
                // What keeps the companion from running (null when it can): logged and said, and the game goes on without it.
                val gap = if (ok) SusanooPreload.gap(SusanooCore.preloadStatus(), preload != null, SusanooCore.companionProtocol()) else null
                if (ok) requestsAvailable = SusanooCore.companionRequestsAvailable()
                runOnUiThread {
                    if (ok) {
                        notice = null
                        ffSpeed = Prefs(this@SusanooGameActivity).ffMaxSpeed.let { if (it <= 0f) 0 else (it * 100).roundToInt().coerceAtLeast(100) }
                        applyFastForward()
                        expandWidth = -1 // a fresh guest draws at the game's own size
                        applyExpand()
                        startAudio(SusanooCore.sampleRate())
                        if (gap == null) startCompanionFeed() else companionGapNotice(gap)
                    } else notice = tr("THE GAME DIDN'T START")
                }
            }

            override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) {
                w = width
                h = height
            }

            override fun onDrawFrame(unused: GL10?) {
                if (!started || closing) return
                if (SusanooCore.frame(w, h) < 0) {
                    closeGame()
                    return
                }
                val a = audio ?: return
                // Drained whole every refresh: a slow refresh (FAST FORWARD's batch, a heavy map) carries more than one
                // game frame of sound, and a 4096-sample read left the rest behind every time, so the device ran dry.
                // FF too: a step's sound is one game frame of real time however many frames it ran (SusanooCore.fastForward).
                if (buf.size != 16384) buf = ShortArray(16384)
                while (true) {
                    val n = SusanooCore.audio(buf)
                    if (n > 0) a.write(buf, 0, n, AudioTrack.WRITE_NON_BLOCKING)
                    if (n < buf.size) break
                }
            }
        })
        root.addView(view, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        gl = view
        if (!resumed) view.onPause()
    }

    private fun startAudio(rate: Int) {
        val r = if (rate > 0) rate else 48000
        val min = AudioTrack.getMinBufferSize(r, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        audio = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(r).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            // ~250 ms: a heavy step (FAST FORWARD's batch, a wide map on a handheld) can hold the frame thread past 100 ms,
            // and the device ran dry; the sound is topped up by the clock (pk_susanoo_jni.c topUpAudio), so it stays full.
            .setBufferSizeInBytes(maxOf(min, r / 4 * 4))
            .build()
            .also { if (resumed) it.play() }
    }

    /**
     * The companion's feed, [FEED_MS] at a time while the game is in front: the channel's newest snapshot (JSON and header
     * from one read), parsed here, then shown on the UI thread together with its context ([SusanooPanel.show]), so a pick
     * always names the snapshot on screen. Without the channel (the core has none) there's no companion data.
     */
    private fun companionGapNotice(gap: SusanooPreload.Gap) {
        val text = when (gap) {
            SusanooPreload.Gap.NO_PRELOAD -> tr("THE COMPANION PRELOAD ISN'T IN THIS BUILD: the game runs without it")
            SusanooPreload.Gap.NO_SETTER -> tr("THIS CORE HAS NO COMPANION: the game runs without it")
            SusanooPreload.Gap.NO_CHANNEL -> tr("THE GAME HAS NO COMPANION CHANNEL")
        }
        Log.w(TAG, "companion: $gap (preload status ${SusanooCore.preloadStatus()})")
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun startCompanionFeed() {
        val f = feed ?: return
        if (!f.usable()) {
            companionGapNotice(SusanooPreload.Gap.NO_CHANNEL)
            return
        }
        thread(name = "susanoo-companion", isDaemon = true) {
            while (!closing && !isDestroyed) {
                if (resumed && started) {
                    f.poll()?.let { snap ->
                        val c = companion
                        val view = c?.snapshot(snap.json)
                        if (c != null && view != null) {
                            val field = c.onField
                            val wild = c.hudWild
                            runOnUiThread {
                                if (isDestroyed) return@runOnUiThread
                                if (view.copy(frameCounter = 0) != snapshot.copy(frameCounter = 0)) snapshot = view
                                panel.show(snap.header) // the context of the JSON that made [view]
                                if (onField != field) {
                                    onField = field
                                    applyZoom()
                                }
                                if (hudWild != wild) hudWild = wild
                                if (expandWidth == -1) applyExpand()
                                val stages = c.speedupStages
                                if (stages != speedupStages) {
                                    speedupStages = stages
                                    // The game's own stages arrived (or went): FF's way of running follows it.
                                    if (started) applyFastForward()
                                }
                            }
                        }
                    }
                    // The picture's own aspect (EXPAND's wider one, or the game's): the touch layout's stage follows it.
                    SusanooCore.pictureSize()?.let { sz ->
                        if (sz.size >= 2 && sz[0] > 0 && sz[1] > 0) {
                            val a = sz[0].toFloat() / sz[1]
                            runOnUiThread { if (!isDestroyed && kotlin.math.abs(a - gameAspect) > 0.001f) gameAspect = a }
                        }
                    }
                    val p = SusanooCore.picture()
                    if (p.size == 4 && p[2] > 0 && p[3] > 0) {
                        val r = androidx.compose.ui.geometry.Rect(p[0].toFloat(), p[1].toFloat(), (p[0] + p[2]).toFloat(), (p[1] + p[3]).toFloat())
                        runOnUiThread { if (!isDestroyed && r != picture) picture = r }
                    }
                }
                SystemClock.sleep(FEED_MS)
            }
        }
    }

    /** Closes the game: the core stops on the GL thread, then the activity ends (and with it the process). */
    private fun closeGame() {
        if (closing) return
        closing = true
        SusanooCore.input(0)
        panel.clear()
        val view = gl
        if (view == null || !started) {
            endActivity()
            return
        }
        view.queueEvent {
            SusanooCore.stop()
            started = false
            runOnUiThread { endActivity() }
        }
    }

    /** RESTART GAME: the game closes, then starts again from its save in a new process ([SusanooRelaunchActivity]). */
    private fun restartGame() {
        relaunching = true
        restoreFrom = null
        closeGame()
    }

    /** SAVES: the chosen save or backup is restored, then the game starts again from it (its own Continue), in a new process. */
    private fun restoreAndRestart(source: File) {
        relaunching = true
        restoreFrom = source
        closeGame()
    }

    /** The end of this game's activity: a restart starts the relaunch first, so the new game waits for this process to end. */
    private fun endActivity() {
        if (relaunching) {
            val relaunch = Intent(this, SusanooRelaunchActivity::class.java).putExtra(EXTRA_GAME, ini?.path)
            restoreFrom?.let { relaunch.putExtra(EXTRA_RESTORE, it.path) }
            startActivity(relaunch)
        }
        finish()
    }

    /**
     * SAVES' SAVE (and SETTINGS' SAVE NOW): the game saves through its own routine, on its own thread - the companion
     * channel's request 1, which the preload runs inside a frame of the game's loop. The verdict is the save file's
     * ([SusanooSaveNow.saveVerdict]). The folder is read once before the request and once after it, both off the UI thread.
     *
     * Whatever happens in between - a folder that won't read, a JNI failure, the request dying - the tab is left able to save
     * and load again: the flag clears in a finally, never only on the happy path.
     */
    private fun saveGame(notify: Boolean) {
        if (saveInProgress || loadInProgress) return
        val game = ini
        if (!started || !requestsAvailable || game == null) {
            lastSave = SaveFiles.Result.Unavailable
            if (notify) say(tr("THIS GAME CAN'T SAVE FROM HERE"))
            return
        }
        saveInProgress = true
        lastSave = null
        thread(name = "susanoo-save") {
            var result: SaveFiles.Result = SaveFiles.Result.Failed
            try {
                val saves = SusanooSavesHost.dirs(this, game).first
                val before = SusanooSaveList.snapshot(saves)
                val outcome = runRequest(SusanooRequestCodes.SAVE)
                val file = SusanooSaveList.written(saves, before)
                Log.i(TAG, "save: ${SusanooSaveNow.label(outcome)} (raw $lastAnswerCode), written ${file ?: "no file"}")
                result = SusanooSaveNow.saveVerdict(outcome, file, saveFiles.blocked)
            } catch (t: Throwable) {
                Log.w(TAG, "save: ${t::class.java.simpleName}", t)
            } finally {
                runOnUiThread {
                    if (result is SaveFiles.Result.Saved) sessionSaveFile = result.name
                    lastSave = result
                    saveInProgress = false
                    saveRevision++
                    if (notify) say(saveNowText(result))
                }
            }
        }
    }

    /**
     * SAVES' LOAD of one row: the game's own load when it names that file as one of its saves ([SaveFiles.Row.Load.SLOT],
     * the bytes it loads being the ones played, no file written), and a restore-then-restart for a host backup
     * ([SaveFiles.Row.Load.RESTART]). Anything else touches nothing and says the game won't load it.
     */
    private fun loadSave(row: SaveFiles.Row) {
        if (saveInProgress || loadInProgress) return
        when (row.load) {
            SaveFiles.Row.Load.SLOT -> loadInGame(row)
            SaveFiles.Row.Load.RESTART -> restartWith(row.id)
            SaveFiles.Row.Load.NONE -> lastSave = SaveFiles.Result.NotLoadable
        }
    }

    /**
     * The game's own load of one of its save files (the preload's request 12, answered after `Game.load` returned). The host's
     * part: the current saves are copied into the host's backups first, because the game's own load runs its saves' conversions
     * and those rewrite the file it reads; then the slot's index goes to the game, which reads and loads it itself. No file of
     * the game's is written by the host, and nothing is loaded into the running session by anyone but the game.
     */
    private fun loadInGame(row: SaveFiles.Row) {
        val game = ini
        val slot = SusanooSaveList.slotOf(row.id, loadable)
        if (!started || !requestsAvailable || game == null || slot == null) {
            lastSave = SaveFiles.Result.NotLoadable
            return
        }
        loadInProgress = true
        lastSave = null
        thread(name = "susanoo-save-load") {
            var result: SaveFiles.Result = SaveFiles.Result.LoadFailed
            try {
                val (saves, backups) = SusanooSavesHost.dirs(this, game)
                if (!SusanooSaves.backup(saves, backups, SusanooSaves.stampNow())) {
                    Log.w(TAG, "load ${row.id}: the saves couldn't be backed up")
                    result = SaveFiles.Result.LoadFailed
                } else {
                    val outcome = runRequest(SusanooRequestCodes.LOAD_SLOT, slot, SusanooSaveNow.LOAD_TIMEOUT_MS)
                    Log.i(TAG, "load ${row.id} (slot $slot): ${SusanooSaveNow.label(outcome)} (raw $lastAnswerCode)")
                    result = SusanooSaveNow.loadVerdict(outcome, row.id, saveFiles.blocked)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "load: ${t::class.java.simpleName}", t)
            } finally {
                runOnUiThread {
                    if (result is SaveFiles.Result.Loaded) sessionSaveFile = result.name
                    lastSave = result
                    loadInProgress = false
                    saveRevision++
                }
            }
        }
    }

    /**
     * A host backup restored, then the game started again ([SusanooRelaunchActivity]): the folder becomes exactly that backup,
     * and the game's own Continue reads the newest save in it. The source is looked up and the restore runs off the UI thread;
     * a lookup that fails leaves the game where it is, with a line on the screen.
     */
    private fun restartWith(id: String) {
        val game = ini ?: return
        thread(name = "susanoo-save-restore") {
            val source = try {
                val (saves, backups) = SusanooSavesHost.dirs(this, game)
                SusanooSaveList.source(saves, backups, id)
            } catch (t: Throwable) {
                Log.w(TAG, "load: ${t::class.java.simpleName}", t)
                null
            }
            runOnUiThread {
                if (source == null) {
                    lastSave = SaveFiles.Result.LoadFailed
                    say(tr("THE SAVE COULDN'T BE RESTORED: the game stays closed"))
                }
                else if (saveInProgress || loadInProgress) say(tr("SAVING…"))
                else restoreAndRestart(source)
            }
        }
    }

    /**
     * A game request (SAVE NOW, HEAL, PC): sent and polled off the UI thread, then the answer told. [action] names the tile for
     * the notice's wording ([SusanooFieldRequests.notice]); SAVE NOW's wording is its own ([SusanooSaveNow]).
     */
    private fun requestField(
        action: QuickAction,
        code: Int,
        arg: Int = SusanooFieldRequests.arg(action),
        done: ((Boolean) -> Unit)? = null,
    ) {
        if (!started || !requestsAvailable) return
        thread(name = "susanoo-request-$code") {
            val outcome = runRequest(code, arg)
            Log.i(TAG, "request ${SusanooFieldRequests.name(code)} arg=$arg: ${SusanooSaveNow.label(outcome)} (raw ${lastAnswerCode})")
            // A game that can't do this from here isn't offered it again this session (the mkxp-z host's absent tiles).
            if (outcome == SusanooSaveNow.Outcome.UNSUPPORTED && code != SusanooRequestCodes.SAVE) {
                refusedActions = refusedActions + action
            }
            runOnUiThread {
                done?.invoke(outcome == SusanooSaveNow.Outcome.OK)
                SusanooFieldRequests.notice(action, outcome)?.let { say(fieldText(it)) }
            }
        }
    }

    /** The last answer's raw code, for the log line (0 when answered OK). */
    @Volatile private var lastAnswerCode = Int.MIN_VALUE

    /**
     * Sends one request and polls its answer to an outcome (blocking: called off the UI thread). [timeoutMs] is longer for a
     * load, whose answer comes after the game's own load rather than as it starts.
     */
    private fun runRequest(code: Int, arg: Int = 0, timeoutMs: Long = SusanooSaveNow.TIMEOUT_MS): SusanooSaveNow.Outcome {
        val begun = SusanooCore.companionRequest(code, arg)
        return SusanooSaveNow.refused(begun?.get(0)?.toInt() ?: SusanooRequestCodes.BAD_ARG) ?: run {
            val id = begun!![1]
            val t0 = SystemClock.uptimeMillis()
            var result: SusanooSaveNow.Outcome? = null
            while (result == null) {
                val r = SusanooCore.companionRequestResult(id)
                if (r != null && r.size > 1) lastAnswerCode = r[1].toInt()
                val step = SusanooSaveNow.step(
                    r?.get(0)?.toInt() ?: SusanooRequestCodes.UNKNOWN_ID,
                    r?.get(1)?.toInt() ?: 0,
                    SystemClock.uptimeMillis() - t0,
                    timeoutMs,
                )
                when (step) {
                    is SusanooSaveNow.Step.Wait -> SystemClock.sleep(SusanooSaveNow.POLL_MS)
                    is SusanooSaveNow.Step.Done -> result = step.outcome
                }
            }
            result
        }
    }

    /** The player's text of a field action's notice key ([SusanooFieldRequests]); literal keys, so the translations check sees them. */
    private fun fieldText(key: String): String = when (key) {
        SusanooFieldRequests.HEALED -> tr("Your POKéMON are fully healed.")
        SusanooFieldRequests.NOT_NOW -> tr("NOT NOW: GO TO THE MAP")
        SusanooFieldRequests.CANT_HERE -> tr("THIS GAME CAN'T DO THAT FROM HERE")
        else -> tr("THE ACTION FAILED")
    }

    /** SAVE NOW's notice, worded by the verdict (the SAVES tab draws the same words on its own line). */
    private fun saveNowText(result: SaveFiles.Result): String = when (result) {
        is SaveFiles.Result.Saved -> tr("SAVED TO {0}", result.name)
        is SaveFiles.Result.Loaded -> tr("LOADED {0}", result.name)
        is SaveFiles.Result.Refused -> result.why?.let { SaveFiles.blockedText(it) } ?: tr("NOT NOW: TRY AGAIN")
        SaveFiles.Result.Failed -> tr("THE SAVE FAILED")
        SaveFiles.Result.LoadFailed -> tr("THE GAME COULDN'T LOAD IT")
        SaveFiles.Result.NotLoadable -> tr("THE GAME WON'T LOAD THIS FILE")
        SaveFiles.Result.Unavailable -> tr("THIS GAME CAN'T SAVE FROM HERE")
    }

    /** The core's request call for a field action (SusanooFieldActions.ByRequests): the code is sent; the answer is polled by [requestField]. */
    private fun sendFieldRequest(code: Int): Int {
        val action = SusanooFieldRequests.OFFERABLE.firstOrNull { SusanooFieldRequests.code(it) == code }
            ?: return SusanooChannel.NOT_SUPPORTED_BY_CORE
        // PC, FLY and ROD open the game's own screen: the companion window and the quick menu step aside first, so the input reaches it.
        if (action in SCREEN_ACTIONS) {
            closeWindow()
            quickMenu.close(instant = true)
        }
        requestField(action, code)
        return SusanooChannel.SUBMIT_ACCEPTED
    }

    /** SAVES: the list of the game's save files and backups, built off the UI thread, then shown ([SavesOverlay]). */
    private fun openSaves() {
        val game = ini ?: return
        if (!started) return
        thread(name = "susanoo-saves-list") {
            val choices = SusanooSavesHost.choices(this, game)
            runOnUiThread {
                if (choices.isEmpty()) say(tr("NO SAVES YET")) else savesChoices = choices
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        // The companion's look and lookups: a PC game's (its types, its bag's names), as the PC games' screen always set them.
        activeGame = GameKind.ESSENTIALS
        OptionColors.inGame = true
        OwnItemNames.lookup = itemNames
        refreshPrefs()
        goImmersive()
        gl?.onResume()
        audio?.play()
        showSecondScreen()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        keyMask = 0
        stickMask = 0
        touchMask = 0
        SusanooCore.input(0)
        quickMenu.close(instant = true)
        audio?.pause()
        gl?.onPause()
        presentation?.dismiss()
        presentation = null
        secondScreen = false
    }

    override fun onDestroy() {
        super.onDestroy()
        closing = true
        audio?.release()
        audio = null
        if (OwnItemNames.lookup === itemNames) OwnItemNames.lookup = null
        // The core is single use per process: this process ends with its game (a rotation keeps it, configChanges).
        if (!isChangingConfigurations) SusanooProcess.endSelf()
    }

    /** The bag's names by the ids [PcCompanion] gave its rows. */
    private val itemNames: (Int) -> String? = { id -> companion?.itemNames?.get(id) }

    /** HUD and TOUCH CONTROLS as Prefs has them now: SETTINGS changes them while the game runs. */
    private fun refreshPrefs() {
        val p = Prefs(this)
        if (hudOn != p.fieldHud) hudOn = p.fieldHud
        p.fieldHudStyle.let { if (it != hudStyle) hudStyle = it }
        p.touchControlsStyle.let { if (it != touchStyle) touchStyle = it }
        if (battleButtonsOn != p.battleButtons) battleButtonsOn = p.battleButtons
        if (battleHints != (p.showHints && p.battleInfo)) battleHints = p.showHints && p.battleInfo
        BattleStyle.of(p.battleStyle).let { if (it != battleStyle) battleStyle = it }
        // FF SPEED: the game's rate times this, as SETTINGS > FF SPEED has it now (0 = unlimited).
        val speed = if (p.ffMaxSpeed <= 0f) 0 else (p.ffMaxSpeed * 100).roundToInt().coerceAtLeast(100)
        if (speed != ffSpeed) {
            ffSpeed = speed
            if (started && fastForwardOn) applyFastForward()
        }
        quickMenu.ring = p.quickMenuStyle == com.pokedaisy.app.companion.QuickMenuStyle.RING
        quickMenu.labels = p.quickMenuLabels
        p.quickMenuActions.let { if (it != quickShown) quickShown = it }
    }

    /** REPEL from the shared menu: the kind it picked (its list, or the only kind in the bag) is the request's argument. */
    private fun repelChosen(itemId: Int) {
        val kind = SusanooFieldRequests.repelKind(itemId) ?: SusanooFieldRequests.REPEL_KIND_BEST
        requestField(QuickAction.REPEL, SusanooFieldRequests.REQUEST_REPEL, kind)
    }

    /** A QUICK MENU tile in this backend: COMPANION opens the window; the rest aren't offered ([SusanooQuickMenu]). */
    private fun runQuick(action: QuickAction) {
        if (!quickActions.offered(action)) return
        when (action) {
            QuickAction.COMPANION -> openWindow()
            QuickAction.FF -> {
                setFastForward(!fastForwardOn)
                say(if (fastForwardOn) tr("FAST FORWARD ON") else tr("FAST FORWARD OFF"))
            }
            QuickAction.TURBO -> {
                turboOn = !turboOn
                sendInput() // A held from the next frame, as PokeDaisy's TURBO A latch
                say(tr("TURBO A") + ": " + tr(if (turboOn) "ON" else "OFF"))
            }
            else -> {
                val result = fieldActions.submit(action)
                Log.i(TAG, "field action $action -> $result")
                if (result == SusanooChannel.NOT_SUPPORTED_BY_CORE) say(tr("THIS CORE DOESN'T DO THAT YET"))
            }
        }
    }

    /**
     * EXPAND's aspect: the game's screen (the display the picture is on, landscape) from 4:3 up to 21:9, or null when
     * ASPECT isn't EXPAND. The picture is made that wide at the game's own height, so it fills the screen's height too.
     */
    private fun wideAspectOrNull(): Float? {
        val wide = PrefsCompanionSettings(Prefs(this)).gameAspect == com.pokedaisy.app.companion.GameAspect.WIDE
        if (!wide) return null
        // The whole window the game fills (the same before and after it starts, so the staged preload and the request agree):
        // displayMetrics leaves the system bars out, which made a 16:9 screen look 2:1 and the picture shorter than the screen.
        val (vw, vh) = if (android.os.Build.VERSION.SDK_INT >= 30) {
            windowManager.currentWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            val pt = android.graphics.Point()
            @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealSize(pt)
            pt.x to pt.y
        }
        val (w, h) = maxOf(vw, vh) to minOf(vw, vh).coerceAtLeast(1)
        // Rounded as the request sends it, so the staged preload and the request name the same aspect.
        return ((w.toFloat() / h).coerceIn(4f / 3f, 21f / 9f) * 1000).roundToInt() / 1000f
    }

    /**
     * EXPAND: the game's preload widens the picture to the screen's aspect at the game's own height and opens the map to
     * it, menus and text staying in the middle ([SusanooFieldRequests.REQUEST_EXPAND], the aspect x 1000; 0 = off). A
     * game started with EXPAND on is already wide (the staged preload's WIDE_ASPECT); this is the switch while it runs,
     * and the setting again after a state load (the state holds the preload's own). SETTINGS > ASPECT > EXPAND.
     */
    private fun applyExpand(retry: Int = 0) {
        val aspect = wideAspectOrNull()
        val milli = aspect?.let { (it * 1000).roundToInt() } ?: 0
        SusanooCore.fitExpandedPicture(milli > 0)
        // The next start begins at this aspect too.
        SusanooPreload.writeWideAspect(filesDir, aspect)
        // A request sent before the game's preload has taken one is refused: retry a few times, a second apart.
        if (!started || !requestsAvailable || milli == expandWidth) return
        expandWidth = milli
        thread(name = "susanoo-expand") {
            val outcome = runRequest(SusanooFieldRequests.REQUEST_EXPAND, milli)
            Log.i(TAG, "expand aspect $milli: ${SusanooSaveNow.label(outcome)}")
            if (outcome != SusanooSaveNow.Outcome.OK && retry < 10) {
                Thread.sleep(1000)
                expandWidth = -1
                runOnUiThread { if (!isDestroyed) applyExpand(retry + 1) }
            }
        }
    }

    /** The actions that open a screen of the game's own (the region map's fly, the PC, the fishing rod's scene). */
    private val SCREEN_ACTIONS = setOf(QuickAction.PC, QuickAction.FLY, QuickAction.ROD)

    /** A short line on the screen, as the other games' notices are (the game's own picture, not a dialog). */
    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** The ZOOM level the core was last told (so it's told only on a change, and a log line says why). */
    private var zoomApplied = 0

    /**
     * ZOOM applies on the field only: menus, the companion's window, a HUD panel and the QUICK MENU get the whole picture (as
     * the PC games do). Logged whenever the level the core holds changes, with the flags that decided it, so a device run
     * says why R3 did or didn't change the picture.
     */
    private fun applyZoom() {
        if (!started) return
        val onTheField = onField && !windowOpen && !hudPanelOpen && !quickMenu.open
        val level = if (onTheField) zoomLevel else 0
        if (zoomAppliedSet && level == zoomApplied) return
        SusanooCore.zoom(level)
        zoomApplied = level
        zoomAppliedSet = true
        Log.i(
            TAG,
            "zoom: level $zoomLevel applied as $level (onField=$onField window=$windowOpen panel=$hudPanelOpen " +
                "quickMenu=${quickMenu.open})",
        )
    }

    /** [applyZoom] has told the core once (the level's first value matters even when it is 0). */
    private var zoomAppliedSet = false

    private fun showSecondScreen() {
        if (presentation != null) return
        val display = (if (Prefs(this).singleScreen) null else Screens.second(this)) ?: return
        presentation = DualScreenPresentation(this, display) { ctx: Context ->
            ComposeView(ctx).apply { setContent { AppTheme { CompanionScreen(snapshot = snapshot, saves = saveFiles, settings = companionSettings, back = companionBack, battleInput = battleInput) } } }
        }.also { runCatching { it.show() } }
        secondScreen = true
        closeWindow()
    }

    /** One screen: the companion over the game. The game's buttons are the window's while it's up. */
    private fun openWindow() {
        if (secondScreen || notice != null || windowOpen) return
        windowOpen = true
        applyZoom()
        keyMask = 0
        stickMask = 0
        touchMask = 0
        stickKeys = 0
        sendInput()
    }

    private fun closeWindow() {
        if (!windowOpen) return
        windowOpen = false
        applyZoom()
        windowView?.findFocus()?.clearFocus()
    }

    // ---- input -------------------------------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (quickMenu.open && !windowOpen) {
            // The QUICK MENU is up: its keys are its own, and BACK or its own button (L3) closes it, as on every other screen;
            // the game waits meanwhile.
            if (event.action == KeyEvent.ACTION_DOWN) {
                when {
                    event.keyCode == KeyEvent.KEYCODE_BACK || RetroPadKeys.bitFor(event.keyCode) == RetroPad.L3 -> {
                        quickMenu.close()
                        applyZoom()
                    }
                    else -> menuKeyFor(event.keyCode)?.let { quickMenu.key(it) }
                }
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && RetroPadKeys.bitFor(event.keyCode) == RetroPad.R3 &&
            started && !windowOpen && !hudPanelOpen && !quickMenu.open
        ) {
            // R3 steps ZOOM (off, then the next whole-number scales), as the PC games' R3 does: on the field only ([applyZoom]).
            zoomLevel = (zoomLevel + 1) % 3
            Log.i(TAG, "zoom: R3 -> level $zoomLevel")
            applyZoom()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && RetroPadKeys.bitFor(event.keyCode) == RetroPad.L3 &&
            started && !windowOpen && !hudPanelOpen && SusanooQuickMenu.tiles(quickShown, oneScreen = !secondScreen, field = fieldActions::offered).isNotEmpty()
        ) {
            // L3 (the pad's stick click) opens the QUICK MENU: the one trigger this backend has; PC GAME BUTTONS' mapping is mkxp-z's.
            keyMask = 0
            stickMask = 0
            sendInput()
            quickMenu.trigger(true)
            applyZoom()
            return true
        }
        if (hudPanelOpen && !windowOpen && (event.keyCode == KeyEvent.KEYCODE_BACK || RetroPadKeys.bitFor(event.keyCode) == RetroPad.B)) {
            // A HUD panel over the game: BACK (or B) closes it, nothing else.
            if (event.action == KeyEvent.ACTION_UP) hudBack.back()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            // No game running (the notice is up): BACK leaves. Otherwise held, BACK closes the game; a tap is the
            // companion's (one screen: open it, then its back, then close it; two screens: its back).
            if (!started) {
                if (event.action == KeyEvent.ACTION_UP) closeGame()
                return true
            }
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    backDownAt = SystemClock.uptimeMillis()
                    backHeld = false
                } else if (!backHeld && SystemClock.uptimeMillis() - backDownAt >= BACK_HOLD_MS) {
                    backHeld = true
                    closeGame()
                }
                KeyEvent.ACTION_UP -> if (!backHeld) when {
                    secondScreen -> if (!companionBack.back()) Toast.makeText(this, tr("HOLD BACK TO CLOSE THE GAME"), Toast.LENGTH_SHORT).show()
                    !windowOpen -> openWindow()
                    !companionBack.back() -> closeWindow()
                }
            }
            return true
        }
        if (windowOpen) {
            if (event.action == KeyEvent.ACTION_DOWN) menuKeyFor(event.keyCode)?.let { menuKey(it, event.repeatCount > 0) }
            return RetroPadKeys.bitFor(event.keyCode) >= 0 || super.dispatchKeyEvent(event)
        }
        val bit = RetroPadKeys.bitFor(event.keyCode)
        if (bit < 0) return super.dispatchKeyEvent(event)
        // A HUD panel is up: the D-pad and A move in it (Compose focus), the game waits.
        if (hudPanelOpen) return super.dispatchKeyEvent(event)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> keyMask = keyMask or (1 shl bit)
            KeyEvent.ACTION_UP -> keyMask = keyMask and (1 shl bit).inv()
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.source and InputDevice.SOURCE_TOUCHSCREEN == 0) physicalPadUsed = true
        sendInput()
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK || event.action != MotionEvent.ACTION_MOVE) {
            return super.dispatchGenericMotionEvent(event)
        }
        val x = event.getAxisValue(MotionEvent.AXIS_X).takeIf { kotlin.math.abs(it) > 0.5f } ?: event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val y = event.getAxisValue(MotionEvent.AXIS_Y).takeIf { kotlin.math.abs(it) > 0.5f } ?: event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        var m = 0
        if (x < -0.5f) m = m or (1 shl RetroPad.LEFT)
        if (x > 0.5f) m = m or (1 shl RetroPad.RIGHT)
        if (y < -0.5f) m = m or (1 shl RetroPad.UP)
        if (y > 0.5f) m = m or (1 shl RetroPad.DOWN)
        if (windowOpen) {
            // A push is one step of the window's cursor.
            val pushed = m and stickKeys.inv()
            stickKeys = m
            for ((b, k) in listOf(RetroPad.UP to MenuKey.UP, RetroPad.DOWN to MenuKey.DOWN, RetroPad.LEFT to MenuKey.LEFT, RetroPad.RIGHT to MenuKey.RIGHT)) {
                if (pushed and (1 shl b) != 0) menuKey(k, false)
            }
            return true
        }
        stickMask = m
        sendInput()
        return true
    }

    /** A game button as the window reads it. */
    private fun menuKeyFor(code: Int): MenuKey? = when (RetroPadKeys.bitFor(code)) {
        RetroPad.UP -> MenuKey.UP
        RetroPad.DOWN -> MenuKey.DOWN
        RetroPad.LEFT -> MenuKey.LEFT
        RetroPad.RIGHT -> MenuKey.RIGHT
        RetroPad.A -> MenuKey.A
        RetroPad.B -> MenuKey.B
        RetroPad.L -> MenuKey.L
        RetroPad.R -> MenuKey.R
        RetroPad.START -> MenuKey.START
        RetroPad.SELECT -> MenuKey.SELECT
        RetroPad.X -> MenuKey.X
        RetroPad.Y -> MenuKey.Y
        else -> null
    }

    /** The window's keys, as SidePanel's: B is the companion's back (then closes it), START closes it. */
    private fun menuKey(key: MenuKey, repeat: Boolean) {
        when (key) {
            MenuKey.B -> if (!repeat && !companionBack.back()) closeWindow()
            MenuKey.START -> if (!repeat) closeWindow()
            else -> companionKeys.key(key, repeat)
        }
    }

    /**
     * The pad as the core gets it: the buttons held, and TURBO A's pulse where it applies. With TURBO A on, a HELD A leaves the
     * steady mask and goes to the host's pulse (two game frames on, two off, as the GBA engine does); it is not auto-fire, so
     * with A not held nothing is pulsed - PokeDaisy's own TURBO A behaviour.
     */
    private fun sendInput() {
        val (steady, turbo) = SusanooTurbo.split(keyMask or stickMask or touchMask, turboOn)
        SusanooCore.input(steady)
        SusanooCore.inputTurbo(turbo)
    }

    /** The on-screen controls' GBA / DS buttons ([CoreKey]) as the RetroPad's bits. */
    private fun touchBits(gba: Int): Int {
        var m = 0
        for ((core, pad) in CORE_TO_PAD) if (gba and core != 0) m = m or (1 shl pad)
        return m
    }

    private val CORE_TO_PAD = listOf(
        CoreKey.A to RetroPad.A, CoreKey.B to RetroPad.B, CoreKey.X to RetroPad.X, CoreKey.Y to RetroPad.Y,
        CoreKey.SELECT to RetroPad.SELECT, CoreKey.START to RetroPad.START, CoreKey.UP to RetroPad.UP, CoreKey.DOWN to RetroPad.DOWN,
        CoreKey.LEFT to RetroPad.LEFT, CoreKey.RIGHT to RetroPad.RIGHT, CoreKey.L to RetroPad.L, CoreKey.R to RetroPad.R,
    )

    // ---- SETTINGS in this backend: the rows that do something here (SusanooCapabilities) ----

    private val companionSettings: CompanionSettings by lazy {
        val stored = PrefsCompanionSettings(Prefs(this))
        object : CompanionSettings, StoredCompanionSettings by stored {
            override val shownRows get() = SusanooCapabilities.SETTINGS_ROWS
            override val ffToggled get() = fastForwardOn
            override fun setFfToggled(on: Boolean) = setFastForward(on)
            override fun setFfMaxSpeed(v: Float) {
                stored.setFfMaxSpeed(v)
                refreshPrefs()
            }
            override val gameName get() = ini?.let { PcGames.displayTitle(PcGames.titleOf(it) ?: it.parentFile?.name.orEmpty()) }.orEmpty()
            override val romFileName get() = ini?.parentFile?.name.orEmpty()
            // EXPAND: the engine's own `Graphics.resize_screen`, through the companion channel.
            override val wideSupported get() = requestsAvailable
            override fun setGameAspect(aspect: com.pokedaisy.app.companion.GameAspect) {
                stored.setGameAspect(aspect)
                applyExpand()
            }
            // PC GAME BUTTONS maps keys for the removed mkxp-z keyboard; this backend sends the RetroPad as it is.
            override val pcButtons get() = null
            override fun setPcButtons(buttons: com.pokedaisy.app.companion.PcButtons) {}
            override fun gbaControlBindings(): Map<GbaControls.Btn, List<String>> = emptyMap()
            override fun setGbaControlBinding(btn: GbaControls.Btn, keyName: String) {}
            override fun hotkeyBindings(): Map<Hotkeys.Action, List<String>> = emptyMap()
            override fun setHotkeyBinding(
                action: Hotkeys.Action, keyNames: List<String>?,
                takeFrom: List<Hotkeys.Action>,
            ) {}
            override fun restartGame() = runOnUiThread { this@SusanooGameActivity.restartGame() }
            // SAVE NOW and SAVES: the game's own saves, when the core asks for them (the request symbols) and the game runs.
            override val canSaveNow get() = started && requestsAvailable
            override fun saveNow() = runOnUiThread { this@SusanooGameActivity.saveGame(notify = true) }
            override val canOpenSaves get() = started
            override fun openSaves() = runOnUiThread { this@SusanooGameActivity.openSaves() }
            override fun closeGame() = runOnUiThread { this@SusanooGameActivity.closeGame() }
        }
    }

    // ---- what's drawn over the game and on the second screen ---------------------------------------------------

    /** TOUCH CONTROLS as the other games have them, sideways, with X and Y. AUTO shows them until a controller is there or used. */
    @Composable
    private fun Touch() {
        val style = touchStyle
        val shown = when (style.show) {
            com.pokedaisy.app.companion.TouchShow.ALWAYS -> true
            com.pokedaisy.app.companion.TouchShow.NEVER -> false
            com.pokedaisy.app.companion.TouchShow.AUTO -> !physicalPadUsed && !Controllers.anyConnected()
        }
        androidx.compose.runtime.SideEffect { shownTouch = shown && notice == null }
        if (!shown || notice != null) return
        TouchControls(
            style = style,
            portrait = false,
            input = androidx.compose.runtime.remember {
                TouchInput(onKeys = { gba, turbo ->
                    val bits = touchBits(gba or turbo)
                    if (hudPanelOpen) {
                        // A HUD panel is up: B closes it, as BACK does; the game waits.
                        if (bits and (1 shl RetroPad.B) != 0 && touchMask and (1 shl RetroPad.B) == 0) runOnUiThread { hudBack.back() }
                        touchMask = bits
                        return@TouchInput
                    }
                    touchMask = bits
                    sendInput()
                })
            },
            modifier = Modifier.fillMaxSize(),
            onPlaced = { placed ->
                touchRects = placed.items.map { androidx.compose.ui.geometry.Rect(it.left, it.top, it.right, it.bottom) }
            },
            gameAspect = gameAspect,
            ds = true,
            unavailable = TouchButton.entries.filter { it.extra }.toSet(),
        )
    }

    /** The HUD over the game, as the GBA and DS games have it, from the companion's data. Only while the player walks. */
    @Composable
    private fun Hud() {
        if (notice != null) return
        val shown = com.pokedaisy.app.companion.ui.fieldHudShown(hudOn, false, onField, snapshot) && !windowOpen
        androidx.compose.runtime.SideEffect { hudShown = shown }
        androidx.compose.runtime.CompositionLocalProvider(
            com.pokedaisy.app.companion.ui.LocalCompanionBack provides hudBack,
        ) {
            FieldHud(
                snapshot, shown, hudStyle,
                frame = picture,
                avoid = if (shownTouch) touchRects else emptyList(),
                wild = hudWild,
                onOpenCompanion = if (!secondScreen) ({ openWindow() }) else null,
                onPanel = { open ->
                    hudPanelOpen = open
                    applyZoom()
                    // Nothing stays held in the game under a panel.
                    if (open) {
                        keyMask = 0
                        stickMask = 0
                        sendInput()
                    }
                },
            )
            // BATTLE BUTTONS over the game (the shared overlay, PokeDaisyActivity's gate and parameters): FIGHT / BAG / POKéMON
            // / RUN beside the picture while the game waits at its command menu, its move and party lists from there; a tap is
            // a typed pick for the snapshot on screen (SusanooBattleInput). Nothing here is drawn by the core.
            val battleRead = rememberBattleButtonsRead(snapshot)
            val buttons = battleButtonsWanted(battleButtonsOn, singleScreen = !secondScreen, portrait = false, snapshot = snapshot) &&
                battleRead && !windowOpen
            BattleButtons(
                snapshot, buttons,
                battleInput, battleHints,
                core = picture,
                onWindow = { open -> hudPanelOpen = open },
                avoid = if (shownTouch) touchRects else emptyList(),
                style = battleStyle,
            )
            // The QUICK MENU over both (its tiles are this backend's: SusanooQuickMenu).
            QuickMenu(quickMenu, snapshot, quickActions, quickShown, hudStyle.look)
        }
    }

    /** One screen: [PcCompanionWindow] once the game shows (nothing on a second-screen device: the companion is there). */
    @Composable
    private fun Window() {
        if (secondScreen || notice != null) return
        val view = windowView ?: return
        val dm = resources.displayMetrics
        PcCompanionWindow(
            settings = companionSettings,
            saves = saveFiles,
            open = windowOpen, snapshot = snapshot, back = companionBack, keys = companionKeys, battleInput = battleInput,
            onOpen = ::openWindow, onClose = ::closeWindow, onCloseGame = { closeGame() },
            focusKeys = { key, repeat, start -> sendFocusKey(view, key, repeat, start) },
            // A big screen gets the companion's text a step smaller, as a GBA game's window does.
            compactText = minOf(view.width / dm.xdpi, view.height / dm.ydpi) >= COMPACT_TEXT_INCHES,
            tabShown = !hudShown,
        )
    }

    /** SAVES over the game: the list, then the shared LOAD confirmation; the game restarts from the choice once confirmed. */
    @Composable
    private fun SavesOverlay() {
        val choices = savesChoices ?: return
        val game = ini ?: return
        val m = rememberGbaTextMetrics()
        val name = PcGames.displayTitle(PcGames.titleOf(game) ?: game.parentFile?.name.orEmpty())
        val confirm = savesConfirm
        if (confirm == null) {
            SusanooSavesPicker(name, choices, m, onPick = { savesConfirm = it }, onDismiss = { savesChoices = null })
        } else {
            val kept = remember(confirm) { SusanooSavesHost.keptPath(this, game) }
            SusanooLoadConfirm(
                name, confirm, keptPath = kept, m = m,
                onDismiss = { savesConfirm = null },
                onConfirm = {
                    savesChoices = null
                    savesConfirm = null
                    restoreAndRestart(confirm.source)
                },
            )
        }
    }

    @Composable
    private fun Notice() {
        val text = notice ?: return
        Box(Modifier.fillMaxSize()) {
            AppBackdrop()
            OptionTitleWindow(text, rememberGbaTextMetrics(), Modifier.align(Alignment.Center).padding(32.dp), titleMaxLines = 3)
        }
    }

    private fun goImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}

/**
 * What this backend can do yet (docs/specs/susanoo-backend.md, "Capabilities"): the SETTINGS rows that work here, and the
 * features that wait for an engine capability. A feature not in this list is not offered; nothing here is a stub.
 */
object SusanooCapabilities {
    /** Companion data, battle picks, HUD, maps and wild lists: from the channel's snapshot (once the core has the channel). */
    const val COMPANION_CHANNEL = true

    /** SETTINGS rows that do something in this backend (no PC GAME BUTTONS, EXPAND or RESUME: they need the mkxp-z engine). */
    val SETTINGS_ROWS: Set<SharedSetting> = setOf(
        SharedSetting.THEME, SharedSetting.DARK_MODE, SharedSetting.TAB_BAR, SharedSetting.HUD,
        SharedSetting.TOUCH_CONTROLS, SharedSetting.BATTLE_HINTS, SharedSetting.BATTLE_STYLE, SharedSetting.BATTLE_BUTTONS,
        SharedSetting.CLICK_SOUND,
        // FF and FF SPEED: the host's pacing, at the game's rate times the chosen speed.
        SharedSetting.FF, SharedSetting.FF_SPEED,
        // ASPECT (EXPAND): the engine's picture, wider through the game's own resize.
        SharedSetting.ASPECT,
        SharedSetting.LANGUAGE, SharedSetting.HELP,
    )

    /**
     * Save states: not offered here. The WASM core can snapshot a frame ([SusanooStates], its guest memory and the native
     * bitmaps and picture), but a state is a copy of the emulated memory, not a save the game wrote: the STATES tab of a PC
     * game is its own SAVES instead (the game's save files and the host's backups, SAVE through the game's own routine and
     * LOAD by a restore and a new process), and no screen or QUICK MENU tile reaches a state any more.
     */
    const val SAVE_STATES = false
    /** FF (the host's fast forward, a QUICK MENU toggle) and ZOOM (R3, on the field): host-side, no engine function. */
    const val FAST_FORWARD = true
    const val ZOOM = true
    /** EXPAND (the wide picture): the engine's own `Graphics.resize_screen`, wider and not taller. */
    const val EXPAND = true
    /** RESTART GAME: the game closes and [SusanooRelaunchActivity] starts it in a new process, once this one has ended. */
    const val RESTART = true
}
