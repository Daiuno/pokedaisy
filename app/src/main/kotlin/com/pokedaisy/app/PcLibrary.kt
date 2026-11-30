package com.pokedaisy.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * PC fan games in the library (FeatureFlags.pcGames; docs/manual/pc-games.md): every game is one of its games, a
 * `<title>.pcgame` marker file the app keeps in `files/pc-library/` holding the path of the game's `Game.ini`. Every
 * game's own file has the same name, and the library keys names, covers, favorites and the rest by its file: a marker per
 * game gives each its own. The games are those in `pc/games` ([PcGames.list]) and any found in the linked ROMs folders
 * ([RomFolder.scan] writes them down, [linkedFile]). [sync] keeps the markers in step; [cover] gives a game the title
 * picture from its own files; [import] unpacks a downloaded game into `pc/games`.
 */
object PcLibrary {
    const val EXTENSION = "pcgame"

    fun isMarker(f: File): Boolean = f.extension.equals(EXTENSION, ignoreCase = true)

    private fun dir(context: Context) = File(context.filesDir, "pc-library")

    /** The games [RomFolder.scan] found in the linked ROMs folders, one `Game.ini` path a line. */
    fun linkedFile(context: Context) = File(context.filesDir, "pc-folder-scan.txt")

    /** [marker]'s game (its Game.ini), if it's still there. */
    fun iniOf(marker: File): File? =
        runCatching { File(marker.readText().trim()) }.getOrNull()?.takeIf { it.isFile }

    /** [marker]'s game's name: Game.ini's title, as the TOOLS cards had it. */
    fun title(marker: File): String =
        iniOf(marker)?.let { PcGames.displayTitle(PcGames.titleOf(it) ?: it.parentFile?.name.orEmpty()) }
            ?: GameTitles.tidy(marker.nameWithoutExtension)

    /** The games in `pc/games` and the linked folders' (from their last scan), each once. */
    fun games(context: Context, prefs: Prefs): List<PcGames.Game> {
        val roots = prefs.romsFolders
        val linked = runCatching { linkedFile(context).readLines() }.getOrDefault(emptyList())
            .map(String::trim).filter { it.isNotEmpty() }.map(::File)
            .filter { ini -> ini.isFile && roots.any { ini.absolutePath.startsWith("$it/") } }
            .map { PcGames.Game(it, PcGames.displayTitle(PcGames.titleOf(it) ?: it.parentFile?.name.orEmpty())) }
        return (PcGames.list(context) + linked).distinctBy { RomFolder.canonical(it.ini.path) }
    }

    /**
     * The library's markers, one per game ([games]): a new game gets one named after its title (" (2)" for a second copy),
     * a game that's gone loses its. A marker keeps its name while its game stays, so its favorite, name and cover stay
     * too; a game that comes back (a card put back in) gets the same name again. Cheap: lists folders, reads small files.
     */
    @Synchronized
    fun sync(context: Context, prefs: Prefs): List<File> {
        if (!FeatureFlags.pcGames(context)) return emptyList()
        val d = dir(context).apply { mkdirs() }
        val existing = d.listFiles { f -> isMarker(f) }.orEmpty()
            .associateBy { runCatching { it.readText().trim() }.getOrDefault("") }
        val wanted = games(context, prefs)
        val kept = ArrayList<File>()
        val taken = existing.values.mapTo(HashSet()) { it.name.lowercase() }
        for (game in wanted) {
            existing[game.ini.path]?.let { kept += it; continue }
            val base = fileName(game.title)
            var name = "$base.$EXTENSION"
            var n = 2
            while (name.lowercase() in taken) name = "$base ($n).$EXTENSION".also { n++ }
            val marker = File(d, name)
            runCatching { marker.writeText(game.ini.path) }.onSuccess { kept += marker; taken += name.lowercase() }
        }
        val keptPaths = kept.mapTo(HashSet()) { it.absolutePath }
        existing.values.filter { it.absolutePath !in keptPaths }.forEach { it.delete() }
        // A game without a cover yet gets its title picture, off this thread (the library may be asking from its own).
        val covers = File(AppStorage.root(context), "covers")
        // ...or one made by an older rule (COVER_SOURCE), unless the player picked it.
        val bare = kept.filter {
            !File(covers, "${it.name}.png").isFile ||
                (!prefs.romCoverManual(it.name) && prefs.romCoverSource(it.name) != COVER_SOURCE && it.absolutePath !in coverTried)
        }
        coverTried += bare.map { it.absolutePath }
        if (bare.isNotEmpty()) Thread({
            // Only when one was made: the redraw asks for the list again, and a game with no title picture would loop.
            if (bare.map { m -> cover(m, File(covers, "${m.name}.png"), prefs) }.any { it }) onCovers()
        }, "pokedaisy-pc-covers").apply { isDaemon = true; start() }
        return kept
    }

