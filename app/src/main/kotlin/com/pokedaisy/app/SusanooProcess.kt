package com.pokedaisy.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.widget.Toast
import com.pokedaisy.app.companion.i18n.tr
import kotlin.concurrent.thread

/**
 * The Susanoo backend's process ([SusanooGameActivity] runs in `:susanoo`). One game per process: the core's Ruby VM is
 * single use, so the process ends with its game ([endSelf]) and the next one waits until the old process is gone
 * ([launch]), never sharing it.
 */
object SusanooProcess {
    const val PROCESS_SUFFIX = ":susanoo"

    fun processName(context: Context): String = context.packageName + PROCESS_SUFFIX

    /**
     * Waits until [alive] is false: true as soon as it is, false once [timeoutMs] has passed (checked every [stepMs] by
     * [sleep]). Pure, so the wait is tested without a device.
     */
    fun awaitGone(alive: () -> Boolean, sleep: (Long) -> Unit, timeoutMs: Long = 5_000, stepMs: Long = 50): Boolean {
        var waited = 0L
        while (alive()) {
            if (waited >= timeoutMs) return false
            sleep(stepMs)
            waited += stepMs
        }
        return true
    }

    /** Starts [intent] (a [SusanooGameActivity]) once no earlier game's process is left, from a thread of its own. */
    fun launch(activity: Activity, intent: Intent) {
        val name = processName(activity)
        thread(name = "susanoo-launch") {
            val gone = awaitGone(alive = { running(activity, name) }, sleep = { Thread.sleep(it) })
            activity.runOnUiThread {
                if (gone) activity.startActivity(intent)
                else Toast.makeText(activity, tr("THE GAME'S PROCESS IS STILL RUNNING: try again"), Toast.LENGTH_LONG).show()
            }
        }
    }

    /** The process of [name] is running: the app's own processes are all this lists. */
    private fun running(context: Context, name: String): Boolean =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.runningAppProcesses
            .orEmpty().any { it.processName == name }

    /** The game's process ends with its game: its core and its Ruby VM go with it. */
    fun endSelf() = Process.killProcess(Process.myPid())
}
