package com.pokedaisy.app

import com.pokedaisy.app.SusanooSaves.Migration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The Susanoo backend's save folders: their names, the backups before a start, and the migration seam. */
class SusanooSavesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun File.write(rel: String, text: String): File = File(this, rel).apply { parentFile?.mkdirs(); writeText(text) }

    @Test fun keyIsTheTitleOrTheFolder() {
        assertEquals("Pokemon Infinite Fusion", SusanooSaves.key("Pokemon Infinite Fusion", "infinitefusion"))
        assertEquals("infinitefusion", SusanooSaves.key(null, "infinitefusion"))
        assertEquals("infinitefusion", SusanooSaves.key("  ", "infinitefusion"))
    }

    @Test fun keyCannotEscapeItsFolder() {
        assertEquals("_etc_passwd", SusanooSaves.key("../etc/passwd", "x"))
        assertEquals("_x", SusanooSaves.key("", "..\\x"))
        assertEquals("game", SusanooSaves.key("...", ""))
        assertEquals(80, SusanooSaves.key("a".repeat(200), "x").length)
    }

    @Test fun foldersSitUnderTheSusanooRoot() {
        val root = tmp.root
        assertEquals(File(root, "saves/Test"), SusanooSaves.savesOf(root, "Test"))
        assertEquals(File(root, "backups/Test"), SusanooSaves.backupsOf(root, "Test"))
        assertEquals(File(root, "system"), SusanooSaves.systemOf(root))
    }

    @Test fun backupCopiesOnlyWhatChanged() {
        val saves = File(tmp.root, "saves/Test")
        val backups = File(tmp.root, "backups/Test")
        saves.write("Save1.rxdata", "one")
        assertTrue(SusanooSaves.backup(saves, backups, "20260101-000001"))
        assertEquals(listOf("20260101-000001"), backups.list()!!.toList())
        // the same saves again: no new copy
        assertTrue(SusanooSaves.backup(saves, backups, "20260101-000002"))
        assertEquals(1, backups.listFiles()!!.size)
        // changed: a new copy, and the copy holds the old bytes
        saves.write("Save1.rxdata", "two")
        assertTrue(SusanooSaves.backup(saves, backups, "20260101-000003"))
        assertEquals(2, backups.listFiles()!!.size)
        assertEquals("one", File(backups, "20260101-000001/Save1.rxdata").readText())
        assertEquals("two", saves.resolve("Save1.rxdata").readText())
    }

    @Test fun backupKeepsTheNewest() {
        val saves = File(tmp.root, "saves/Test")
        val backups = File(tmp.root, "backups/Test")
        for (i in 1..4) {
            saves.write("Save1.rxdata", "v$i")
            assertTrue(SusanooSaves.backup(saves, backups, "2026010$i-000000", keep = 3))
        }
        assertEquals(listOf("20260102-000000", "20260103-000000", "20260104-000000"), backups.listFiles()!!.map { it.name }.sorted())
    }

    @Test fun nothingToBackUpIsDone() {
        assertTrue(SusanooSaves.backup(File(tmp.root, "none"), File(tmp.root, "b"), "s"))
        assertTrue(SusanooSaves.backup(File(tmp.root, "empty").apply { mkdirs() }, File(tmp.root, "b2"), "s"))
    }

    @Test fun aFailedBackupSaysSo() {
        val saves = File(tmp.root, "saves/Test").apply { mkdirs() }
        saves.write("Save1.rxdata", "x")
        val blocked = File(tmp.root, "blocked").apply { writeText("a file, not a folder") }
        assertFalse(SusanooSaves.backup(saves, blocked, "s"))
    }

    @Test fun migrationOnlyIntoAnEmptyFolderFromSaves() {
        val legacy = File(tmp.root, "pc/saves/mkxp-z/Saves/Test").apply { mkdirs() }
        val dest = File(tmp.root, "pc/susanoo/saves/Test")
        assertTrue(SusanooSaves.migrationPlan(legacy, dest) is Migration.Skip) // no saves in the legacy folder
        legacy.write("Game.rxdata", "legacy")
        assertTrue(SusanooSaves.migrationPlan(legacy, dest) is Migration.Copy)
        dest.write("Save1.rxdata", "already here")
        assertTrue(SusanooSaves.migrationPlan(legacy, dest) is Migration.Skip) // never over a save
    }

    @Test fun migrationCopiesAndNeverTouchesTheLegacySaves() {
        val legacy = File(tmp.root, "pc/saves/mkxp-z/Saves/Test")
        legacy.write("Game.rxdata", "legacy bytes")
        legacy.write("sub/Extra.rxdata", "more")
        val before = legacy.walkTopDown().filter { it.isFile }.associate { it.relativeTo(legacy).path to it.lastModified() }
        val dest = File(tmp.root, "pc/susanoo/saves/Test")
        assertTrue(SusanooSaves.migrate(legacy, dest))
        assertEquals("legacy bytes", dest.resolve("Game.rxdata").readText())
        assertEquals("more", dest.resolve("sub/Extra.rxdata").readText())
        assertEquals("legacy bytes", legacy.resolve("Game.rxdata").readText())
        assertEquals(before, legacy.walkTopDown().filter { it.isFile }.associate { it.relativeTo(legacy).path to it.lastModified() })
        // a second run skips: the folder has saves now
        assertFalse(SusanooSaves.migrate(legacy, dest))
        assertFalse(File(dest.parentFile, ".Test.migrating").exists())
    }
}
