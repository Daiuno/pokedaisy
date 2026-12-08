package com.pokedaisy.app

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
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.pokedaisy.app.companion.data.CoreKey
import com.pokedaisy.app.companion.i18n.tr
import com.pokedaisy.app.companion.ui.AppBackdrop
import com.pokedaisy.app.companion.ui.OptionTitleWindow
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
 * activity's GL thread, in the `:susanoo` process of its own ([SusanooProcess]). The game alone on the screen, with the
 * app's touch controls over it; no companion, HUD or save states yet. BACK held closes the game, and closing ends the
 * process, so the next game starts from a fresh Ruby VM.
 *
 * Its saves are in `pc/susanoo/saves/<game>` (the core's save folder, [SusanooSaves]), backed up before each start.
 */
class SusanooGameActivity : ComponentActivity() {

    companion object {
        /** The game's Game.ini. */
        const val EXTRA_GAME = "game"
        private const val TAG = "pokedaisy/susanoo"
        /** BACK held this long closes the game. */
        private const val BACK_HOLD_MS = 600L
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
    /** EXPAND's aspect for the touch layout (the game's own 4:3 here). */
    private val gameAspect = 4f / 3f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        goImmersive()
        val root = FrameLayout(this)
        // The app's own touch controls over the game (TOUCH CONTROLS' style), then the notice over both.
        root.addView(ComposeView(this).apply { setContent { AppTheme { Touch() } } })
        root.addView(ComposeView(this).apply { setContent { AppTheme { Notice() } } })
        setContentView(root)

        val ini = intent?.getStringExtra(EXTRA_GAME)?.let { File(it) }
        if (ini == null || !ini.isFile) {
            notice = tr("NO GAME FOUND")
            return
        }
        when (SusanooBackend.refusal(this)) {
            null -> {}
            SusanooBackend.Refusal.API_TOO_OLD -> return setNotice(tr("THIS PC BACKEND NEEDS ANDROID 9 OR NEWER"))
            SusanooBackend.Refusal.ABI_UNSUPPORTED -> return setNotice(tr("THIS PC BACKEND NEEDS A 64-BIT DEVICE"))
            SusanooBackend.Refusal.NOT_PACKAGED, SusanooBackend.Refusal.OFF -> return setNotice(tr("THE SUSANOO CORE ISN'T IN THIS BUILD"))
        }
        val core = SusanooBackend.coreFile(this)
        val base = SusanooBackend.root(this)
        val key = SusanooSaves.key(PcGames.titleOf(ini), ini.parentFile?.name.orEmpty())
        val saves = SusanooSaves.savesOf(base, key)
        val system = SusanooSaves.systemOf(base).apply { mkdirs() }
        thread(name = "susanoo-prepare") {
            saves.mkdirs()
            val backedUp = SusanooSaves.backup(saves, SusanooSaves.backupsOf(base, key), SusanooSaves.stampNow())
            runOnUiThread {
                if (!backedUp) setNotice(tr("COULDN'T BACK UP THE SAVES: the game stays closed"))
                else startGame(root, core, ini, system, saves)
            }
        }
    }

    private fun setNotice(text: String) {
        notice = text
    }

    private fun startGame(root: FrameLayout, core: File, ini: File, system: File, saves: File) {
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
                val ok = SusanooCore.open(core.path, ini.path, system.path, saves.path)
                started = ok
                runOnUiThread {
                    if (ok) {
                        notice = null
                        startAudio(SusanooCore.sampleRate())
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
                if (buf.size != 4096) buf = ShortArray(4096)
                val n = SusanooCore.audio(buf)
                if (n > 0) a.write(buf, 0, n, AudioTrack.WRITE_NON_BLOCKING)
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
            .setBufferSizeInBytes(maxOf(min, r / 10 * 4)) // ~100 ms
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
            .also { if (resumed) it.play() }
    }

    /** Closes the game: the core stops on the GL thread, then the activity ends (and with it the process). */
    private fun closeGame() {
        if (closing) return
        closing = true
        SusanooCore.input(0)
        val view = gl
        if (view == null || !started) {
            finish()
            return
        }
        view.queueEvent {
            SusanooCore.stop()
            started = false
            runOnUiThread { finish() }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        goImmersive()
        gl?.onResume()
        audio?.play()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        keyMask = 0
        stickMask = 0
        touchMask = 0
        SusanooCore.input(0)
        audio?.pause()
        gl?.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        closing = true
        audio?.release()
        audio = null
        // The core is single use per process: this process ends with its game (a rotation keeps it, configChanges).
        if (!isChangingConfigurations) SusanooProcess.endSelf()
    }

    // ---- input -------------------------------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            // No game running (the notice is up): BACK leaves. Otherwise held, BACK closes the game; a tap says how.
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
                KeyEvent.ACTION_UP -> if (!backHeld) {
                    Toast.makeText(this, tr("HOLD BACK TO CLOSE THE GAME"), Toast.LENGTH_SHORT).show()
                }
            }
            return true
        }
        val bit = RetroPadKeys.bitFor(event.keyCode)
        if (bit < 0) return super.dispatchKeyEvent(event)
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
        if (x < -0.5f) m = m or (1 shl PcCore.LEFT)
        if (x > 0.5f) m = m or (1 shl PcCore.RIGHT)
        if (y < -0.5f) m = m or (1 shl PcCore.UP)
        if (y > 0.5f) m = m or (1 shl PcCore.DOWN)
        stickMask = m
        sendInput()
        return true
    }

    private fun sendInput() = SusanooCore.input(keyMask or stickMask or touchMask)

    /** The on-screen controls' GBA / DS buttons ([CoreKey]) as the RetroPad's bits. */
    private fun touchBits(gba: Int): Int {
        var m = 0
        for ((core, pad) in CORE_TO_PAD) if (gba and core != 0) m = m or (1 shl pad)
        return m
    }

    private val CORE_TO_PAD = listOf(
        CoreKey.A to PcCore.A, CoreKey.B to PcCore.B, CoreKey.X to PcCore.X, CoreKey.Y to PcCore.Y,
        CoreKey.SELECT to PcCore.SELECT, CoreKey.START to PcCore.START, CoreKey.UP to PcCore.UP, CoreKey.DOWN to PcCore.DOWN,
        CoreKey.LEFT to PcCore.LEFT, CoreKey.RIGHT to PcCore.RIGHT, CoreKey.L to PcCore.L, CoreKey.R to PcCore.R,
    )

    // ---- what's drawn over the game -------------------------------------------------------------------------------

    /**
     * TOUCH CONTROLS as the other games have them, sideways, with X and Y. AUTO shows them until a controller is there or used.
     */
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
                    touchMask = touchBits(gba or turbo)
                    sendInput()
                })
            },
            modifier = Modifier.fillMaxSize(),
            onPlaced = {},
            gameAspect = gameAspect,
            ds = true,
            unavailable = com.pokedaisy.app.companion.TouchButton.entries.filter { it.extra }.toSet(),
        )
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
