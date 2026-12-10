package com.pokedaisy.app

import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * The Susanoo PC backend (docs/specs/susanoo-backend.md): PC fan games on the Susanoo libretro core
 * (`libsusanoo_libretro.so`), in a process of its own ([SusanooGameActivity]). The core comes only in a build that names
 * it (`-Ppokedaisy.susanooCore=<dir>`); wherever this backend refuses, the game's screen says why (SusanooGameActivity's notices).
 *
 * **Where the core is.** The APK carries the core as a native library, but PokeDaisy packages native libraries uncompressed
 * and unextracted (`extractNativeLibs` off, no `useLegacyPackaging`), so the installed app's `nativeLibraryDir` can be empty
 * and the loader takes the library from inside the APK. The core is found in this order ([locate]):
 *
 * 1. the app's own extracted copy, `filesDir/pc/susanoo/<abi>/libsusanoo_libretro.so` (internal storage), when its size matches the APK's entry;
 * 2. else the entry `lib/<abi>/libsusanoo_libretro.so` is copied once out of the base APK (or the split that has it) into
 *    that folder, atomically, and the copy is used;
 * 3. else, if the copy failed, the library inside the APK, `<apk>!/lib/<abi>/libsusanoo_libretro.so` (the loader's own form);
 * 4. else nothing: the backend refuses ([Refusal.NOT_PACKAGED]) and the game's screen says the core isn't in this build.
 *
 * The path is passed to [SusanooCore.open] and `dlopen`ed there, unchanged. Only a build whose APK carries the entry gets
 * here at all ([FeatureFlags.susanoo]), and extraction happens only when a Susanoo game starts. Nothing global changes: no
 * `useLegacyPackaging`, and no other emulator is touched.
 */
object SusanooBackend {
    const val CORE_NAME = "libsusanoo_libretro.so"
    const val MIN_SDK = 28

    /** The ABIs the core is built for. */
    val ABIS = setOf("arm64-v8a", "x86_64")

    /** Why this backend can't run here. */
    enum class Refusal { OFF, API_TOO_OLD, ABI_UNSUPPORTED, NOT_PACKAGED }

    /**
     * The rule, from the device's facts: null when the backend runs. [enabled] is the feature flag, [primaryAbi] the
     * process's first ABI, [corePresent] whether the core can be found ([location] is not [CoreLocation.Missing]).
     */
    fun refusal(enabled: Boolean, sdkInt: Int, primaryAbi: String?, corePresent: Boolean): Refusal? = when {
        !enabled -> Refusal.OFF
        sdkInt < MIN_SDK -> Refusal.API_TOO_OLD
        primaryAbi == null || primaryAbi !in ABIS -> Refusal.ABI_UNSUPPORTED
        !corePresent -> Refusal.NOT_PACKAGED
        else -> null
    }

    /** Where the core is: the app's own copy, the library inside an APK, or nowhere. */
    sealed class CoreLocation {
        /** The app's extracted copy ([copyFile]): a plain file path, internal storage. */
        data class Copy(val path: String) : CoreLocation()

        /** The library inside an APK: `<apk>!/lib/<abi>/libsusanoo_libretro.so` (the loader's form, API 23+). */
        data class InApk(val path: String) : CoreLocation()

        object Missing : CoreLocation()
    }

    /** The path a location loads from; null for [CoreLocation.Missing]. */
    fun pathOf(location: CoreLocation): String? = when (location) {
        is CoreLocation.Copy -> location.path
        is CoreLocation.InApk -> location.path
        CoreLocation.Missing -> null
    }

    /** The zip entry a core of [abi] is, inside an APK (`lib/<abi>/<name>`). */
    fun zipEntry(abi: String): String = "lib/$abi/$CORE_NAME"

    /** The loader's path for the library inside [apk]: `<apk>!/lib/<abi>/<name>`. */
    fun inApkPath(apk: String, abi: String): String = "$apk!/${zipEntry(abi)}"

    /** The app's own copy for [abi], in [dir] (internal: `filesDir/pc/susanoo`). */
    fun copyFile(dir: File, abi: String): File = File(File(dir, abi), CORE_NAME)

    /**
     * The copy for exactly the APK entry with CRC [crc]: the file's name carries it. Two builds can produce a core of the
     * same size, so the name — not the size — decides which one a stale copy is, and a new build extracts beside it.
     */
    fun copyForEntry(dir: File, abi: String, crc: Long): File =
        File(File(dir, abi), "${CORE_NAME.substringBeforeLast(".so")}-${java.lang.Long.toHexString(crc)}.so")

    /** The size of [entry] in [apk] (its uncompressed size), or null when it isn't there or the APK can't be read. */
    fun entrySize(apk: String, entry: String): Long? = entryFact(apk, entry)?.first

    /** A zip entry's [size] and CRC-32 from the APK's central directory: two builds of a core can have the same size. */
    fun entryFact(apk: String, entry: String): Pair<Long, Long>? = runCatching {
        ZipFile(apk).use { zip -> zip.getEntry(entry)?.let { e -> e.size to e.crc } }
    }.getOrNull()


    /**
     * Copies [entry] from [apk] to [dst] in one step (a temporary file beside it, then a rename), checking the copied size
     * against [expected]. False (and nothing left behind) when the APK, the entry or the folder can't be used, or the size
     * doesn't match.
     */
    fun extract(apk: String, entry: String, dst: File, expected: Pair<Long, Long>?): Boolean {
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        return try {
            dst.parentFile?.mkdirs()
            check(dst.parentFile?.isDirectory == true) { "no folder" }
            ZipFile(apk).use { zip ->
                val e = zip.getEntry(entry) ?: return false
                zip.getInputStream(e).use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
                if (expected != null && tmp.length() != expected.first) return false
            }
            check(tmp.renameTo(dst)) { "rename failed" }
            true
        } catch (e: IOException) {
            false
        } catch (e: IllegalStateException) {
            false
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /**
     * Where the core is, from the install's facts: [dir] is the app's own folder (internal), [abi] the process's ABI, [apks]
     * the base APK then its splits. A copy stamped with the APK entry's size and CRC is kept (idempotent: a game started
     * again doesn't copy it again, and a core from another build of the same size is not mistaken for this one); a missing or size-changed copy is extracted through [extract]; when that fails, the library
     * inside the APK is named; when no APK has the entry, the core is missing. Pure enough to test with plain folders.
     */
    fun locate(dir: File, abi: String, apks: List<String>): CoreLocation {
        if (abi !in ABIS) return CoreLocation.Missing
        val entry = zipEntry(abi)
        // The base APK first, then the splits that carry this ABI (a config split by ABI is where the library may live).
        val found = apks.filter { it.isNotBlank() }
            .mapNotNull { apk -> entryFact(apk, entry)?.let { apk to it } }
            .firstOrNull()
            ?: return CoreLocation.Missing // no APK carries it: this build has no core (a stale copy is not used)
        val dst = copyForEntry(dir, abi, found.second.second)
        if (dst.isFile && dst.length() == found.second.first) {
            // Only a download/disk fault can damage a copy named after the entry's CRC; its size is the cheap check.
            removeOtherCopies(dir, abi, keep = dst.name)
            return CoreLocation.Copy(dst.path)
        }
        if (extract(found.first, entry, dst, found.second)) {
            removeOtherCopies(dir, abi, keep = dst.name)
            return CoreLocation.Copy(dst.path)
        }
        return CoreLocation.InApk(inApkPath(found.first, abi))
    }

    /** Deletes the copies of other builds, once [keep] is there: one core, the current one. */
    fun removeOtherCopies(dir: File, abi: String, keep: String) {
        File(dir, abi).listFiles().orEmpty()
            .filter { it.name.startsWith("libsusanoo_libretro") && it.name != keep }
            .forEach { it.delete() }
    }

    /** The folder the app's own copy lives in: internal storage. */
    fun copyDir(context: Context): File = File(context.filesDir, "pc/susanoo")

    /** The process's ABI, when the core is built for it. */
    fun abi(): String? = Build.SUPPORTED_ABIS.firstOrNull()?.takeIf { it in ABIS }

    /** The APKs the core may be in: the base APK, then the splits. */
    fun apks(context: Context): List<String> =
        (listOf(context.applicationInfo.sourceDir) + context.applicationInfo.splitSourceDirs?.asList().orEmpty())
            .filterNotNull().filter { it.isNotBlank() }

    @Volatile private var cached: CoreLocation? = null

    /** Where the core is for this install, found once per process ([locate]). */
    fun location(context: Context): CoreLocation = cached ?: synchronized(this) {
        cached ?: run {
            val found = abi()?.let { locate(copyDir(context), it, apks(context)) } ?: CoreLocation.Missing
            found.also { cached = it }
        }
    }

    /** The core's load path for this install (the copy, else the library in the APK), or null when there is none. */
    fun corePath(context: Context): String? = pathOf(location(context))

    /** This device's refusal, or null when the Susanoo backend runs here. */
    fun refusal(context: Context): Refusal? = refusal(
        enabled = FeatureFlags.susanoo(context),
        sdkInt = Build.VERSION.SDK_INT,
        primaryAbi = Build.SUPPORTED_ABIS.firstOrNull(),
        corePresent = corePath(context) != null,
    )

    /** Its files: `pc/susanoo/` under the app's storage, apart from the removed mkxp-z host's `pc/saves` and `pc/states`, which stay on the device untouched. */
    fun root(context: Context): File = File(PcGames.root(context), "susanoo")
}
