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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val game = intent?.getStringExtra(SusanooGameActivity.EXTRA_GAME)
        if (game == null) {
            finish()
            return
        }
        val gameFile = File(game)
        val restore = intent?.getStringExtra(SusanooGameActivity.EXTRA_RESTORE)?.let { File(it) }
        val restorer = restore?.let { SusanooSavesHost.restorer(this, gameFile, it) }
        // The restore is done once, however many launches it takes: a second run would back the (already restored) saves
        // up again under a new stamp.
        var restored = false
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

    companion object {
        /** How many launches a restart tries before it gives up (the game stayed closed, as the tab says). */
        const val MAX_ATTEMPTS = 4

        /** The wait between two attempts: the old process has longer than one launch's wait to end. */
        const val RETRY_MS = 6_000L
    }
}
