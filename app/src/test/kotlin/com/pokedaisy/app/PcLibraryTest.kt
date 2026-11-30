package com.pokedaisy.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** PC fan games in the library ([PcLibrary]): markers' names, ADD A PC GAME's unpacking, covers from the game's files. */
class PcLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anArchiveEntryStaysInsideTheGame() {
        val into = tmp.newFolder("game")
        assertEquals(File(into, "Data/Map001.rxdata").canonicalPath, PcLibrary.target(into, "Data/Map001.rxdata")!!.canonicalPath)
        assertEquals(File(into, "Graphics/x.png").canonicalPath, PcLibrary.target(into, "Graphics\\x.png")!!.canonicalPath)
        // Zip slip: out of the folder, or absolute.
        assertNull(PcLibrary.target(into, "../evil.so"))
        assertNull(PcLibrary.target(into, "Data/../../evil.so"))
        assertNull(PcLibrary.target(into, "/data/data/com.pokedaisy.app/evil"))
        assertNull(PcLibrary.target(into, "C:/Windows/evil"))
        assertNull(PcLibrary.target(into, ""))
    }

    @Test fun aTitleAsAFileName() {
        assertEquals("Pokemon Reborn", PcLibrary.fileName("Pokemon Reborn"))
        assertEquals("Pokemon Insurgence Final", PcLibrary.fileName("Pokemon: Insurgence / Final"))
        assertEquals("PC game", PcLibrary.fileName("..."))
        assertEquals("PC game", PcLibrary.fileName("  "))
    }

    /** A PNG header saying [w] x [h], padded to [bytes] (the pictures' sizes break ties). */
    private fun png(f: File, w: Int, h: Int, bytes: Int = 100) {
        f.parentFile.mkdirs()
        val head = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 13,
            'I'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte()) +
            byteArrayOf((w shr 24).toByte(), (w shr 16).toByte(), (w shr 8).toByte(), w.toByte(), (h shr 24).toByte(), (h shr 16).toByte(), (h shr 8).toByte(), h.toByte())
        f.writeBytes(head + ByteArray((bytes - head.size).coerceAtLeast(0)))
    }

    private fun titles(name: String) = File(tmp.newFolder(name), "Graphics/Titles")

    @Test fun rebornsIsSp() {
        // As in Reborn 19.5: its "press start" strip is start.png, a credits splash intro1.png.
        val t = titles("reborn")
        png(File(t, "creditsbg.png"), 512, 384, 2000)
        png(File(t, "intro1.png"), 512, 384, 39000)
        png(File(t, "sp.png"), 512, 384, 85000)
        png(File(t, "start.png"), 512, 10, 444)
        assertEquals("sp.png", PcLibrary.titlePicture(t.parentFile.parentFile)!!.name)
    }

    @Test fun infiniteFusionsHasItsLogo() {
        // Essentials' own splash.png is left in, unused; the small logos aren't full screen.
        val t = titles("if")
        png(File(t, "splash.png"), 512, 384, 20000)
        png(File(t, "gen1_bg.png"), 512, 384, 165000)
        png(File(t, "gen1_bg_logo.png"), 512, 384, 179000)
        png(File(t, "PokemonInfiniteFusionLogo_Main_25.png"), 256, 199, 56000)
        png(File(t, "loading_screen.png"), 640, 480, 32000)
        png(File(t, "start.png"), 512, 10, 207)
        assertEquals("gen1_bg_logo.png", PcLibrary.titlePicture(t.parentFile.parentFile)!!.name)
    }

    @Test fun rejuvenationsFirstSp() {
        val t = titles("rejuv")
        png(File(t, "intro1.png"), 512, 384, 84000)
        png(File(t, "overlay.png"), 512, 384, 90000)
        png(File(t, "sp1.png"), 512, 384, 273000)
        png(File(t, "sp4.png"), 512, 384, 311000)
        assertEquals("sp1.png", PcLibrary.titlePicture(t.parentFile.parentFile)!!.name)
    }

    @Test fun insurgencesAnimationsFirstFrame() {
        // Its title is an animation: a folder of frames per part, splash0 first.
        val t = titles("insurgence")
        png(File(t, "intro0.png"), 512, 384, 61000)
        png(File(t, "intro1.png"), 512, 384, 70000)
        png(File(t, "start.png"), 512, 10, 516)
        png(File(t, "splash0/splash-1 (dragged).png"), 512, 384, 215000)
        png(File(t, "splash1/frame.png"), 512, 384, 300000)
        png(File(t, "splash10/frame.png"), 512, 384, 400000)
        assertEquals("splash0", PcLibrary.titlePicture(t.parentFile.parentFile)!!.parentFile.name)
    }

    @Test fun onlyStripsAndCreditsNoPicture() {
        val t = titles("bare2")
        png(File(t, "start.png"), 512, 10)
        png(File(t, "credits1.png"), 512, 384)
        assertNull(PcLibrary.titlePicture(t.parentFile.parentFile))
        File(t, "notapng.png").writeText("x")
        assertNull(PcLibrary.pngSize(File(t, "notapng.png")))
    }

    @Test fun noTitlesNoPicture() {
        assertNull(PcLibrary.titlePicture(tmp.newFolder("bare")))
    }

    @Test fun aMarkerByItsExtension() {
        assertTrue(PcLibrary.isMarker(File("Pokemon Reborn.pcgame")))
        assertTrue(!PcLibrary.isMarker(File("Game.ini")))
    }
}
