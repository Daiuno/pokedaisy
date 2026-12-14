package com.pokedaisy.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The companion preload's staging (SusanooPreload.stageText) and the gap it leaves (SusanooPreload.gap). */
class SusanooPreloadTest {
    @get:Rule val tmp = TemporaryFolder()

    private val channelScript = "CHANNEL_PROTOCOL = 1\nSusanooCompanionChannel.publish\n"

    @Test fun theCopyIsWrittenWholeAndNoTemporaryIsLeft() {
        val dir = File(tmp.root, "private/susanoo/preload")
        val out = SusanooPreload.stageText(dir, channelScript)
        assertNotNull(out)
        assertEquals(File(dir, SusanooPreload.FILE_NAME), out)
        assertArrayEquals(channelScript.toByteArray(), out!!.readBytes())
        assertFalse(File(dir, "${SusanooPreload.FILE_NAME}.tmp").exists())
    }

    @Test fun aNewCopyReplacesTheOldOne() {
        val dir = File(tmp.root, "p")
        SusanooPreload.stageText(dir, channelScript)
        val newer = channelScript + "# newer\n"
        SusanooPreload.stageText(dir, newer)
        assertEquals(newer, File(dir, SusanooPreload.FILE_NAME).readText())
    }

    @Test fun aRefusedCopyLeavesTheOldOneAlone() {
        val dir = File(tmp.root, "p")
        SusanooPreload.stageText(dir, channelScript)
        assertNull(SusanooPreload.stageText(dir, "puts 'no channel'\n")) // not a channel preload
        assertNull(SusanooPreload.stageText(dir, "")) // empty
        assertNull(SusanooPreload.stageText(dir, "CHANNEL_PROTOCOL = 1\n" + "x".repeat(SusanooPreload.MAX_BYTES))) // too big
        assertEquals(channelScript, File(dir, SusanooPreload.FILE_NAME).readText())
        assertFalse(File(dir, "${SusanooPreload.FILE_NAME}.tmp").exists())
    }

    @Test fun theLargestAllowedCopyIsKept() {
        val head = "CHANNEL_PROTOCOL = 1\n"
        val text = head + "x".repeat(SusanooPreload.MAX_BYTES - head.length)
        assertEquals(SusanooPreload.MAX_BYTES, text.toByteArray().size)
        assertNotNull(SusanooPreload.stageText(File(tmp.root, "p"), text))
    }

    @Test fun onlyTheGivenFolderIsWritten() {
        val root = File(tmp.root, "data").apply { mkdirs() }
        File(root, "game").mkdirs() // a game's folder, which must stay untouched
        SusanooPreload.stageText(File(root, "susanoo/preload"), channelScript)
        assertEquals(setOf("game", "susanoo"), root.list()!!.toSet())
        assertEquals(0, File(root, "game").list()!!.size)
    }

    @Test fun theShippedPreloadStages() {
        val f = listOf(File("../linux/pc_games/pokedaisy_companion.rb"), File("linux/pc_games/pokedaisy_companion.rb"))
            .firstOrNull { it.isFile } ?: return Assume.assumeTrue("PokeDaisy checkout not next to the app", false)
        val out = SusanooPreload.stageText(File(tmp.root, "p"), f.readText())
        assertNotNull(out)
        assertArrayEquals(f.readBytes(), out!!.readBytes())
    }

    @Test fun startupLoadEncodesOnlyASlotBasename() {
        assertEquals("", SusanooPreload.launchDirective(null, false))
        assertEquals("\nPokeDaisyCompanion.startup_load = true\n", SusanooPreload.launchDirective(null, true))
        assertEquals("", SusanooPreload.launchDirective("../File A.rxdata", true))
        assertEquals("", SusanooPreload.launchDirective("bad\\name.rxdata", false))
        val directive = SusanooPreload.launchDirective("A'ż.rxdata", true)
        assertEquals("\nPokeDaisyCompanion.startup_load = [\"4127c5bc2e727864617461\"].pack(\"H*\").force_encoding(\"UTF-8\")\n", directive)
    }

    @Test fun theGapForEachCase() {
        val hand = SusanooChannel.PRELOAD_HANDED
        // the companion can run: handed, and the core has the channel
        assertNull(SusanooPreload.gap(hand, staged = true, protocol = 1))
        // handed, but the core has no channel
        assertEquals(SusanooPreload.Gap.NO_CHANNEL, SusanooPreload.gap(hand, staged = true, protocol = 0))
        // a copy, but the core has no setter, or another version, or the path was too long
        assertEquals(SusanooPreload.Gap.NO_SETTER, SusanooPreload.gap(SusanooChannel.PRELOAD_NO_SETTER, staged = true, protocol = 0))
        assertEquals(SusanooPreload.Gap.NO_SETTER, SusanooPreload.gap(SusanooChannel.PRELOAD_BAD_VERSION, staged = true, protocol = 0))
        assertEquals(SusanooPreload.Gap.NO_SETTER, SusanooPreload.gap(SusanooChannel.PRELOAD_PATH_TOO_LONG, staged = true, protocol = 0))
        // nothing staged: no preload, whatever the core says
        assertEquals(SusanooPreload.Gap.NO_PRELOAD, SusanooPreload.gap(SusanooChannel.PRELOAD_NOT_REQUESTED, staged = false, protocol = 1))
        assertEquals(SusanooPreload.Gap.NO_PRELOAD, SusanooPreload.gap(hand, staged = false, protocol = 1))
    }

}
