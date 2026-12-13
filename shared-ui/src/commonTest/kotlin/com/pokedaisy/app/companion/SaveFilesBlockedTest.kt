package com.pokedaisy.app.companion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The SAVES tab's reasons (SaveFiles): the word the game's own gate gives becomes the one the tab names, and both the greyed
 * button and the game's own refusal read from the same value.
 */
class SaveFilesBlockedTest {
    @Test fun everyReasonTheGameGivesIsNamed() {
        assertEquals(SaveFiles.Blocked.BATTLE, SaveFiles.blockedOf("battle"))
        assertEquals(SaveFiles.Blocked.MENU, SaveFiles.blockedOf("menu"))
        assertEquals(SaveFiles.Blocked.MESSAGE, SaveFiles.blockedOf("message"))
        assertEquals(SaveFiles.Blocked.BUSY, SaveFiles.blockedOf("busy"))
        assertEquals(SaveFiles.Blocked.OFF_THE_MAP, SaveFiles.blockedOf("scene"))
        assertEquals(SaveFiles.Blocked.NO_ROUTINE, SaveFiles.blockedOf("routine"))
    }

    @Test fun noReasonAndUnknownOnesLeaveSavingToTheRequest() {
        assertNull(SaveFiles.blockedOf(null))
        assertNull(SaveFiles.blockedOf(""))
        assertNull(SaveFiles.blockedOf("null"))
        // A newer preload's word this build doesn't know: the SAVE stays offered and the game's answer decides.
        assertNull(SaveFiles.blockedOf("something new"))
    }

    /** A row says nothing about loading unless the backend said something: no row ever promises a continue it can't place. */
    @Test fun aRowPromisesNoLoadItWasntToldAbout() {
        val row = SaveFiles.Row("File A.rxdata", "File A.rxdata", 1_000L, 4L, SaveFiles.Row.Kind.GAME)
        assertEquals(SaveFiles.Row.Load.NONE, row.load)
        assertEquals(1, row.files)
    }

    @Test fun everyBlockedValueHasWords() {
        val said = SaveFiles.Blocked.entries.map { SaveFiles.blockedText(it) }
        assertEquals(SaveFiles.Blocked.entries.size, said.size)
        // Six distinct lines: the player can tell a battle from a menu from a message from a running event.
        assertEquals(said.size, said.toSet().size)
    }
}
