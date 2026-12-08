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

    /** Starts [intent] (a [SusanooGameActivity]) from [activity], once no earlier game's process is left and nothing else is launching. */
    fun launch(activity: Activity, intent: Intent) {
        val name = processName(activity)
        if (!gate.begin(now(), alive = running(activity, name))) {
            Toast.makeText(activity, tr("THE GAME IS STILL STARTING OR RUNNING: try again"), Toast.LENGTH_SHORT).show()
            return
        }
        thread(name = "susanoo-launch") {
            val gone = awaitGone(alive = { running(activity, name) }, sleep = { Thread.sleep(it) })
            activity.runOnUiThread {
                // The requesting activity may have finished while we waited: a launch from it is dropped, the gate released.
                val requesterAlive = !activity.isFinishing && !activity.isDestroyed
                if (gate.resolve(gone = gone, requesterAlive = requesterAlive, now = now())) activity.startActivity(intent)
                else if (!gone) Toast.makeText(activity, tr("THE GAME IS STILL STARTING OR RUNNING: try again"), Toast.LENGTH_LONG).show()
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
 * The launch lock, in the main process. Phases: IDLE (a launch may begin), WAITING (one launch is waiting for the old
 * process to end: no other may begin), STARTED (a game was started at a time: a new launch waits out [startupMs] and needs
 * the process gone). Every method is synchronized; the times are the caller's clock. Pure, so the races are tested.
 */
class SusanooLaunchGate(private val startupMs: Long) {
    private enum class Phase { IDLE, WAITING, STARTED }

    private var phase = Phase.IDLE
    private var at = 0L

    /** A launch may begin: true when it moved the gate to WAITING. [alive]: the game's process is listed now. */
    @Synchronized
    fun begin(now: Long, alive: Boolean): Boolean = when (phase) {
        Phase.IDLE -> enter(now)
        Phase.WAITING -> false
        Phase.STARTED -> if (now - at >= startupMs && !alive) enter(now) else false
    }

    /**
     * The waiting launch ends: [gone] (the old process ended) and [requesterAlive] (its activity is still on screen) mean the
     * game starts now (STARTED, true); anything else releases the gate (IDLE, false).
     */
    @Synchronized
    fun resolve(gone: Boolean, requesterAlive: Boolean, now: Long): Boolean {
        if (phase != Phase.WAITING) return false
        return if (gone && requesterAlive) {
            phase = Phase.STARTED
            at = now
            true
        } else {
            phase = Phase.IDLE
            false
        }
    }

    /** The phase's name, for tests and logs. */
    @Synchronized
    fun phaseName(): String = phase.name

    private fun enter(now: Long): Boolean {
        phase = Phase.WAITING
        at = now
        return true
    }
}
