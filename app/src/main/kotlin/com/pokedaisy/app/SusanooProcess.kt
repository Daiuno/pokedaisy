package com.pokedaisy.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import android.widget.Toast
import com.pokedaisy.app.companion.i18n.tr
import kotlin.concurrent.thread

/**
 * The Susanoo backend's process ([SusanooGameActivity] runs in `:susanoo`). One game per process: the core's Ruby VM is
 * single use, so the process ends with its game ([endSelf]), and the next game starts only once no process of the earlier
 * one is left ([launch]), never sharing it.
 *
 * `runningAppProcesses` is not a lock: two near-simultaneous launches can both see the old process gone. [SusanooLaunchGate]
 * is the lock, held in this (the main) process: one launch at a time, a startup window after each start (the new process
 * may not be listed yet), and no start from an activity that's already finishing.
 */
object SusanooProcess {
    const val PROCESS_SUFFIX = ":susanoo"

    /** How long a launch waits for the old game's process to end. */
    const val WAIT_MS = 5_000L

    /** After a start, no new launch for this long unless the new process is gone (it may not be listed yet). */
    const val STARTUP_MS = 10_000L

    private val gate = SusanooLaunchGate(STARTUP_MS)

    fun processName(context: Context): String = context.packageName + PROCESS_SUFFIX

    /**
     * Waits until [alive] is false: true as soon as it is, false once [timeoutMs] has passed (checked every [stepMs] by
     * [sleep]). Pure, so the wait is tested without a device.
     */
    fun awaitGone(alive: () -> Boolean, sleep: (Long) -> Unit, timeoutMs: Long = WAIT_MS, stepMs: Long = 50): Boolean {
        var waited = 0L
        while (alive()) {
            if (waited >= timeoutMs) return false
            sleep(stepMs)
            waited += stepMs
        }
        return true
    }

    /**
     * Starts [intent] (a [SusanooGameActivity]) from [activity], once no earlier game's process is left. Waiting is not
     * locked: several requests may all see the old process gone, and [SusanooLaunchGate.tryStart] decides, under its lock,
     * which one starts (the others say so). [prepare], when given, runs on the launch's own thread once the old process
     * is gone and before the start (a restore of a save, SAVES): false stops the start. [onDone] runs on the UI thread with
     * whether the game was started (RESTART's and a restore's relaunch finish their activity there).
     */
    fun launch(activity: Activity, intent: Intent, prepare: (() -> Boolean)? = null, onDone: (Boolean) -> Unit = {}) {
        val name = processName(activity)
        thread(name = "susanoo-launch") {
            val gone = awaitGone(alive = { running(activity, name).also { gate.observe(it) } }, sleep = { Thread.sleep(it) })
            val prepared = if (gone && prepare != null) prepare() else true
            activity.runOnUiThread {
                // The requesting activity may have finished while we waited. It is not used to start the game then: this
                // request already names its activity, so it starts from the application's own context (a RESTART's
                // relaunch lives in the one task the game's own activity ends with, and may be gone by now - the game it
                // promises must still come back).
                val requesterAlive = !activity.isFinishing && !activity.isDestroyed
                if (!prepared) {
                    if (requesterAlive) Toast.makeText(activity, tr("THE SAVE COULDN'T BE RESTORED: the game stays closed"), Toast.LENGTH_LONG).show()
                    onDone(false)
                    return@runOnUiThread
                }
                val started = gate.tryStart(now(), gone = gone, requesterAlive = requesterAlive || prepare != null)
                if (started) {
                    if (requesterAlive) {
                        activity.startActivity(intent)
                    } else {
                        val context = activity.applicationContext
                        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                } else if (requesterAlive) {
                    Toast.makeText(activity, tr("THE GAME IS STILL STARTING OR RUNNING: try again"), Toast.LENGTH_LONG).show()
                }
                onDone(started)
            }
        }
    }

    private fun now(): Long = SystemClock.uptimeMillis()

    /** The process of [name] is running: the app's own processes are all this lists. */
    private fun running(context: Context, name: String): Boolean =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.runningAppProcesses
            .orEmpty().any { it.processName == name }

    /** The game's process ends with its game: its core and its Ruby VM go with it. */
    fun endSelf() = Process.killProcess(Process.myPid())
}

/**
 * The launch lock, in the main process. A game started at a time (STARTED): its process may not be listed for a moment, so
 * a launch waits out [startupMs] before it trusts that the process is gone, unless it has seen the game's process alive
 * since the start ([observe], from the launches' polls). Every method is synchronized; the times are the caller's clock.
 * Pure, so the races are tested.
 */
class SusanooLaunchGate(private val startupMs: Long) {
    private enum class Phase { IDLE, STARTED }

    private var phase = Phase.IDLE
    private var at = 0L
    private var seenAlive = false

    /** A poll saw the game's process ([alive]): after a start, that proves the process is listed. */
    @Synchronized
    fun observe(alive: Boolean) {
        if (phase == Phase.STARTED && alive) seenAlive = true
    }

    /**
     * A launch that has seen the old process gone ([gone]) may start a game now: true, and the gate is STARTED from [now]. False
     * while the old process runs, when the requester is finishing ([requesterAlive]), or when a game was just started and
     * its process hasn't been seen since.
     */
    @Synchronized
    fun tryStart(now: Long, gone: Boolean, requesterAlive: Boolean): Boolean {
        if (!gone || !requesterAlive) return false
        val free = phase == Phase.IDLE || seenAlive || now - at >= startupMs
        if (!free) return false
        phase = Phase.STARTED
        at = now
        seenAlive = false
        return true
    }

    /** The phase's name, for tests and logs. */
    @Synchronized
    fun phaseName(): String = phase.name
}
