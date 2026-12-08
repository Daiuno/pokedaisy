package com.pokedaisy.app

import com.pokedaisy.app.SusanooGameSaves.Restore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The save folder as Essentials (Infinite Fusion) leaves it on the device: slots at the top (`File A.rxdata` ...), the game's own
 * backups in a subfolder (`backups/File A/File A_<stamp>.rxdata`), the engine's configuration (`susanoo-libretro.json`).
 * The list shows only the slots; the host's backups and restores keep the subfolder whole.
 */
class SusanooSaveLayoutTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun File.write(rel: String, text: String): File = File(this, rel).apply { parentFile?.mkdirs(); writeText(text) }

    /** The game's folders as the device has them (the slots A, B, C; the game's own backup of A; the engine's file). */
    private fun device(): Triple<File, File, File> {
        val base = File(tmp.root, "susanoo")
        val saves = File(base, "saves/s-1")
        val backups = File(base, "backups/s-1")
        saves.write("File A.rxdata", "slot A").setLastModified(3_000)
        saves.write("File B.rxdata", "slot B").setLastModified(2_000)
        saves.write("File C.rxdata", "slot C").setLastModified(1_000)
        saves.write("backups/File A/File A_20261208184929.rxdata", "the game's own backup of A")
        saves.write("susanoo-libretro.json", "{}")
        saves.write(".File D.rxdata.tmp", "temp")
        return Triple(saves, backups, File(tmp.root, "game/Game.ini"))
    }

    private fun slotNames(saves: File) = SusanooGameSaves.currentSaves(saves).map { it.rel }

    @Test fun theListShowsTheSlotsOnly() {
        val (saves, _, _) = device()
        assertEquals(listOf("File A.rxdata", "File B.rxdata", "File C.rxdata"), slotNames(saves))
    }

    @Test fun theGamesOwnBackupIsNotAnEntry() {
        val (saves, _, _) = device()
        assertFalse(slotNames(saves).any { it.contains("backups") || it.contains("File A_") })
    }

    @Test fun theEngineFileIsNeitherAnEntryNorBackedUp() {
        val (saves, backups, _) = device()
        assertFalse(slotNames(saves).any { it.startsWith("susanoo-") })
        assertEquals(SusanooSaves.BackupOutcome.Kept::class, SusanooSaves.backupOutcome(saves, backups, "20260101-000000")::class)
        val kept = File(backups, "20260101-000000")
        assertFalse(File(kept, "susanoo-libretro.json").exists())
        assertFalse(File(kept, ".File D.rxdata.tmp").exists())
    }

    @Test fun aHostBackupKeepsTheGamesSubfolderWhole() {
        val (saves, backups, _) = device()
        SusanooSaves.backupOutcome(saves, backups, "20260101-000000")
        assertEquals("the game's own backup of A", File(backups, "20260101-000000/backups/File A/File A_20261208184929.rxdata").readText())
    }

    @Test fun aSingleSlotRestoreLeavesTheGamesBackupsAlone() {
        val (saves, backups, _) = device()
        val fromBackup = File(backups, "20250101-000000").apply { mkdirs() }.resolve("File B.rxdata").apply { writeText("older B") }
        val r = SusanooGameSaves.restore(saves, backups, fromBackup, stamp = "20260102-000000") as Restore.Restored
        assertEquals(1, r.copied)
        assertEquals(0, r.removed)
        assertEquals("older B", File(saves, "File B.rxdata").readText())
        assertEquals("slot A", File(saves, "File A.rxdata").readText())
        assertEquals("the game's own backup of A", File(saves, "backups/File A/File A_20261208184929.rxdata").readText())
    }

    @Test fun thePreRestoreBackupIncludesTheGamesBackups() {
        val (saves, backups, _) = device()
        val older = File(backups, "20250101-000000").apply { mkdirs() }
        older.resolve("File A.rxdata").writeText("older A")
        val r = SusanooGameSaves.restore(saves, backups, older, stamp = "20260102-000000") as Restore.Restored
        assertEquals("20260102-000000", r.backup)
        // the save folder as it was, subfolder and all, is what the pre-restore backup holds
        assertEquals("the game's own backup of A", File(backups, "20260102-000000/backups/File A/File A_20261208184929.rxdata").readText())
        assertEquals("slot B", File(backups, "20260102-000000/File B.rxdata").readText())
    }

    @Test fun aFullBackupRestoreBringsTheGamesBackupsBack() {
        val (saves, backups, _) = device()
        // a backup taken while the game had its backup of A as it was then
        val older = File(backups, "20250101-000000").apply { mkdirs() }
        older.resolve("File A.rxdata").writeText("older A")
        older.resolve("backups/File A").apply { mkdirs() }.resolve("File A_20250101000000.rxdata").writeText("the older backup")
        val r = SusanooGameSaves.restore(saves, backups, older, stamp = "20260102-000000") as Restore.Restored
        // the older backup's subfolder file is in the save folder now, and the newer one is kept in the pre-restore backup
        assertEquals("the older backup", File(saves, "backups/File A/File A_20250101000000.rxdata").readText())
        assertEquals("the game's own backup of A", File(backups, "20260102-000000/backups/File A/File A_20261208184929.rxdata").readText())
        assertEquals("older A", File(saves, "File A.rxdata").readText())
        // exact equality: what the backup doesn't have is removed from the saves, only once its bytes are kept in the pre-restore
        // backup. That covers the slots B and C and the game's newer backup of A (all of them kept there).
        assertFalse(File(saves, "File B.rxdata").exists())
        assertFalse(File(saves, "File C.rxdata").exists())
        assertFalse(File(saves, "backups/File A/File A_20261208184929.rxdata").exists())
        assertEquals(setOf("File A.rxdata", "backups/File A/File A_20250101000000.rxdata"),
            SusanooGameSaves.gameFiles(saves).map { it.rel }.toSet())
        assertTrue(r.removed >= 3)
    }

    @Test fun anIdenticalGameFolderMatchesTheNewestBackup() {
        val (saves, backups, _) = device()
        assertEquals(SusanooSaves.BackupOutcome.Kept::class, SusanooSaves.backupOutcome(saves, backups, "20260101-000000")::class)
        // the same saves, the game's subfolder included: no second backup
        assertEquals(SusanooSaves.BackupOutcome.Matches::class, SusanooSaves.backupOutcome(saves, backups, "20260102-000000")::class)
        assertFalse(File(backups, "20260102-000000").exists())
    }

    @Test fun aGameBackupChangeIsADifferentBackup() {
        val (saves, backups, _) = device()
        SusanooSaves.backupOutcome(saves, backups, "20260101-000000")
        File(saves, "backups/File A/File A_20261208184929.rxdata").writeText("changed")
        assertEquals(SusanooSaves.BackupOutcome.Kept::class, SusanooSaves.backupOutcome(saves, backups, "20260102-000000")::class)
    }

    @Test fun aFolderWithOnlyTheGamesBackupsHasNoSlots() {
        val base = File(tmp.root, "susanoo")
        val saves = File(base, "saves/s-2")
        saves.write("backups/File A/File A_1.rxdata", "x")
        assertTrue(SusanooGameSaves.currentSaves(saves).isEmpty())
    }
}
