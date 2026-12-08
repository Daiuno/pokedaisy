package com.pokedaisy.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * RESTART GAME in a Susanoo game (docs/specs/susanoo-backend.md). A game's process ends with the game, so a restart is a new
 * process, started from the MAIN process: the game's activity closes, starts this one, and this one starts the game through
 * [SusanooProcess.launch] once the old process is gone, then finishes. It shows nothing.
 */
class SusanooRelaunchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val game = intent?.getStringExtra(SusanooGameActivity.EXTRA_GAME)
        if (game == null) {
            finish()
            return
        }
        SusanooProcess.launch(
            this,
            Intent(this, SusanooGameActivity::class.java).putExtra(SusanooGameActivity.EXTRA_GAME, game),
        ) { finish() }
    }
}
