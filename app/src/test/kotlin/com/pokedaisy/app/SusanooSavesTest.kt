package com.pokedaisy.app

import com.pokedaisy.app.SusanooSaves.Migration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The Susanoo backend's save folders: their names, the backups before a start, and the migration seam. */
class SusanooSavesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun File.write(rel: String, text: String): File = File(this, rel).apply { parentFile?.mkdirs(); writeText(text) }

    /** A Game.ini with [title] in [dir]; the folder made if needed. */
    private fun game(dir: String, title: String?): File =
        File(tmp.root, "$dir/Game.ini").apply {
            parentFile?.mkdirs()
            writeText(if (title == null) "[Game]\n" else "[Game]\nTitle=$title\n")
        }

    @Test fun theSavesTravelWithTheGame() {
        val ini = game("games/one", "Pokemon Infinite Fusion")
        val dir = SusanooSaves.inGameSaves(ini)
        assertEquals(File(ini.parentFile, "susanoo/saves"), dir)
        assertTrue(dir!!.isDirectory)
        // The probe leaves nothing behind.
        assertEquals(0, dir.listFiles()!!.count { it.name.startsWith(".susanoo-") })
    }

    @Test fun aGameFolderThatRefusesTheWriteKeepsTheAppFolder() {
        val ini = game("games/one", "Pokemon Infinite Fusion")
        val folder = ini.parentFile!!
        try {
            assertTrue(folder.setWritable(false))
            assertNull(SusanooSaves.inGameSaves(ini))
        } finally {
            folder.setWritable(true)
        }
    }

    @Test fun theAppsSavesAreCarriedWithoutOverwritingTheGamesOwn() {
        val ini = game("games/one", "Pokemon Infinite Fusion")
        val dest = SusanooSaves.inGameSaves(ini)!!
        val appDir = File(tmp.root, "susanoo/saves/${SusanooSaves.key(ini)}").apply { mkdirs() }
        appDir.write("File A.rxdata", "old A")
        appDir.write("File B.rxdata", "old B")
        appDir.write("susanoo-libretro.json", "{}") // an engine file, not a game save
        dest.write("File B.rxdata", "newer B")
        assertEquals(1, SusanooSaves.carrySaves(appDir, dest))
        assertEquals("old A", File(dest, "File A.rxdata").readText())
        assertEquals("newer B", File(dest, "File B.rxdata").readText())
        assertFalse(File(dest, "susanoo-libretro.json").exists())
        // The app's copy is read, never moved: nothing is lost if the game's folder turns read-only later.
        assertEquals("old A", File(appDir, "File A.rxdata").readText())
        // A second start carries nothing more.
        assertEquals(0, SusanooSaves.carrySaves(appDir, dest))
    }

    @Test fun keyIsAnIdentityNotATitle() {
        val ini = game("games/one", "Pokemon Infinite Fusion")
        val key = SusanooSaves.key(ini)
        assertTrue(Regex("s-[0-9a-f]{16}").matches(key))
        assertEquals(key, SusanooSaves.key(ini)) // stable across calls
        assertFalse(key.contains("Pokemon")) // no title in it
    }

    @Test fun twoFoldersWithOneTitleAreTwoGames() {
        val a = game("games/a", "Same Title")
        val b = game("games/b", "Same Title")
        assertTrue(SusanooSaves.key(a) != SusanooSaves.key(b))
        // their saves and backups stay apart
        val base = File(tmp.root, "susanoo")
        val sa = SusanooSaves.savesOf(base, SusanooSaves.key(a)).apply { mkdirs() }
        val sb = SusanooSaves.savesOf(base, SusanooSaves.key(b)).apply { mkdirs() }
        File(sa, "Save1.rxdata").writeText("A")
        File(sb, "Save1.rxdata").writeText("B")
        assertTrue(SusanooSaves.backup(sa, SusanooSaves.backupsOf(base, SusanooSaves.key(a)), "20260101-000000"))
        assertTrue(SusanooSaves.backup(sb, SusanooSaves.backupsOf(base, SusanooSaves.key(b)), "20260101-000000"))
        assertEquals("A", File(SusanooSaves.backupsOf(base, SusanooSaves.key(a)), "20260101-000000/Save1.rxdata").readText())
        assertEquals("B", File(SusanooSaves.backupsOf(base, SusanooSaves.key(b)), "20260101-000000/Save1.rxdata").readText())
    }

    @Test fun anAliasOfTheSameFolderIsTheSameGame() {
        val real = game("games/real", "T")
        val viaDots = File(tmp.root, "games/other/../real/Game.ini")
        assertEquals(SusanooSaves.key(real), SusanooSaves.key(viaDots))
        val link = File(tmp.root, "games/link")
        java.nio.file.Files.createSymbolicLink(link.toPath(), File(tmp.root, "games/real").toPath())
        assertEquals(SusanooSaves.key(real), SusanooSaves.key(File(link, "Game.ini")))
    }

    @Test fun retitlingKeepsTheSaves() {
        val ini = game("games/r", "Old Title")
        val before = SusanooSaves.key(ini)
        ini.writeText("[Game]\nTitle=New Title\n")
        assertEquals(before, SusanooSaves.key(ini))
    }

    @Test fun priorTitleFoldersAreLeftAlone() {
        // The earlier title-keyed layout: its folder and a file in it stay as they are, and a new key never touches them.
        val base = File(tmp.root, "susanoo")
        val old = File(base, "saves/Pokemon Infinite Fusion").apply { mkdirs() }
        File(old, "Save1.rxdata").writeText("old")
        val ini = game("games/x", "Pokemon Infinite Fusion")
        val saves = SusanooSaves.savesOf(base, SusanooSaves.key(ini)).apply { mkdirs() }
        File(saves, "Save1.rxdata").writeText("new")
        assertTrue(SusanooSaves.backup(saves, SusanooSaves.backupsOf(base, SusanooSaves.key(ini)), "20260101-000000"))
        assertEquals("old", File(old, "Save1.rxdata").readText())
        assertTrue(old.isDirectory)
    }

    @Test fun legacyFolderIsTheExactTitleDirectlyInTheMkxpzSaves() {
        val root = File(tmp.root, "pc/saves/mkxp-z/Saves").apply { mkdirs() }
        File(root, "Pokemon Infinite Fusion").mkdirs()
        assertEquals(File(root, "Pokemon Infinite Fusion").canonicalFile, SusanooSaves.legacySaves(root, "Pokemon Infinite Fusion")?.canonicalFile)
        assertNull(SusanooSaves.legacySaves(root, "Pokemon Infinite"))   // no prefix matching
        assertNull(SusanooSaves.legacySaves(root, "pokemon infinite fusion")) // no case folding
        assertNull(SusanooSaves.legacySaves(root, null))
    }

    @Test fun legacyLookupRefusesPathsAndOutsideFolders() {
        val root = File(tmp.root, "pc/saves/mkxp-z/Saves").apply { mkdirs() }
        File(tmp.root, "pc/saves/mkxp-z/Other").mkdirs()
        File(tmp.root, "outside").mkdirs()
        listOf("", ".", "..", "../Other", "../../outside", "a/b", "a\\b", " padded", "padded ", "x\u0000y").forEach {
            assertNull("title '$it'", SusanooSaves.legacySaves(root, it))
        }
        // a symlink in the Saves folder that points out of it is not followed
        java.nio.file.Files.createSymbolicLink(File(root, "Escape").toPath(), File(tmp.root, "outside").toPath())
        assertNull(SusanooSaves.legacySaves(root, "Escape"))
        // a symlink to a sibling inside the Saves folder is refused too: its folder isn't the title's
        java.nio.file.Files.createSymbolicLink(File(root, "Alias").toPath(), File(tmp.root, "pc/saves/mkxp-z/Other").toPath())
        assertNull(SusanooSaves.legacySaves(root, "Alias"))
    }

    @Test fun aLegacyFolderThatIsAFileIsNothing() {
        val root = File(tmp.root, "pc/saves/mkxp-z/Saves").apply { mkdirs() }
        File(root, "Plain").writeText("not a folder")
        assertNull(SusanooSaves.legacySaves(root, "Plain"))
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

    @Test fun backupAndRestorePreserveWhichSlotIsNewest() {
        val saves = File(tmp.root, "saves/Test")
        val backups = File(tmp.root, "backups/Test")
        saves.write("File A.rxdata", "newer")
        saves.write("File B.rxdata", "older")
        assertTrue(saves.resolve("File A.rxdata").setLastModified(1_700_000_100_000L))
        assertTrue(saves.resolve("File B.rxdata").setLastModified(1_700_000_000_000L))
        assertTrue(SusanooSaves.backup(saves, backups, "20260101-000001"))
        val backup = backups.resolve("20260101-000001")
        assertEquals(1_700_000_100_000L, backup.resolve("File A.rxdata").lastModified())
        saves.write("File B.rxdata", "changed after backup")
        assertTrue(SusanooGameSaves.restore(saves, backups, backup, "20260101-000002") is SusanooGameSaves.Restore.Restored)
        assertEquals(listOf("File A.rxdata", "File B.rxdata"), SusanooGameSaves.saveSlots(saves).map { it.rel })
        assertEquals(1_700_000_000_000L, saves.resolve("File B.rxdata").lastModified())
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

    @Test fun aBackupInTheSameSecondAsAnExistingOneIsKeptApart() {
        val saves = File(tmp.root, "saves/Test")
        val backups = File(tmp.root, "backups/Test")
        saves.write("Save1.rxdata", "one")
        assertTrue(SusanooSaves.backup(saves, backups, "20260101-000001"))
        // A restore's own backup and the game's start backup can land in one second: the second must not collide with the
        // first (that failed the restore with BACKUP_FAILED on the emulator).
        saves.write("Save1.rxdata", "two")
        val outcome = SusanooSaves.backupOutcome(saves, backups, "20260101-000001")
        assertEquals("20260101-000001-2", (outcome as SusanooSaves.BackupOutcome.Kept).stamp)
        assertEquals(listOf("20260101-000001", "20260101-000001-2"), backups.listFiles()!!.map { it.name }.sorted())
        assertEquals("one", File(backups, "20260101-000001/Save1.rxdata").readText())
        assertEquals("two", File(backups, "20260101-000001-2/Save1.rxdata").readText())
        // nothing temporary is left behind
        assertTrue(backups.listFiles()!!.none { it.name.startsWith(".") })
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
