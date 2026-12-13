package com.pokedaisy.app

import com.pokedaisy.app.companion.SaveFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The SAVES tab's rows and save-file verdict (SusanooSaveList): only a RPG Maker save file counts, a save is judged by the
 * file that changed, and a LOAD's id points at a real file inside one of the two folders.
 */
class SusanooSaveListTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun File.write(rel: String, text: String, at: Long? = null): File =
        File(this, rel).apply {
            parentFile?.mkdirs()
            writeText(text)
            if (at != null) setLastModified(at)
        }

    private fun layout(): Triple<File, File, File> {
        val base = File(tmp.root, "susanoo")
        return Triple(File(base, "saves/s-1"), File(base, "backups/s-1"), File(tmp.root, "game/Game.ini"))
    }

    @Test fun onlyTheGamesSaveFilesAreSlots() {
        val (saves, _, _) = layout()
        saves.write("File A.rxdata", "a")
        saves.write("Save1.rvdata", "b")
        saves.write("Game.rvdata2", "c")
        saves.write("keybindings.mkxp1", "not a save")
        saves.write("susanoo-libretro.json", "{}")
        saves.write(".File B.rxdata", "hidden")
        saves.write("sub/File C.rxdata", "a subfolder's")
        assertEquals(
            listOf("Game.rvdata2", "Save1.rvdata", "File A.rxdata").sorted(),
            SusanooGameSaves.saveSlots(saves).map { it.rel }.sorted(),
        )
        // The whole folder still counts for backups and restores: the extension only narrows what is offered as a save.
        assertTrue(SusanooGameSaves.gameFiles(saves).map { it.rel }.contains("keybindings.mkxp1"))
    }

    @Test fun aSaveIsTheFileThatChanged() {
        val (saves, _, _) = layout()
        saves.write("File A.rxdata", "old", at = 1_000)
        saves.write("Backup000.rxdata", "backup", at = 1_000)
        val before = SusanooSaveList.snapshot(saves)
        // Nothing written: no verdict from the game's word alone.
        assertNull(SusanooSaveList.written(saves, before))
        // The slot the player was playing is rewritten: it is the one saved.
        saves.write("File A.rxdata", "new", at = 2_000)
        assertEquals("File A.rxdata", SusanooSaveList.written(saves, before))
    }

    @Test fun aNewFileCountsAndABackupYieldsToTheSlot() {
        val (saves, _, _) = layout()
        saves.write("File A.rxdata", "old", at = 1_000)
        val before = SusanooSaveList.snapshot(saves)
        saves.write("Backup000.rxdata", "the game's own backup", at = 5_000)
        saves.write("File B.rxdata", "another slot", at = 2_000)
        assertEquals("File B.rxdata", SusanooSaveList.written(saves, before))
        // Only a backup changed: it is the save, since it is all that changed.
        val later = SusanooSaveList.snapshot(saves)
        saves.write("Backup000.rxdata", "again", at = 9_000)
        assertEquals("Backup000.rxdata", SusanooSaveList.written(saves, later))
        // A folder read twice with nothing written between the reads has no save in it.
        val same = SusanooSaveList.snapshot(saves)
        assertNull(SusanooSaveList.changed(same.slots, same.slots))
        assertNull(SusanooSaveList.written(saves, same))
    }

    @Test fun aSaveOfTheSameLengthInTheSameSecondIsStillASave() {
        // A file system that answers the same write time and the same size must not hide a save: the bytes decide.
        val (saves, _, _) = layout()
        saves.write("File A.rxdata", "aaaa", at = 1_000)
        val before = SusanooSaveList.snapshot(saves)
        saves.write("File A.rxdata", "bbbb", at = 1_000)
        assertEquals(4L, before.slots.getValue("File A.rxdata").size)
        assertEquals("File A.rxdata", SusanooSaveList.written(saves, before))
    }

    @Test fun rowsAreTheFilesThenTheGamesBackupsThenTheHosts() {
        val (saves, backups, _) = layout()
        saves.write("File B.rxdata", "b", at = 1_000)
        saves.write("File A.rxdata", "a", at = 3_000)
        saves.write("Backup000.rxdata", "own", at = 2_000)
        saves.write("keybindings.mkxp1", "not a save")
        backups.resolve("20260101-000000").apply { mkdirs() }.resolve("File A.rxdata").writeText("old")
        backups.resolve("20261231-235959").apply { mkdirs() }.resolve("File A.rxdata").writeText("older")
        val rows = SusanooSaveList.rows(saves, backups, gameFileHint = "File A.rxdata", sessionFile = null)
        assertEquals(
            listOf("File A.rxdata", "File B.rxdata", "Backup000.rxdata", "backup:20261231-235959", "backup:20260101-000000"),
            rows.map { it.id },
        )
        assertEquals(
            listOf(
                SaveFiles.Row.Kind.GAME, SaveFiles.Row.Kind.GAME, SaveFiles.Row.Kind.OWN_BACKUP,
                SaveFiles.Row.Kind.HOST_BACKUP, SaveFiles.Row.Kind.HOST_BACKUP,
            ),
            rows.map { it.kind },
        )
        // The game names File A as its own: it is tagged until this session's own save names another.
        assertTrue(rows[0].current)
        assertTrue(!rows[1].current)
        val session = SusanooSaveList.rows(saves, backups, gameFileHint = "File A.rxdata", sessionFile = "File B.rxdata")
        assertTrue(session.first { it.id == "File B.rxdata" }.current)
        assertTrue(!session.first { it.id == "File A.rxdata" }.current)
        // A host backup counts its files and the size of all of them.
        val kept = rows.first { it.kind == SaveFiles.Row.Kind.HOST_BACKUP }
        assertEquals(1, kept.files)
        assertEquals("older".length.toLong(), kept.sizeBytes)
    }

    @Test fun anEmptyBackupFolderIsNotOffered() {
        val (saves, backups, _) = layout()
        saves.write("File A.rxdata", "a")
        backups.resolve("20260101-000000").apply { mkdirs() }.resolve("susanoo-libretro.json").writeText("{}")
        assertEquals(listOf("File A.rxdata"), SusanooSaveList.rows(saves, backups, null, null).map { it.id })
    }

    @Test fun aRowPointsAtItsFileOrItsBackupFolder() {
        val (saves, backups, _) = layout()
        saves.write("File A.rxdata", "a")
        saves.write("keybindings.mkxp1", "not a save")
        backups.resolve("20260101-000000").apply { mkdirs() }.resolve("File A.rxdata").writeText("old")
        assertEquals(File(saves, "File A.rxdata").path, SusanooSaveList.source(saves, backups, "File A.rxdata")?.path)
        assertEquals(File(backups, "20260101-000000").path, SusanooSaveList.source(saves, backups, "backup:20260101-000000")?.path)
        for (bad in listOf("keybindings.mkxp1", "nope.rxdata", "sub/File A.rxdata", "../File A.rxdata", "backup:", "backup:../x", "backup:2026/01")) {
            assertNull(bad, SusanooSaveList.source(saves, backups, bad))
        }
        assertNull(SusanooSaveList.source(saves, backups, "backup:20990101-000000"))
    }

    @Test fun theGamesOwnBackupsAreNamedByTheEngine() {
        assertTrue(SusanooSaveList.ownBackup("Backup000.rxdata"))
        assertTrue(!SusanooSaveList.ownBackup("File A.rxdata"))
    }

    /** A game that names its slots and can load one: those rows are the game's own load, everything else isn't. */
    @Test fun rowsSayHowEachOneCanBeLoaded() {
        val (saves, backups, _) = layout()
        saves.write("File A.rxdata", "a")
        saves.write("File B.rxdata", "b")
        saves.write("Backup000.rxdata", "own backup")
        saves.write("Game.rxdata", "an old save the game doesn't name")
        backups.resolve("20260101-000000").apply { mkdirs() }.resolve("File A.rxdata").writeText("old")
        val loadable = SusanooSaveList.Loadable(slots = listOf("File A.rxdata", "File B.rxdata"), api = true)
        val rows = SusanooSaveList.rows(saves, backups, null, null, loadable)
        fun loadOf(id: String) = rows.first { it.id == id }.load
        // The game names these two and can load them itself: LOAD plays exactly those bytes.
        assertEquals(SaveFiles.Row.Load.SLOT, loadOf("File A.rxdata"))
        assertEquals(SaveFiles.Row.Load.SLOT, loadOf("File B.rxdata"))
        // The game's own backup and a file it doesn't name are listed and read, never promised as a continue.
        assertEquals(SaveFiles.Row.Load.NONE, loadOf("Backup000.rxdata"))
        assertEquals(SaveFiles.Row.Load.NONE, loadOf("Game.rxdata"))
        // A host backup is the folder put back, which its Continue then reads: a restart, said as one.
        assertEquals(SaveFiles.Row.Load.RESTART, loadOf(SusanooSaveList.BACKUP_PREFIX + "20260101-000000"))
        assertEquals(1, SusanooSaveList.slotOf("File B.rxdata", loadable))
        assertNull(SusanooSaveList.slotOf("Game.rxdata", loadable))
        assertNull(SusanooSaveList.slotOf(SusanooSaveList.BACKUP_PREFIX + "20260101-000000", loadable))
    }

    /** A game with one save file and no load API: its Continue reads that very file, so that row is a restart. */
    @Test fun aSingleFileGamesOwnFileIsWhatItsContinueReads() {
        val (saves, backups, _) = layout()
        saves.write("Game.rxdata", "the only save")
        saves.write("Backup000.rxdata", "own backup")
        val loadable = SusanooSaveList.Loadable(slots = listOf("Game.rxdata"), api = false, continueName = "Game.rxdata")
        val rows = SusanooSaveList.rows(saves, backups, null, null, loadable)
        assertEquals(SaveFiles.Row.Load.RESTART, rows.first { it.id == "Game.rxdata" }.load)
        assertEquals(SaveFiles.Row.Load.NONE, rows.first { it.id == "Backup000.rxdata" }.load)
    }

    /** Nothing said about loading (an older preload): no row promises a continue of bytes that were never selected. */
    @Test fun noLoadAbilityPromisesNothingForFiles() {
        val (saves, backups, _) = layout()
        saves.write("File A.rxdata", "a")
        saves.write("Backup000.rxdata", "own backup")
        val rows = SusanooSaveList.rows(saves, backups, null, null)
        assertEquals(listOf(SaveFiles.Row.Load.NONE), rows.filter { it.kind != SaveFiles.Row.Kind.HOST_BACKUP }.map { it.load }.distinct())
    }

    /** A plugin that saves elsewhere in the folder still counts as having saved: the whole folder is the second look. */
    @Test fun aSaveOutsideTheListedFilesStillCounts() {
        val (saves, _, _) = layout()
        saves.write("File A.rxdata", "a")
        val before = SusanooSaveList.snapshot(saves)
        // Another extension, in a subfolder: never listed as a slot, still written by the game's own plugin.
        saves.write("plugin/state.rvdata2", "bytes", at = 5_000)
        assertEquals("plugin/state.rvdata2", SusanooSaveList.written(saves, before))
        // The game's own backups are not saves: a backup folder written alone isn't the game saving.
        val later = SusanooSaveList.snapshot(saves)
        saves.write("backups/File A/File A_20260101000000.rxdata", "copy", at = 9_000)
        assertNull(SusanooSaveList.written(saves, later))
    }
}
