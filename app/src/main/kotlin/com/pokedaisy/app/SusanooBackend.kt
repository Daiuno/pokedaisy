package com.pokedaisy.app

import android.content.Context
import android.os.Build
import java.io.File

/**
 * The Susanoo PC backend (docs/specs/susanoo-backend.md): PC fan games on the Susanoo libretro core
 * (`libsusanoo_libretro.so`), in a process of its own ([SusanooGameActivity]). The core comes only in a build that names
 * it (`-Ppokedaisy.susanooCore=<dir>`); wherever this backend refuses, the library plays the game on the mkxp-z core as before.
 *
 * The core is for arm64-v8a and x86_64 on Android 9 (API 28) and up: armv7 and older Android never get it.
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
     * process's first ABI, [corePresent] whether the core is in the app's native libraries.
     */
    fun refusal(enabled: Boolean, sdkInt: Int, primaryAbi: String?, corePresent: Boolean): Refusal? = when {
        !enabled -> Refusal.OFF
        sdkInt < MIN_SDK -> Refusal.API_TOO_OLD
        primaryAbi == null || primaryAbi !in ABIS -> Refusal.ABI_UNSUPPORTED
        !corePresent -> Refusal.NOT_PACKAGED
        else -> null
    }

    /** The core as the installed app has it (the native library folder: no copy, no download). */
    fun coreFile(context: Context): File = File(context.applicationInfo.nativeLibraryDir, CORE_NAME)

    /** This device's refusal, or null when the Susanoo backend runs here. */
    fun refusal(context: Context): Refusal? = refusal(
        enabled = FeatureFlags.susanoo(context),
        sdkInt = Build.VERSION.SDK_INT,
        primaryAbi = Build.SUPPORTED_ABIS.firstOrNull(),
        corePresent = coreFile(context).isFile,
    )

    /** Its files: `pc/susanoo/` under the app's storage, apart from the mkxp-z backend's `pc/saves` and `pc/states`. */
    fun root(context: Context): File = File(PcGames.root(context), "susanoo")
}
