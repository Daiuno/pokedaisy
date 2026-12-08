package com.pokedaisy.app

import com.pokedaisy.app.SusanooGameSaves.Refusal
import com.pokedaisy.app.SusanooGameSaves.Restore
import com.pokedaisy.app.SusanooSaveNow.Outcome
import com.pokedaisy.app.SusanooSaveNow.Step
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** The Susanoo game's saves on the host (SusanooGameSaves) and SAVE NOW's answers (SusanooSaveNow). */
class SusanooGameSavesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun File.write(rel: String, text: String): File = File(this, rel).apply { parentFile?.mkdirs(); writeText(text) }

    private fun layout(): Triple<File, File, File> {
        val base = File(tmp.root, "susanoo")
        return Triple(File(base, "saves/s-1"), File(base, "backups/s-1"), File(tmp.root, "game/Game.ini"))
    }

    @Test fun currentSavesAreTheTopLevelFilesWithTheirTimes() {
        val (saves, _, _) = layout()
        saves.write("Save1.rxdata", "one").setLastModified(1_000)
        saves.write("sub/Game_2.rxdata", "two").setLastModified(3_000)
        saves.write(".hidden.tmp", "x")
        val list = SusanooGameSaves.currentSaves(saves)
        // the subfolder is the game's own data, not a slot: not listed one by one
        assertEquals(listOf("Save1.rxdata"), list.map { it.rel })
        assertEquals(1_000L, list[0].modified)
        assertEquals(3L, list[0].size)
    }

    @Test fun noSaveFolderIsNoSaves() {
        val (saves, _, _) = layout()
        assertTrue(SusanooGameSaves.currentSaves(saves).isEmpty())
    }

    @Test fun backupsAreTheStampFoldersNewestFirst() {
        val (_, backups, _) = layout()
        backups.resolve("20260101-000000").mkdirs()
        backups.resolve("20261231-235959").apply { mkdirs() }.resolve("Save1.rxdata").writeText("x")
        backups.resolve(".20270101-000000.tmp").mkdirs() // a temporary, not a backup
        val list = SusanooGameSaves.backups(backups)
        assertEquals(listOf("20261231-235959", "20260101-000000"), list.map { it.stamp })
        assertEquals(1, list[0].files.size)
        assertTrue(list[1].files.isEmpty())
    }

    @Test fun safeNamesOnly() {
        assertTrue(SusanooGameSaves.safeRelative("Save1.rxdata"))
        assertTrue(SusanooGameSaves.safeRelative("sub/Game_2.rxdata"))
        for (bad in listOf("", "/etc/passwd", "../x", "a/../b", "a\\b", "x\u0000y", ".hidden", "a/.b", "a//b", "./x")) {
            assertFalse("'$bad'", SusanooGameSaves.safeRelative(bad))
        }
    }

    @Test fun aTargetOutsideTheSaveFolderIsRefused() {
        val (saves, _, _) = layout()
        saves.mkdirs()
        assertNull(SusanooGameSaves.targetIn(saves, "../../game/Game.ini"))
        assertNull(SusanooGameSaves.targetIn(saves, "../x"))
        // a link inside the save folder that points out of it is not followed
        val outside = File(tmp.root, "game").apply { mkdirs() }
        Files.createSymbolicLink(File(saves, "link").toPath(), outside.toPath())
        assertNull(SusanooGameSaves.targetIn(saves, "link/Game.ini"))
        assertEquals(File(saves, "Save1.rxdata"), SusanooGameSaves.targetIn(saves, "Save1.rxdata"))
    }

    @Test fun restoringABackupBacksUpTheCurrentSavesFirstAndCopiesItsFiles() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "current").setLastModified(9_000)
        val backup = backups.resolve("20260101-000000").apply { mkdirs() }
        backup.resolve("Save1.rxdata").writeText("old")
        backup.resolve("sub").mkdirs()
        backup.resolve("sub/Game.rxdata").writeText("old game")

        val r = SusanooGameSaves.restore(saves, backups, backup, stamp = "20260102-000000")
        assertTrue(r is Restore.Restored)
        r as Restore.Restored
        assertEquals(2, r.copied)
        assertEquals("20260102-000000", r.backup)
        // the current saves were kept under the new stamp first
        assertEquals("current", File(backups, "20260102-000000/Save1.rxdata").readText())
        // and the backup's files are in the save folder now; the backup itself is untouched
        assertEquals("old", saves.resolve("Save1.rxdata").readText())
        assertEquals("old game", saves.resolve("sub/Game.rxdata").readText())
        assertEquals("old", backup.resolve("Save1.rxdata").readText())
        assertFalse(saves.resolve(".Save1.rxdata.restore").exists())
    }

    @Test fun restoringASaveFileCopiesOnlyThatFile() {
        val (saves, backups, _) = layout()
        val backup = backups.resolve("20260101-000000").apply { mkdirs() }
        backup.resolve("Game_3.rxdata").writeText("from backup")
        saves.write("Save1.rxdata", "keep me")
        val file = backup.resolve("Game_3.rxdata")
        val r = SusanooGameSaves.restore(saves, backups, file, stamp = "20260102-000000") as Restore.Restored
        assertEquals(1, r.copied)
        assertEquals("from backup", saves.resolve("Game_3.rxdata").readText())
        assertEquals("keep me", saves.resolve("Save1.rxdata").readText()) // not in the piece: kept
    }

    @Test fun restoringTheCurrentSaveOverItselfCopiesNothing() {
        val (saves, backups, _) = layout()
        val current = saves.write("Save1.rxdata", "same")
        val r = SusanooGameSaves.restore(saves, backups, current, stamp = "20260102-000000") as Restore.Restored
        assertEquals(0, r.copied)
        assertEquals("same", current.readText())
    }

    @Test fun nothingToRestoreIsRefused() {
        val (saves, backups, _) = layout()
        val r = SusanooGameSaves.restore(saves, backups, File(backups, "missing"), stamp = "s")
        assertEquals(Refusal.NOTHING_TO_RESTORE, (r as Restore.Refused).why)
    }

    @Test fun anUnsafeNameRefusesTheRestoreBeforeAnyBackupIsTaken() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "current")
        // a hidden file can't be a save: the name is refused, so nothing is backed up or copied
        val hidden = File(tmp.root, ".hidden.rxdata").apply { writeText("x") }
        val r = SusanooGameSaves.restore(saves, backups, hidden, stamp = "20260102-000000")
        assertEquals(Refusal.UNSAFE_NAME, (r as Restore.Refused).why)
        assertFalse(File(backups, "20260102-000000").exists())
        assertEquals("current", saves.resolve("Save1.rxdata").readText())
    }

    @Test fun aFailedBackupCopiesNothing() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "current")
        val source = File(tmp.root, "from.rxdata").apply { writeText("new") }
        // the backups folder can't be made: a file is in its way
        backups.parentFile.mkdirs()
        backups.writeText("in the way")
        val r = SusanooGameSaves.restore(saves, backups, source, stamp = "s")
        assertEquals(Refusal.BACKUP_FAILED, (r as Restore.Refused).why)
        assertEquals("current", saves.resolve("Save1.rxdata").readText())
    }

    @Test fun theGameFolderIsNeverWritten() {
        val (saves, backups, game) = layout()
        game.write("Game.ini", "[Game]\nTitle=T\n")
        val before = game.parentFile.walkTopDown().filter { it.isFile }.associate { it.path to it.readBytes().toList() }
        val backup = backups.resolve("20260101-000000").apply { mkdirs() }
        backup.resolve("Save1.rxdata").writeText("x")
        SusanooGameSaves.restore(saves, backups, backup, stamp = "20260102-000000")
        assertEquals(before, game.parentFile.walkTopDown().filter { it.isFile }.associate { it.path to it.readBytes().toList() })
    }

    // ---- engine files (item 1) ----

    @Test fun theEngineFilesAreNotGameSaves() {
        assertFalse(SusanooGameSaves.isGameSave("susanoo-libretro.json"))
        assertFalse(SusanooGameSaves.isGameSave("susanoo-settings.bin"))
        assertFalse(SusanooGameSaves.isGameSave("sub/susanoo-x.dat"))
        assertFalse(SusanooGameSaves.isGameSave(".hidden"))
        assertTrue(SusanooGameSaves.isGameSave("Save1.rxdata"))
        assertTrue(SusanooGameSaves.isGameSave("Game_2.rxdata"))
        assertTrue(SusanooGameSaves.isGameSave("pkfix/save.rxdata"))
    }

    @Test fun theEngineFilesAreNotListed() {
        val (saves, _, _) = layout()
        saves.write("susanoo-libretro.json", "{}")
        saves.write("Save1.rxdata", "save")
        assertEquals(listOf("Save1.rxdata"), SusanooGameSaves.currentSaves(saves).map { it.rel })
    }

    @Test fun theBackupHoldsTheGameSavesOnly() {
        val (saves, backups, _) = layout()
        saves.write("susanoo-libretro.json", "{}")
        saves.write("Save1.rxdata", "save")
        val o = SusanooSaves.backupOutcome(saves, backups, "20260101-000000")
        assertTrue(o is SusanooSaves.BackupOutcome.Kept)
        val dir = File(backups, "20260101-000000")
        assertEquals(setOf("Save1.rxdata"), dir.walkTopDown().filter { it.isFile }.map { it.name }.toSet())
    }

    @Test fun aBackupListsOnlyGameSavesEvenWhenAnEngineFileIsThere() {
        val (_, backups, _) = layout()
        backups.resolve("20260101-000000").apply { mkdirs() }.also {
            it.resolve("Save1.rxdata").writeText("x")
            it.resolve("susanoo-libretro.json").writeText("{}")
        }
        assertEquals(listOf("Save1.rxdata"), SusanooGameSaves.backups(backups)[0].files.map { it.rel })
    }

    @Test fun restoringABackupKeepsTheEngineFiles() {
        val (saves, backups, _) = layout()
        saves.write("susanoo-libretro.json", "{\"fresh\":true}")
        saves.write("Save1.rxdata", "current")
        val backup = backups.resolve("20260101-000000").apply { mkdirs() }
        backup.resolve("Save1.rxdata").writeText("old")
        SusanooGameSaves.restore(saves, backups, backup, "20260102-000000")
        assertEquals("{\"fresh\":true}", saves.resolve("susanoo-libretro.json").readText())
    }

    @Test fun anEngineFileCannotBeRestoredAsASave() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "current")
        val engine = File(tmp.root, "susanoo-libretro.json").apply { writeText("{}") }
        val r = SusanooGameSaves.restore(saves, backups, engine, stamp = "20260102-000000")
        assertEquals(Refusal.UNSAFE_NAME, (r as Restore.Refused).why)
        assertEquals("current", saves.resolve("Save1.rxdata").readText())
        assertFalse(File(backups, "20260102-000000").exists())
    }

    // ---- restoring a backup equals it (item 2) ----

    @Test fun restoringABackupRemovesTheGameSavesItDoesNotHave() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "current").setLastModified(9_000)
        saves.write("Game_2.rxdata", "newer").setLastModified(9_500) // a newer save the backup doesn't have
        val backup = backups.resolve("20260101-000000").apply { mkdirs() }
        backup.resolve("Save1.rxdata").writeText("old")

        val r = SusanooGameSaves.restore(saves, backups, backup, stamp = "20260102-000000") as Restore.Restored
        assertEquals(1, r.copied)
        assertEquals(1, r.removed)
        assertEquals("20260102-000000", r.backup)
        // the saves are now the backup, and nothing else
        assertEquals(listOf("Save1.rxdata"), SusanooGameSaves.currentSaves(saves).map { it.rel })
        assertEquals("old", saves.resolve("Save1.rxdata").readText())
        // the removed save is kept in the backup made just before
        assertEquals("newer", File(backups, "20260102-000000/Game_2.rxdata").readText())
        assertEquals("current", File(backups, "20260102-000000/Save1.rxdata").readText())
    }

    @Test fun restoringABackupRemovesAGameSaveInASubfolderAndItsEmptyFolder() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "current")
        saves.write("pkfix/save.rxdata", "fix")
        val backup = backups.resolve("20260101-000000").apply { mkdirs() }
        backup.resolve("Save1.rxdata").writeText("old")
        SusanooGameSaves.restore(saves, backups, backup, "20260102-000000")
        assertFalse(saves.resolve("pkfix").exists())
        assertEquals("fix", File(backups, "20260102-000000/pkfix/save.rxdata").readText())
    }

    @Test fun aSingleSaveFileRestoreRemovesNothing() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "keep")
        saves.write("Game_2.rxdata", "keep too")
        val backup = backups.resolve("20260101-000000").apply { mkdirs() }
        val file = backup.resolve("Save1.rxdata").apply { writeText("from backup") }
        val r = SusanooGameSaves.restore(saves, backups, file, "20260102-000000") as Restore.Restored
        assertEquals(0, r.removed)
        assertEquals("keep too", saves.resolve("Game_2.rxdata").readText())
        assertEquals("from backup", saves.resolve("Save1.rxdata").readText())
    }

    @Test fun ifTheBackupFailsNoGameSaveIsRemoved() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "current")
        saves.write("Game_2.rxdata", "newer")
        val backup = File(tmp.root, "from").apply { mkdirs() }.also { it.resolve("Save1.rxdata").writeText("old") }
        backups.parentFile.mkdirs()
        backups.writeText("in the way") // the backups folder can't be made
        val r = SusanooGameSaves.restore(saves, backups, backup, "20260102-000000")
        assertEquals(Refusal.BACKUP_FAILED, (r as Restore.Refused).why)
        assertEquals("newer", saves.resolve("Game_2.rxdata").readText())
        assertEquals("current", saves.resolve("Save1.rxdata").readText())
    }

    // ---- the pre-restore backup's name (item 3) ----

    @Test fun whenTheSavesMatchTheNewestBackupNothingNewIsMadeAndItIsNamed() {
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "same")
        backups.resolve("20260101-000000").apply { mkdirs() }.resolve("Save1.rxdata").writeText("same")
        val older = backups.resolve("20251231-000000").apply { mkdirs() }
        older.resolve("Save1.rxdata").writeText("older")
        val before = backups.listFiles()!!.size

        val r = SusanooGameSaves.restore(saves, backups, older, stamp = "20260102-000000") as Restore.Restored
        assertNull(r.backup)                       // no new folder was made
        assertEquals("20260101-000000", r.matched) // it names the one that already holds the saves
        assertEquals(before, backups.listFiles()!!.size)
        assertFalse(File(backups, "20260102-000000").exists())
        assertEquals("older", saves.resolve("Save1.rxdata").readText())
    }

    @Test fun theKeptFolderNamesWhatExists() {
        val (saves, backups, _) = layout()
        assertNull(SusanooGameSaves.keptFolder(saves, backups)) // no saves to keep
        saves.write("Save1.rxdata", "now")
        assertEquals(backups, SusanooGameSaves.keptFolder(saves, backups)) // a new backup will go here
        backups.resolve("20260101-000000").apply { mkdirs() }.resolve("Save1.rxdata").writeText("now")
        assertEquals(File(backups, "20260101-000000"), SusanooGameSaves.keptFolder(saves, backups))
    }

    @Test fun aMatchWithAnOlderBackupIsNotAMatchForTheNote() {
        // the saves equal an OLDER backup, not the newest: a new backup is made, and the note names the folder it goes to
        val (saves, backups, _) = layout()
        saves.write("Save1.rxdata", "same")
        backups.resolve("20251231-000000").apply { mkdirs() }.resolve("Save1.rxdata").writeText("same")
        backups.resolve("20260101-000000").apply { mkdirs() }.resolve("Save1.rxdata").writeText("newer")
        assertEquals(backups, SusanooGameSaves.keptFolder(saves, backups))
        val r = SusanooGameSaves.restore(saves, backups, File(backups, "20251231-000000"), "20260102-000000") as Restore.Restored
        assertEquals("20260102-000000", r.backup)
        assertNull(r.matched)
    }

    // ---- plurals (item 4) ----

    @Test fun theLabelIsSingularForOneFileAndPluralOtherwise() {
        assertEquals(Plural.ONE, Plural.of(1))
        assertEquals(Plural.MANY, Plural.of(0))
        assertEquals(Plural.MANY, Plural.of(2))
        assertEquals(Plural.MANY, Plural.of(12))
    }

    // ---- SAVE NOW ----

    @Test fun aRefusedRequestSaysWhy() {
        assertNull(SusanooSaveNow.refused(SusanooRequestCodes.OK))
        assertEquals(Outcome.NOT_NOW, SusanooSaveNow.refused(SusanooRequestCodes.BUSY))
        assertEquals(Outcome.CANT_SAVE, SusanooSaveNow.refused(SusanooRequestCodes.NO_GAME))
        assertEquals(Outcome.FAILED, SusanooSaveNow.refused(SusanooRequestCodes.BAD_ARG))
        assertEquals(Outcome.FAILED, SusanooSaveNow.refused(SusanooRequestCodes.BAD_CODE))
    }

    @Test fun eachAnswerIsItsNotice() {
        assertEquals(Outcome.SAVED, SusanooSaveNow.answered(SusanooRequestCodes.ANSWER_OK))
        assertEquals(Outcome.NOT_NOW, SusanooSaveNow.answered(SusanooRequestCodes.ANSWER_NOT_NOW))
        assertEquals(Outcome.NOT_NOW, SusanooSaveNow.answered(SusanooRequestCodes.ANSWER_EXPIRED))
        assertEquals(Outcome.CANT_SAVE, SusanooSaveNow.answered(SusanooRequestCodes.ANSWER_UNSUPPORTED))
        assertEquals(Outcome.FAILED, SusanooSaveNow.answered(SusanooRequestCodes.ANSWER_FAILED))
        assertEquals(Outcome.FAILED, SusanooSaveNow.answered(42))
    }

    @Test fun thePollWaitsWhilePendingAndGivesUpAtTheTimeout() {
        assertEquals(Step.Wait, SusanooSaveNow.step(SusanooRequestCodes.PENDING, 0, 0))
        assertEquals(Step.Wait, SusanooSaveNow.step(SusanooRequestCodes.PENDING, 0, SusanooSaveNow.TIMEOUT_MS - 1))
        assertEquals(Step.Done(Outcome.NOT_NOW).outcome, (SusanooSaveNow.step(SusanooRequestCodes.PENDING, 0, SusanooSaveNow.TIMEOUT_MS) as Step.Done).outcome)
    }

    @Test fun thePollOutlastsTheCoresExpiry() {
        // the core answers an untaken request EXPIRED after ten seconds (susanoo_companion.h): the app waits longer than that
        assertTrue(SusanooSaveNow.TIMEOUT_MS > 10_000L)
    }

    @Test fun thePollEndsWhenAnsweredOrUnknown() {
        assertEquals(Outcome.SAVED, (SusanooSaveNow.step(SusanooRequestCodes.ANSWERED, 0, 300) as Step.Done).outcome)
        assertEquals(Outcome.FAILED, (SusanooSaveNow.step(SusanooRequestCodes.UNKNOWN_ID, 0, 300) as Step.Done).outcome)
    }
}