    /** What [Prefs.romCoverSource] says of a cover [cover] made: a game whose cover says otherwise gets it made again. */
    const val COVER_SOURCE = "PC_TITLE_2"
    /** The markers [sync] already tried a cover for this run (a game with no title picture isn't tried on every redraw). */
    private val coverTried: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** Runs after [sync] gave games their covers (the library redraws). Any thread. */
    @Volatile var onCovers: () -> Unit = {}

    /** [title] as a file name: no path separators or characters some file systems refuse. */
    internal fun fileName(title: String): String =
        title.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), " ").replace(Regex("\\s+"), " ").trim().trimStart('.').ifEmpty { "PC game" }

    /**
     * [marker]'s cover: the game's own title picture (Essentials keeps it in `Graphics/Titles/`), copied to [coverFile];
     * never fetched or bundled. False if the game has none.
     */
    fun cover(marker: File, coverFile: File, prefs: Prefs? = null): Boolean {
        val pic = titlePicture(iniOf(marker)?.parentFile ?: return false) ?: return false
        val ok = runCatching {
            coverFile.parentFile?.mkdirs()
            val tmp = File(coverFile.path + ".tmp")
            pic.copyTo(tmp, overwrite = true)
            tmp.renameTo(coverFile) || run { tmp.delete(); false }
        }.getOrDefault(false)
        if (ok) prefs?.setRomCoverSource(marker.name, COVER_SOURCE)
        return ok
    }

    /**
     * The picture of [game]'s title screen. Essentials games keep it in `Graphics/Titles/` under names of their own, next to
     * strips, logos and credits pages, so only full-screen pictures count (the games' 512 x 384 or more, [pngSize]), by name:
     * one with a logo on it (Infinite Fusion's gen1_bg_logo), `sp` / `sp1`... (Reborn, Rejuvenation), the first frame of an
     * animated `splash` folder (Insurgence), `title`, `splash` (Essentials' own), else the largest that isn't a credits,
     * intro or effect picture. Checked on each game's folder (PcLibraryTest).
     */
    internal fun titlePicture(game: File): File? {
        val dir = File(game, "Graphics/Titles")
        val loose = dir.listFiles { f -> f.isFile && f.extension.equals("png", true) }.orEmpty().toList()
        val frames = dir.listFiles { f -> f.isDirectory && f.name.lowercase().startsWith("splash") }.orEmpty().sortedBy { it.name }
            .mapNotNull { d -> d.listFiles { f -> f.isFile && f.extension.equals("png", true) }?.minByOrNull { it.name } }
        val full = (loose + frames).filter { f -> pngSize(f)?.let { (w, h) -> w >= 480 && h >= 360 } == true }
        fun skip(f: File) = f.nameWithoutExtension.lowercase().let { n ->
            listOf("credit", "intro", "start", "overlay", "effect", "bars", "loading", "press", "selector").any { it in n }
        }
        fun score(f: File): Int {
            val n = f.nameWithoutExtension.lowercase()
            return when {
                skip(f) -> -1
                "logo" in n -> 100
                Regex("^sp\\d*$").matches(n) -> 90 - (n.removePrefix("sp").toIntOrNull() ?: 0).coerceAtMost(9)
                // The animation's first folder first (splash0, then splash1...).
                f in frames -> 80 - frames.indexOf(f).coerceAtMost(9)
                n.startsWith("title") -> 70
                n == "splash" -> 50
                else -> 0
            }
        }
        val best = full.maxWithOrNull(compareBy<File>({ score(it) }, { it.length() }))
        return best?.takeIf { score(it) >= 0 }
    }

    /** A PNG's width and height from its header, or null if it isn't one. */
    internal fun pngSize(f: File): Pair<Int, Int>? = runCatching {
        f.inputStream().use { input ->
            val h = ByteArray(24)
            if (input.read(h) < 24 || h[1] != 'P'.code.toByte() || h[2] != 'N'.code.toByte() || h[3] != 'G'.code.toByte()) return null
            fun int(at: Int) = (h[at].toInt() and 0xFF shl 24) or (h[at + 1].toInt() and 0xFF shl 16) or (h[at + 2].toInt() and 0xFF shl 8) or (h[at + 3].toInt() and 0xFF)
            int(16) to int(20)
        }
    }.getOrNull()

    /** Deletes [marker]'s game when it's one in `pc/games` (the app's own copy), then the marker. Blocking. */
    fun delete(context: Context, marker: File): Boolean {
        val ini = iniOf(marker)
        val games = PcGames.gamesDir(context).canonicalFile
        val root = ini?.parentFile?.let { folder -> generateSequence(folder.canonicalFile) { it.parentFile }.firstOrNull { it.parentFile == games } }
        val ok = root == null || root.deleteRecursively()
        if (ok) marker.delete()
        return ok
    }

    /** Whether DELETE can remove [marker]'s game: only the app's own copies in `pc/games`, never a linked folder's. */
    fun deletable(context: Context, marker: File): Boolean {
        val games = PcGames.gamesDir(context).canonicalPath
        return iniOf(marker)?.canonicalPath?.startsWith("$games/") == true
    }

    // ---- ADD A PC GAME ----------------------------------------------------------------------------------------------

    /** What [import] ended with. */
    sealed class Imported {
        class Done(val title: String, val ini: File) : Imported()
        class Failed(val message: String) : Imported()
    }

    /**
     * Unpacks the game archive at [uri] (a `.zip` or `.7z`, as the games' websites hand them out) into `pc/games`, under its
     * title. [progress] gets 0..1 as it reads; [cancelled] stops it. Blocking, never on the UI thread. Every entry stays
     * inside the game's folder (a `..` or an absolute name is refused), and nothing is left behind when it stops.
     */
    fun import(context: Context, uri: Uri, progress: (Float) -> Unit, cancelled: () -> Boolean): Imported {
        val name = displayName(context, uri) ?: "game.zip"
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("zip", "7z")) return Imported.Failed(com.pokedaisy.app.companion.i18n.tr("Pick the game's .zip or .7z file"))
        val games = PcGames.gamesDir(context).apply { mkdirs() }
        val work = File(games, ".importing-${System.currentTimeMillis()}")
        try {
            work.mkdirs()
            val total = fileSize(context, uri)
            if (ext == "zip") unzip(context, uri, work, total, progress, cancelled)
            else un7z(context, uri, work, total, progress, cancelled)
            if (cancelled()) return Imported.Failed(com.pokedaisy.app.companion.i18n.tr("Stopped"))
            val ini = work.walkTopDown().maxDepth(4).filter { it.isFile && it.name.equals("Game.ini", true) }
                .minByOrNull { it.path.count { c -> c == '/' } }
                ?: return Imported.Failed(com.pokedaisy.app.companion.i18n.tr("There's no Game.ini in it: it isn't a PC game PokéDaisy can play"))
            val root = ini.parentFile!!
            val title = PcGames.displayTitle(PcGames.titleOf(ini) ?: name.substringBeforeLast('.'))
            val base = fileName(title)
            var dest = File(games, base)
            var n = 2
            while (dest.exists()) dest = File(games, "$base ($n)").also { n++ }
            if (!root.renameTo(dest)) return Imported.Failed(com.pokedaisy.app.companion.i18n.tr("The game couldn't be put in place"))
            return Imported.Done(title, File(dest, ini.name))
        } catch (e: IOException) {
            val noSpace = e.message.orEmpty().contains("ENOSPC") || e.message.orEmpty().contains("No space", ignoreCase = true)
            return Imported.Failed(
                if (noSpace) com.pokedaisy.app.companion.i18n.tr("There isn't enough free space for the game")
                else com.pokedaisy.app.companion.i18n.tr("The file couldn't be read: {0}", e.message.orEmpty()),
            )
        } catch (e: SecurityException) {
            return Imported.Failed(com.pokedaisy.app.companion.i18n.tr("The file couldn't be read: {0}", e.message.orEmpty()))
        } finally {
            work.deleteRecursively()
        }
    }

    /** Where [entry] goes under [into], or null for a name that would leave it. */
    internal fun target(into: File, entry: String): File? {
        val clean = entry.replace('\\', '/').trimStart('/')
        if (clean.isEmpty() || clean.split('/').any { it == ".." } || entry.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(entry)) return null
        val out = File(into, clean)
        return out.takeIf { it.canonicalPath.startsWith(into.canonicalPath + File.separator) }
    }

    private fun unzip(context: Context, uri: Uri, into: File, total: Long, progress: (Float) -> Unit, cancelled: () -> Boolean) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("can't open the file")
        val counted = Counting(input.buffered(1 shl 16))
        ZipInputStream(counted).use { zip ->
            val buf = ByteArray(1 shl 16)
            var lastReport = 0L
            while (true) {
                val e = zip.nextEntry ?: break
                if (cancelled()) return
                val out = target(into, e.name) ?: continue
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                out.outputStream().use { o ->
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        if (total > 0 && counted.count - lastReport > (1 shl 20)) {
                            lastReport = counted.count
                            progress((counted.count.toFloat() / total).coerceIn(0f, 1f))
                            if (cancelled()) return
                        }
                    }
                }
            }
        }
        progress(1f)
    }

    private fun un7z(context: Context, uri: Uri, into: File, total: Long, progress: (Float) -> Unit, cancelled: () -> Boolean) {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("can't open the file")
        pfd.use {
            java.io.FileInputStream(it.fileDescriptor).channel.use { channel ->
                org.apache.commons.compress.archivers.sevenz.SevenZFile.builder().setSeekableByteChannel(channel).get().use { sz ->
                    val buf = ByteArray(1 shl 16)
                    val unpacked = sz.entries.filter { !it.isDirectory }.sumOf { e -> e.size.coerceAtLeast(0) }.coerceAtLeast(1)
                    var done = 0L
                    while (true) {
                        val e = sz.nextEntry ?: break
                        if (cancelled()) return
                        val out = target(into, e.name) ?: continue
                        if (e.isDirectory) { out.mkdirs(); continue }
                        out.parentFile?.mkdirs()
                        out.outputStream().use { o ->
                            while (true) {
                                val n = sz.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                done += n
                            }
                        }
                        progress((done.toFloat() / unpacked).coerceIn(0f, 1f))
                    }
                }
            }
        }
        progress(1f)
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun fileSize(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        }
    }.getOrNull() ?: -1L

    private class Counting(input: InputStream) : FilterInputStream(input) {
        var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
        override fun skip(n: Long): Long = super.skip(n).also { count += it }
    }
}
