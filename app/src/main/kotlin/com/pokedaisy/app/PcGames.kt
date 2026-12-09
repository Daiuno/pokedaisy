package com.pokedaisy.app

import android.content.Context
import java.io.File

/**
 * PC fan games' files (FeatureFlags.pcGames, a prototype). Everything sits under the app's external files, where adb
 * and a file manager reach it:
 *
 * - `pc/games/<folder>/Game.ini` (or one folder deeper): each game, as its developers ship it. The library's PC games
 *   ([PcLibrary]) and the Susanoo backend ([SusanooBackend]) read them from here.
 * - `pc/susanoo/`: the Susanoo backend's own files ([SusanooBackend.root]).
 *
 * The mkxp-z host that once played these (its core, preloads, save and resume states under `pc/cores`, `pc/saves`,
 * `pc/states`) is removed from the app. Nothing already on the device under those folders is deleted or moved.
 */
object PcGames {
    class Game(val ini: File, val title: String)

    fun root(context: Context): File = File(AppStorage.root(context), "pc")
    fun gamesDir(context: Context) = File(root(context), "games")

    /** The games in `pc/games`: a Game.ini in a folder there, or in a folder inside one (a repo's zip unpacks so). */
    fun list(context: Context): List<Game> {
        val dirs = gamesDir(context).apply { mkdirs() }.listFiles()?.filter { it.isDirectory }.orEmpty()
        return dirs.mapNotNull { dir ->
            val ini = File(dir, "Game.ini").takeIf { it.isFile }
                ?: dir.listFiles()?.filter { it.isDirectory }?.map { File(it, "Game.ini") }?.firstOrNull { it.isFile }
            ini?.let { Game(it, displayTitle(titleOf(it) ?: dir.name)) }
        }.sortedBy { it.title.lowercase() }
    }

    /**
     * The card's name: Game.ini's title, but Infinite Fusion's is a bare "infinitefusion" (the folder of its repo), so the
     * games whose title is a known run-together word get their real name. The save folder still goes by Game.ini's.
     */
    fun displayTitle(title: String): String = KNOWN_TITLES[title.lowercase().filter { it.isLetterOrDigit() }] ?: title

    private val KNOWN_TITLES = mapOf("infinitefusion" to "Pokemon Infinite Fusion")

    /** Game.ini's `Title=`, the name the game shows (and the core names its save folder after). */
    fun titleOf(ini: File): String? = runCatching {
        ini.readLines(Charsets.UTF_8).firstOrNull { it.trim().startsWith("Title=", ignoreCase = true) }
            ?.substringAfter('=')?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
