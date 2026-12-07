package com.pokedaisy.app

import com.pokedaisy.app.companion.TelemetryStore
import com.pokedaisy.app.companion.data.GameKind
import kotlin.test.*

class BattleSwitchAddrsTest {
    private val telemetry = TelemetryStore()

    @Test fun fireRedRequiresTheVerifiedRevision() {
        assertNull(battleSwitchAddrsFor(telemetry, GameKind.FIRERED, "BPRE", 0))
        assertEquals(0x0203B0A0L, battleSwitchAddrsFor(telemetry, GameKind.FIRERED, "BPRE", 1)?.partyMenu)
        assertNull(battleSwitchAddrsFor(telemetry, null, "BPRE", 1))
    }

    @Test fun emeraldAndPackedGridHacksKeepTheirOwnLayouts() {
        val emerald = battleSwitchAddrsFor(telemetry, GameKind.EMERALD, "BPEE", 0)!!
        assertEquals(0x0203CEC8L, emerald.partyMenu)
        assertEquals(100, emerald.monStride)
        assertFalse(emerald.grid)
        val rowe = battleSwitchAddrsFor(telemetry, GameKind.ROWE, "BPEE", 0)!!
        assertEquals(0x4C, rowe.monStride)
        assertTrue(rowe.grid)
    }

    // Royal Sapphire runs as EMERALD with its own names laid over (runningEmeraldHack), which once sent it down Recharged
    // Emerald's line: no gPartyMenu on its config, so no switch, and the BATTLE tab's POKéMON only pressed the game's own.
    @Test fun royalSapphireGetsRubySapphiresSwitchDespiteItsNameOverlay() {
        val cfg = com.pokedaisy.app.companion.data.activeNativeConfig
        val hack = com.pokedaisy.app.companion.data.emeraldHack
        val game = com.pokedaisy.app.companion.data.activeGame
        try {
            com.pokedaisy.app.companion.data.activeGame = GameKind.EMERALD
            com.pokedaisy.app.companion.data.activeNativeConfig = com.pokedaisy.app.companion.data.NATIVE_ROYAL_SAPPHIRE
            com.pokedaisy.app.companion.data.emeraldHack = com.pokedaisy.app.companion.data.emeraldHackFor(com.pokedaisy.app.companion.data.NATIVE_ROYAL_SAPPHIRE)
            assertNotNull(com.pokedaisy.app.companion.data.runningEmeraldHack)
            val rs = battleSwitchAddrsFor(telemetry, GameKind.EMERALD, "AXPE", 1)
            assertNotNull(rs)
            assertEquals(0x08001211L, rs.cursorSpriteCallback)
            assertEquals(com.pokedaisy.app.companion.data.NATIVE_ROYAL_SAPPHIRE.playerParty, rs.party)
        } finally {
            com.pokedaisy.app.companion.data.activeNativeConfig = cfg
            com.pokedaisy.app.companion.data.emeraldHack = hack
            com.pokedaisy.app.companion.data.activeGame = game
        }
    }
}
