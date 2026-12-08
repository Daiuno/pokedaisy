package com.pokedaisy.app

/** Stand-ins for PC fan games' list and activity (a prototype behind FeatureFlags.pcGames, off in the preview). */
object PcGames {
    class Game(val title: String, val ini: java.io.File)
    fun list(context: android.content.Context): List<Game> = emptyList()
    fun hasOwnCore(context: android.content.Context): Boolean = false
}

class PcGameActivity : androidx.activity.ComponentActivity() {
    companion object {
        const val EXTRA_GAME = "game"
    }
}

/** Stand-ins for the Susanoo PC backend (SusanooBackend.kt, SusanooProcess.kt, SusanooGameActivity.kt): off in the preview. */
object SusanooBackend {
    enum class Refusal { OFF, API_TOO_OLD, ABI_UNSUPPORTED, NOT_PACKAGED }
    fun refusal(context: android.content.Context): Refusal? = Refusal.OFF
}

object SusanooProcess {
    fun launch(activity: android.app.Activity, intent: android.content.Intent) {}
}

class SusanooGameActivity : androidx.activity.ComponentActivity() {
    companion object {
        const val EXTRA_GAME = "game"
    }
}
