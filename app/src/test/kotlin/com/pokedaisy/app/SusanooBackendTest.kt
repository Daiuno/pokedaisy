package com.pokedaisy.app

import com.pokedaisy.app.SusanooBackend.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Susanoo backend's refusal rule (SusanooBackend.refusal): off, too old, the wrong ABI, no core - in that order. */
class SusanooBackendTest {
    private fun refusal(enabled: Boolean = true, sdk: Int = 34, abi: String? = "arm64-v8a", core: Boolean = true) =
        SusanooBackend.refusal(enabled, sdk, abi, core)

    @Test fun runsOnArm64AndX86_64FromApi28() {
        assertNull(refusal())
        assertNull(refusal(sdk = 28))
        assertNull(refusal(abi = "x86_64"))
    }

    @Test fun offUnlessEnabled() = assertEquals(Refusal.OFF, refusal(enabled = false))

    @Test fun neverBelowApi28() {
        assertEquals(Refusal.API_TOO_OLD, refusal(sdk = 27))
        assertEquals(Refusal.API_TOO_OLD, refusal(sdk = 26))
        assertEquals(28, SusanooBackend.MIN_SDK)
    }

    @Test fun neverOnArmv7OrAnythingElse() {
        assertEquals(Refusal.ABI_UNSUPPORTED, refusal(abi = "armeabi-v7a"))
        assertEquals(Refusal.ABI_UNSUPPORTED, refusal(abi = "x86"))
        assertEquals(Refusal.ABI_UNSUPPORTED, refusal(abi = null))
        assertEquals(setOf("arm64-v8a", "x86_64"), SusanooBackend.ABIS)
    }

    @Test fun refusesWithoutTheCore() = assertEquals(Refusal.NOT_PACKAGED, refusal(core = false))

    @Test fun theFirstReasonWins() {
        assertEquals(Refusal.OFF, refusal(enabled = false, sdk = 20, abi = "armeabi-v7a", core = false))
        assertEquals(Refusal.API_TOO_OLD, refusal(sdk = 20, abi = "armeabi-v7a", core = false))
        assertEquals(Refusal.ABI_UNSUPPORTED, refusal(abi = "mips", core = false))
    }

    @Test fun theCoreNameIsTheStandardLibretroCoreName() = assertEquals("libsusanoo_libretro.so", SusanooBackend.CORE_NAME)
}
