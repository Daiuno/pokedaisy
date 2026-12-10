package com.pokedaisy.app

import com.pokedaisy.app.SusanooBackend.CoreLocation
import com.pokedaisy.app.SusanooBackend.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Where the Susanoo core is found (SusanooBackend.locate): the app's own copy first, extracted once from the APK (base or
 * the split that has it), then the library inside the APK, then nothing. The "APKs" are real zip files in a temp folder.
 */
class SusanooCoreDiscoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val abi = "x86_64"
    private val entry = SusanooBackend.zipEntry(abi)
    private val dir get() = File(tmp.root, "files/pc/susanoo") // internal storage: filesDir/pc/susanoo

    /** A zip that stands for an APK; [stored] writes the entry as the APK does for a native library. */
    private fun apk(name: String, entries: Map<String, String>, stored: Boolean = true): File {
        val f = File(tmp.root, name)
        ZipOutputStream(f.outputStream()).use { zip ->
            for ((entryName, content) in entries) {
                val bytes = content.toByteArray()
                val e = ZipEntry(entryName)
                if (stored) {
                    val crc = CRC32().apply { update(bytes) }
                    e.method = ZipEntry.STORED
                    e.size = bytes.size.toLong()
                    e.compressedSize = bytes.size.toLong()
                    e.crc = crc.value
                }
                zip.putNextEntry(e)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return f
    }

    private fun apkWithCore(name: String = "base.apk", content: String = "core-bytes") =
        apk(name, mapOf(entry to content, "classes.dex" to "dex"))

    @Test fun theEntrysSizeIsItsUncompressedSizeInBothPackagingModes() {
        assertEquals(10L, SusanooBackend.entrySize(apkWithCore(content = "0123456789").path, entry))
        assertEquals(10L, SusanooBackend.entrySize(apk("deflated.apk", mapOf(entry to "0123456789"), stored = false).path, entry))
        assertNull(SusanooBackend.entrySize(apkWithCore().path, SusanooBackend.zipEntry("arm64-v8a")))
        assertNull(SusanooBackend.entrySize(File(tmp.root, "missing.apk").path, entry))
    }

    @Test fun itIsExtractedOnceIntoInternalStorageAndUsed() {
        val apk = apkWithCore()
        val where = SusanooBackend.locate(dir, abi, listOf(apk.path))
        assertTrue(where is CoreLocation.Copy)
        val copy = File((where as CoreLocation.Copy).path)
        assertEquals(SusanooBackend.copyForEntry(dir, abi, SusanooBackend.entryFact(apk.path, entry)!!.second), copy)
        assertEquals("core-bytes", copy.readText())
        assertTrue(copy.path.startsWith(tmp.root.path)) // not the (empty) nativeLibraryDir, not external storage
        assertFalse(File(dir, "$abi/${copy.name}.tmp").exists())
    }

    @Test fun aCopyOfThisEntryIsKeptNotRewritten() {
        val apk = apkWithCore()
        val first = SusanooBackend.locate(dir, abi, listOf(apk.path)) as CoreLocation.Copy
        val stamp = File(first.path).lastModified()
        val again = SusanooBackend.locate(dir, abi, listOf(apk.path)) as CoreLocation.Copy
        assertEquals(first.path, again.path)
        assertEquals(stamp, File(again.path).lastModified()) // found its own copy: nothing rewritten
    }

    /** Two builds can produce a core of exactly the same size: the name carries the entry's CRC, so both are kept apart. */
    @Test fun anotherBuildsCoreOfTheSameSizeIsNotMistakenForThisOne() {
        val old = apk("base-old.apk", mapOf(entry to "core-bytes"))
        val fresh = apkWithCore(content = "core-BYTES") // same ten bytes, another entry
        SusanooBackend.locate(dir, abi, listOf(old.path))
        val where = SusanooBackend.locate(dir, abi, listOf(fresh.path)) as CoreLocation.Copy
        assertEquals("core-BYTES", File(where.path).readText())
        assertEquals(1, File(dir, abi).listFiles().orEmpty().count { it.name.startsWith("libsusanoo_libretro") })
    }

    @Test fun aCopyOfAnotherSizeIsReplaced() {
        val apk = apkWithCore()
        SusanooBackend.locate(dir, abi, listOf(apk.path))
        val stale = SusanooBackend.locate(dir, abi, listOf(apk.path)) as CoreLocation.Copy
        File(stale.path).writeText("short")
        val where = SusanooBackend.locate(dir, abi, listOf(apk.path))
        assertTrue(where is CoreLocation.Copy)
        assertEquals("core-bytes", File((where as CoreLocation.Copy).path).readText())
    }

    @Test fun theSplitThatCarriesTheAbiIsUsed() {
        val base = apk("base.apk", mapOf("classes.dex" to "dex"))
        val split = apkWithCore("split_config.x86_64.apk")
        val where = SusanooBackend.locate(dir, abi, listOf(base.path, split.path))
        assertTrue(where is CoreLocation.Copy)
        assertEquals("core-bytes", File((where as CoreLocation.Copy).path).readText())
    }

    @Test fun theBaseApkIsPreferredToASplit() {
        val base = apkWithCore(content = "from-base1")
        val split = apkWithCore("split.apk", content = "from-split")
        val where = SusanooBackend.locate(dir, abi, listOf(base.path, split.path))
        assertEquals("from-base1", File((where as CoreLocation.Copy).path).readText())
    }

    @Test fun noApkCarryingItIsMissingEvenWithAnOldCopyLeft() {
        SusanooBackend.copyFile(dir, abi).apply { parentFile.mkdirs() }.writeText("stale-core")
        val base = apk("base.apk", mapOf("classes.dex" to "dex"))
        assertEquals(CoreLocation.Missing, SusanooBackend.locate(dir, abi, listOf(base.path)))
    }

    @Test fun anUnsupportedAbiIsMissing() {
        val apk = apk("base.apk", mapOf(SusanooBackend.zipEntry("armeabi-v7a") to "v7"))
        assertEquals(CoreLocation.Missing, SusanooBackend.locate(dir, "armeabi-v7a", listOf(apk.path)))
        assertEquals(CoreLocation.Missing, SusanooBackend.locate(dir, "x86", listOf(apk.path)))
    }

    @Test fun aCopyThatCannotBeMadeFallsBackToTheLibraryInTheApk() {
        val apk = apkWithCore()
        File(dir, abi).apply { parentFile.mkdirs() }.writeText("a file where the folder should be") // mkdirs fails
        val where = SusanooBackend.locate(dir, abi, listOf(apk.path))
        assertEquals(CoreLocation.InApk(SusanooBackend.inApkPath(apk.path, abi)), where)
    }

    @Test fun theLoaderPathsForBothAbis() {
        assertEquals("lib/arm64-v8a/libsusanoo_libretro.so", SusanooBackend.zipEntry("arm64-v8a"))
        assertEquals("/data/app/x/base.apk!/lib/x86_64/libsusanoo_libretro.so",
            SusanooBackend.inApkPath("/data/app/x/base.apk", "x86_64"))
        assertEquals(File(dir, "arm64-v8a/libsusanoo_libretro.so"), SusanooBackend.copyFile(dir, "arm64-v8a"))
    }

    @Test fun aCopyAndALibraryInTheApkAreBothLoadablePaths() {
        // refusal sees "present" for either form, and NOT_PACKAGED only when the core is missing
        val copy = SusanooBackend.pathOf(CoreLocation.Copy("/files/pc/susanoo/x86_64/libsusanoo_libretro.so"))
        val inApk = SusanooBackend.pathOf(CoreLocation.InApk("/data/app/base.apk!/lib/x86_64/libsusanoo_libretro.so"))
        assertNull(SusanooBackend.pathOf(CoreLocation.Missing))
        assertTrue(copy != null && inApk != null)
        assertNull(SusanooBackend.refusal(true, 28, abi, corePresent = copy != null))
        assertNull(SusanooBackend.refusal(true, 28, abi, corePresent = inApk != null))
        assertEquals(Refusal.NOT_PACKAGED, SusanooBackend.refusal(true, 28, abi, corePresent = false))
        // the other rules are unchanged
        assertEquals(Refusal.OFF, SusanooBackend.refusal(false, 28, abi, corePresent = true))
        assertEquals(Refusal.API_TOO_OLD, SusanooBackend.refusal(true, 27, abi, corePresent = true))
        assertEquals(Refusal.ABI_UNSUPPORTED, SusanooBackend.refusal(true, 28, "armeabi-v7a", corePresent = true))
    }
}
