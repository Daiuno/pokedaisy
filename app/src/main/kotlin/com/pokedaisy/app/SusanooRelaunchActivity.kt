package com.pokedaisy.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import java.io.File

/**
 * A new start of a Susanoo game (docs/specs/susanoo-backend.md, "Restart" and "Saves"). A game's process ends with the game, so a
 * restart is a new process, started from the MAIN process: the game's activity closes and starts this one. This one waits
 * until the old process is gone, restores the save or backup the player chose (if any: [SusanooGameActivity.EXTRA_RESTORE]),
 * starts the game through [SusanooProcess.launch], and finishes. It shows nothing.
 */
class SusanooRelaunchActivity : ComponentActivity() {
    /**
     * The restore has run in this relaunch (or in the instance this one was re-created from, [STATE_RESTORED]). A second
     * run would back the already restored saves up again under a new stamp; two of them in the same second made the second
     * fail (BACKUP_FAILED, its stamp's folder existed), which is what the emulator's rotation showed.
     */
    @Volatile private var restored = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restored = savedInstanceState?.getBoolean(STATE_RESTORED) ?: false
        val game = intent?.getStringExtra(SusanooGameActivity.EXTRA_GAME)
        if (game == null) {
            finish()
            return
        }
        val gameFile = File(game)
        val restore = intent?.getStringExtra(SusanooGameActivity.EXTRA_RESTORE)?.let { File(it) }
        val restorer = restore?.let { SusanooSavesHost.restorer(this, gameFile, it) }
        // The restore is done once, however many launches it takes: a second run would back the (already restored) saves
        // up again under a new stamp. [restored] survives a re-creation (it is in the instance state), and the manifest's
        // configChanges keep a rotation from re-creating this activity at all.
        var attempts = 0
        val gameIntent = Intent(this, SusanooGameActivity::class.java).putExtra(SusanooGameActivity.EXTRA_GAME, game)
        // The old game's process can take longer to go than one launch waits (it shuts its CRuby down), and a launch that
        // saw it still running starts nothing. A restart promises the game comes back, so it asks again a few times before
        // it gives up.
        fun launch() {
            attempts++
            SusanooProcess.launch(
                this, gameIntent,
                restorer?.takeUnless { restored }?.let { prepare -> { prepare().also { restored = true } } },
            ) { started ->
                if (started) finish()
                else if (attempts < MAX_ATTEMPTS) window.decorView.postDelayed({ launch() }, RETRY_MS)
                else finish()
            }
        }
        launch()
    }

    /** Keeps [restored] across a re-creation of this activity: a new instance must not restore the same backup again. */
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_RESTORED, restored)
        super.onSaveInstanceState(outState)
    }

    companion object {
        /** The instance-state key of [restored]. */
        private const val STATE_RESTORED = "restored"

        /** How many launches a restart tries before it gives up (the game stayed closed, as the tab says). */
        const val MAX_ATTEMPTS = 4

        /** The wait between two attempts: the old process has longer than one launch's wait to end. */
        const val RETRY_MS = 6_000L
    }
}
