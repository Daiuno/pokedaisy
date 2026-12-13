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
        assertNull(SusanooSaveList.changed(same, same))
        assertNull(SusanooSaveList.written(saves, same))
    }

    @Test fun aSaveOfTheSameLengthInTheSameSecondIsStillASave() {
        // A file system that answers the same write time and the same size must not hide a save: the bytes decide.
        val (saves, _, _) = layout()
        saves.write("File A.rxdata", "aaaa", at = 1_000)
        val before = SusanooSaveList.snapshot(saves)
        saves.write("File A.rxdata", "bbbb", at = 1_000)
        assertEquals(4L, before.getValue("File A.rxdata").size)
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
}
