package com.pokedaisy.app

import java.io.File

/** Stand-in for PC fan games in the library (the app's PcLibrary.kt reads Android's content resolver): none in the preview. */
object PcLibrary {
    const val EXTENSION = "pcgame"
    fun isMarker(f: File): Boolean = f.extension.equals(EXTENSION, ignoreCase = true)
    fun linkedFile(context: android.content.Context) = File(System.getProperty("java.io.tmpdir"), "pc-folder-scan.txt")
    fun iniOf(marker: File): File? = null
    fun title(marker: File): String = marker.nameWithoutExtension
    fun sync(context: android.content.Context, prefs: Prefs): List<File> = emptyList()
    @Volatile var onCovers: () -> Unit = {}
    fun cover(marker: File, coverFile: File, prefs: Prefs? = null): Boolean = false
    fun delete(context: android.content.Context, marker: File): Boolean = false
    fun deletable(context: android.content.Context, marker: File): Boolean = false

    sealed class Imported {
        class Done(val title: String, val ini: File) : Imported()
        class Failed(val message: String) : Imported()
    }

    fun import(context: android.content.Context, uri: android.net.Uri, progress: (Float) -> Unit, cancelled: () -> Boolean): Imported =
        Imported.Failed("")
}
