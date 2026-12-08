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
        val prepare = restore?.let { SusanooSavesHost.restorer(this, gameFile, it) }
        SusanooProcess.launch(
            this,
            Intent(this, SusanooGameActivity::class.java).putExtra(SusanooGameActivity.EXTRA_GAME, game),
            prepare,
        ) { finish() }
    }
}
