package com.pokedaisy.app

import com.pokedaisy.app.companion.SaveFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The companion channel's Kotlin side (SusanooCompanion.kt): read decoding, the feed, the presented context, picks. */
class SusanooCompanionTest {

    /** A channel that answers from a script of snapshots; [afterSeq] decides what's new, as the core's read does. */
    private class FakeCalls(var protocol: Int = 1) : SusanooChannelCalls {
        val snapshots = ArrayList<Pair<SusanooHeader, String>>()
        val submitted = ArrayList<SusanooPick>()
        var submitResult = 0
        var reads = 0

        fun publish(seq: Long, battle: Long?, menu: Int, json: String) {
            snapshots += SusanooHeader(seq, 7, battle ?: 0L, 0, battle != null, menu, json.length) to json
        }

        override fun protocol() = protocol

        override fun read(afterSeq: Long, buf: ByteArray): LongArray? {
            reads++
            val (h, json) = snapshots.lastOrNull() ?: return longArrayOf(SusanooChannel.READ_NONE.toLong(), 0, 0, 0, -1, 0, 0, 0)
            if (h.seq <= afterSeq) return longArrayOf(SusanooChannel.READ_UNCHANGED.toLong(), 0, 0, 0, -1, 0, 0, 0)
            if (buf.size < json.length) return longArrayOf(SusanooChannel.READ_TOO_SMALL.toLong(), 0, 0, 0, -1, 0, 0, json.length.toLong())
            val bytes = json.toByteArray(Charsets.UTF_8)
            System.arraycopy(bytes, 0, buf, 0, bytes.size)
            return longArrayOf(
                0, h.seq, h.token, h.battleId, h.battler.toLong(), if (h.hasBattle) 1 else 0, h.menu.toLong(), bytes.size.toLong(),
            )
        }

        override fun submit(pick: SusanooPick): Int {
            submitted += pick
            return submitResult
        }
    }

    @Test fun decodesACopiedSnapshotWithItsHeader() {
        val json = "{\"v\":9}"
        val bytes = json.toByteArray()
        val buf = ByteArray(64)
        System.arraycopy(bytes, 0, buf, 0, bytes.size)
        val r = decodeRead(longArrayOf(0, 3, 7, 77, 1, 1, 2, bytes.size.toLong()), buf, buf.size)
        val s = r as SusanooRead.Snapshot
        assertEquals(SusanooHeader(3, 7, 77, 1, true, 2, bytes.size), s.header)
        assertEquals(json, s.json)
    }

    @Test fun decodesTheOtherStatuses() {
        val buf = ByteArray(8)
        assertTrue(decodeRead(longArrayOf(1, 0, 0, 0, -1, 0, 0, 0), buf, 8) is SusanooRead.Unchanged)
        assertEquals(40, (decodeRead(longArrayOf(2, 0, 0, 0, -1, 0, 0, 40), buf, 8) as SusanooRead.NeedSize).size)
        assertEquals(-1, (decodeRead(longArrayOf(-1, 0, 0, 0, -1, 0, 0, 0), buf, 8) as SusanooRead.Failed).status)
        assertEquals(SusanooChannel.READ_NO_COMPANION, (decodeRead(null, buf, 8) as SusanooRead.Failed).status)
    }

    @Test fun aLengthPastTheBufferIsAFailureNotAnOverrun() {
        val buf = ByteArray(8)
        assertTrue(decodeRead(longArrayOf(0, 1, 1, 1, 0, 0, 0, 99), buf, 8) is SusanooRead.Failed)
    }

    @Test fun aSnapshotWithNoBattleHasNoPickContext() {
        assertNull(PickContext.of(SusanooHeader(1, 7, 0, -1, false, 0, 10)))
        val ctx = PickContext.of(SusanooHeader(2, 7, 77, 1, true, SusanooChannel.MENU_FIGHT, 10))
        assertEquals(PickContext(2, 7, 77, 1, SusanooChannel.MENU_FIGHT), ctx)
    }

    @Test fun betweenMenusThereIsNothingToAnswer() {
        // a battle with no menu open (menu 0): no pick context, so no pick is sent
        assertNull(PickContext.of(SusanooHeader(4, 7, 77, 0, true, SusanooChannel.MENU_NONE, 10)))
    }

    @Test fun theShippedPreloadSpeaksTheChannel() {
        // the preload the app ships (linux/pc_games, the same file the assets carry) names protocol 1 and takes the picks
        val f = listOf(java.io.File("../linux/pc_games/pokedaisy_companion.rb"), java.io.File("linux/pc_games/pokedaisy_companion.rb"))
            .firstOrNull { it.isFile } ?: return org.junit.Assume.assumeTrue("PokeDaisy checkout not next to the app", false)
        val text = f.readText()
        assertTrue(SusanooPreload.speaksChannel(text))
        assertTrue(text.contains("take_channel_pick"))
        assertFalse(SusanooPreload.speaksChannel("CHANNEL_PROTOCOL = 2"))
    }

    @Test fun aPickCarriesTheContextItNamed() {
        val ctx = PickContext(5, 9, 77, 2, SusanooChannel.MENU_COMMAND)
        assertEquals(
            SusanooPick(SusanooChannel.PICK_SWITCH, 3, 2, SusanooChannel.MENU_COMMAND, 77, 9),
            SusanooPick.of(SusanooChannel.PICK_SWITCH, 3, ctx),
        )
    }

    @Test fun theFeedReadsOnlyWhatIsNewAndGrowsItsBufferOnce() {
        val calls = FakeCalls()
        val feed = SusanooFeed(calls)
        assertTrue(feed.usable())
        assertNull(feed.poll()) // nothing published
        calls.publish(1, 77, SusanooChannel.MENU_COMMAND, "{\"a\":\"" + "x".repeat(40_000) + "\"}") // bigger than the feed's first buffer
        val first = feed.poll()!!
        assertEquals(1L, first.header.seq)
        assertTrue(first.json.length > 16_000)
        assertNull(feed.poll()) // unchanged
        calls.publish(2, 77, SusanooChannel.MENU_FIGHT, "{\"b\":1}")
        assertEquals(2L, feed.poll()!!.header.seq)
        feed.reset()
        assertEquals(2L, feed.poll()!!.header.seq) // a new game reads from the start
    }

    @Test fun theFeedIsOffWithAnotherProtocol() {
        assertFalse(SusanooFeed(FakeCalls(protocol = 0)).usable())
        assertFalse(SusanooFeed(FakeCalls(protocol = 2)).usable())
    }

    @Test fun aPickNamesThePresentedSnapshotNotTheNewestOne() {
        val calls = FakeCalls()
        val feed = SusanooFeed(calls)
        val panel = SusanooPanel()
        var now = 0L
        val input = SusanooBattleInput(panel = { panel.context }, send = { calls.submit(it) }, now = { now })

        // The companion shows snapshot 1 (battle 77, command menu).
        calls.publish(1, 77, SusanooChannel.MENU_COMMAND, "{\"n\":1}")
        val shown = feed.poll()!!
        panel.show(shown.header)
        // Snapshot 2 arrives (another menu) but the screen has not been redrawn with it yet.
        calls.publish(2, 77, SusanooChannel.MENU_FIGHT, "{\"n\":2}")
        feed.poll()

        assertTrue(input.pick(SusanooChannel.PICK_ACTION, 0))
        assertEquals(
            listOf(SusanooPick(SusanooChannel.PICK_ACTION, 0, 0, SusanooChannel.MENU_COMMAND, 77, 7)),
            calls.submitted,
        )
    }

    @Test fun noBattleShownNoPick() {
        val calls = FakeCalls()
        val panel = SusanooPanel()
        val input = SusanooBattleInput(panel = { panel.context }, send = { calls.submit(it) }, now = { 0L })
        panel.show(SusanooHeader(1, 7, 0, -1, false, 0, 10))
        input.selectAction(0)
        input.selectMove(1)
        input.back()
        input.switchTo(2)
        assertTrue(calls.submitted.isEmpty())
        panel.clear()
        input.selectAction(0)
        assertTrue(calls.submitted.isEmpty())
    }

    @Test fun theButtonsMapToTheProtocolsKindsAndIndices() {
        val calls = FakeCalls()
        val panel = SusanooPanel()
        var now = 0L
        val input = SusanooBattleInput(panel = { panel.context }, send = { calls.submit(it) }, now = { now })
        panel.show(SusanooHeader(1, 7, 77, 0, true, SusanooChannel.MENU_COMMAND, 10))
        input.selectAction(2)
        input.selectAction(4) // not an action
        input.selectMove(9) // not a move
        input.switchTo(3) // party slot 2 (personality is slot + 1)
        input.switchTo(0) // no slot
        input.switchTo(7) // past the party
        assertEquals(
            listOf(
                SusanooPick(SusanooChannel.PICK_ACTION, 2, 0, SusanooChannel.MENU_COMMAND, 77, 7),
                SusanooPick(SusanooChannel.PICK_SWITCH, 2, 0, SusanooChannel.MENU_COMMAND, 77, 7),
            ),
            calls.submitted,
        )
        panel.show(SusanooHeader(2, 7, 77, 0, true, SusanooChannel.MENU_FIGHT, 10))
        input.selectMove(1)
        input.back()
        assertEquals(SusanooPick(SusanooChannel.PICK_BACK, 0, 0, SusanooChannel.MENU_FIGHT, 77, 7), calls.submitted.last())
    }

    @Test fun fightThenAMoveNameTheirOwnMenuIncarnations() {
        // The device's path: the command menu (token 7), FIGHT is tapped, the game opens its fight menu (token 8), a move is
        // tapped. Each pick names the snapshot on screen, so the second one carries the new incarnation's token.
        val calls = FakeCalls()
        val feed = SusanooFeed(calls)
        val panel = SusanooPanel()
        val input = SusanooBattleInput(panel = { panel.context }, send = { calls.submit(it) }, now = { 0L })
        calls.publish(1, 77, SusanooChannel.MENU_COMMAND, "{\"menu\":\"command\"}")
        panel.show(feed.poll()!!.header)
        input.selectAction(0) // FIGHT
        calls.publish(2, 77, SusanooChannel.MENU_FIGHT, "{\"menu\":\"fight\"}")
        val fight = feed.poll()!!.header
        fight.copy(token = 8).let { panel.show(it) } // the game entered its fight menu: a new incarnation
        input.selectMove(1)
        assertEquals(
            listOf(
                SusanooPick(SusanooChannel.PICK_ACTION, 0, 0, SusanooChannel.MENU_COMMAND, 77, 7),
                SusanooPick(SusanooChannel.PICK_FIGHT, 1, 0, SusanooChannel.MENU_FIGHT, 77, 8),
            ),
            calls.submitted,
        )
    }

    /**
     * A channel that behaves like the game fixture: at the command menu an `action 0` (FIGHT) opens the fight menu with a NEW
     * incarnation; a `fight i` is accepted only in the fight menu, on its current token; anything else is refused the way the
     * core refuses it. This is what the shared BattleButtons' move list meets on the device.
     */
    private class FixtureChannel {
        var token = 7L
        var menu = SusanooChannel.MENU_COMMAND
        val accepted = ArrayList<SusanooPick>()
        val refused = ArrayList<SusanooPick>()

        fun header() = SusanooHeader(seq = token, token = token, battleId = 77, battler = 0, hasBattle = true, menu = menu, len = 10)

        fun submit(pick: SusanooPick): Int {
            if (pick.battleId != 77L) return finish(pick, SusanooChannel.REFUSED_BATTLE_CHANGED)
            if (pick.menu != menu) return finish(pick, SusanooChannel.REFUSED_MENU_CHANGED)
            if (pick.token != token) return finish(pick, SusanooChannel.REFUSED_INCARNATION)
            when (pick.kind) {
                SusanooChannel.PICK_ACTION -> {
                    if (menu != SusanooChannel.MENU_COMMAND) return finish(pick, SusanooChannel.REFUSED_WRONG_MENU)
                    if (pick.index == 0) { // FIGHT: the game opens its fight window, a new menu incarnation
                        menu = SusanooChannel.MENU_FIGHT
                        token++
                    }
                }
                SusanooChannel.PICK_FIGHT -> if (menu != SusanooChannel.MENU_FIGHT) return finish(pick, SusanooChannel.REFUSED_WRONG_MENU)
                else -> return finish(pick, SusanooChannel.REFUSED_WRONG_MENU)
            }
            accepted += pick
            return 0
        }

        private fun finish(pick: SusanooPick, code: Int): Int {
            refused += pick
            return code
        }
    }

    @Test fun aMoveTappedInTheOverlaysListGoesAsFightThenTheMoveOnTheNewIncarnation() {
        // The shared list's tap calls selectMove while the GAME is still at its command menu (BattleLists.kt): FIGHT first,
        // then the move on the fight menu the game publishes.
        val channel = FixtureChannel()
        val panel = SusanooPanel()
        val input = SusanooBattleInput(panel = { panel.context }, send = { channel.submit(it) }, now = { 1_000L }, log = {})
        panel.onPresented = input::onPresented // as SusanooGameActivity wires it
        panel.show(channel.header())
        input.selectMove(1) // Grow Moss, at the command menu
        assertEquals(1, channel.accepted.size) // only FIGHT has gone
        assertEquals(SusanooPick(SusanooChannel.PICK_ACTION, 0, 0, SusanooChannel.MENU_COMMAND, 77, 7), channel.accepted[0])
        assertEquals(SusanooChannel.MENU_FIGHT, channel.menu) // the fixture opened its fight menu (token 8)
        // The next snapshot the feed presents is the fight menu: the waiting move goes, on ITS incarnation.
        panel.show(channel.header())
        assertEquals(2, channel.accepted.size)
        assertEquals(SusanooPick(SusanooChannel.PICK_FIGHT, 1, 0, SusanooChannel.MENU_FIGHT, 77, 8), channel.accepted[1])
        assertTrue(channel.refused.isEmpty()) // the one-pick version was refused, and left the list open
    }

    @Test fun theOldOnePickVersionWouldHaveBeenRefusedAtTheCommandMenu() {
        // The regression this fixes: a fight pick sent on the command menu's context (what selectMove did before).
        val channel = FixtureChannel()
        val panel = SusanooPanel()
        panel.show(channel.header())
        val input = SusanooBattleInput(panel = { panel.context }, send = { channel.submit(it) }, now = { 0L }, log = {})
        val ctx = panel.context!!
        assertEquals(SusanooChannel.REFUSED_WRONG_MENU, channel.submit(SusanooPick.of(SusanooChannel.PICK_FIGHT, 1, ctx)))
        assertEquals(0, channel.accepted.size)
    }

    @Test fun aMoveTappedInTheGamesOwnFightMenuGoesAtOnce() {
        val channel = FixtureChannel().apply { menu = SusanooChannel.MENU_FIGHT; token = 8 }
        val panel = SusanooPanel()
        val input = SusanooBattleInput(panel = { panel.context }, send = { channel.submit(it) }, now = { 0L }, log = {})
        panel.show(channel.header())
        input.selectMove(2)
        assertEquals(listOf(SusanooPick(SusanooChannel.PICK_FIGHT, 2, 0, SusanooChannel.MENU_FIGHT, 77, 8)), channel.accepted)
    }

    @Test fun aWaitingMoveIsDroppedWithoutItsFightMenu() {
        val channel = FixtureChannel()
        val panel = SusanooPanel()
        val logs = ArrayList<String>()
        var now = 0L
        val input = SusanooBattleInput(panel = { panel.context }, send = { channel.submit(it) }, now = { now }, log = { logs += it })
        panel.onPresented = input::onPresented
        panel.show(channel.header())
        input.selectMove(0)
        now += SusanooBattleInput.PENDING_MS + 1
        channel.menu = SusanooChannel.MENU_FIGHT
        channel.token = 8
        panel.show(channel.header()) // too late
        assertEquals(1, channel.accepted.size) // FIGHT only; the move never went
        assertTrue(logs.any { it.contains("no fight menu") })
    }

    @Test fun aWaitingMoveDoesNotGoIntoAnotherBattleAndNoDropIsSilent() {
        val channel = FixtureChannel()
        val panel = SusanooPanel()
        val logs = ArrayList<String>()
        val input = SusanooBattleInput(panel = { panel.context }, send = { channel.submit(it) }, now = { 0L }, log = { logs += it })
        panel.onPresented = input::onPresented
        panel.show(channel.header())
        input.selectMove(3)
        // another battle's fight menu is presented: the move must not go there
        panel.show(SusanooHeader(9, 9, battleId = 99, battler = 0, hasBattle = true, menu = SusanooChannel.MENU_FIGHT, len = 10))
        assertEquals(1, channel.accepted.size)
        // a drop with no menu on screen is logged too
        panel.clear()
        input.selectMove(0)
        assertTrue(logs.any { it.contains("no battle menu") })
        // and every submit is logged with its code
        assertTrue(logs.any { it.contains("pick kind=0 index=0") && it.contains("-> 0") })
    }

    @Test fun anAcceptedPickIsBusyForAWhileARefusedOneIsNot() {
        val calls = FakeCalls()
        val panel = SusanooPanel()
        var now = 1_000L
        val input = SusanooBattleInput(panel = { panel.context }, send = { calls.submit(it) }, now = { now })
        panel.show(SusanooHeader(1, 7, 77, 0, true, SusanooChannel.MENU_COMMAND, 10))
        calls.submitResult = -24 // the core refused: the menu moved on
        assertFalse(input.pick(SusanooChannel.PICK_ACTION, 0))
        assertFalse(input.busy)
        assertEquals(-24, input.lastResult)
        calls.submitResult = SusanooBattleInput.ACCEPTED
        assertTrue(input.pick(SusanooChannel.PICK_ACTION, 0))
        assertTrue(input.busy)
        now += 599
        assertTrue(input.busy)
        now += 1
        assertFalse(input.busy)
    }

    @Test fun theSnapshotsLoadBlockSaysWhatTheGameCanLoad() {
        val c = PcCompanion(java.io.File("g-load"), java.io.File("f-load"))
        // A slots game with the load API: the files its own load screen offers, by name, and no guessed Continue.
        c.snapshot(
            """{"v":19,"save":{"blocked":null,"how":"game","file":"File A.rxdata",
               "load":{"api":true,"slots":["Auto 1.rxdata","File A.rxdata"],"continue":null}}}""",
        )
        assertEquals(listOf("Auto 1.rxdata", "File A.rxdata"), c.saveNow?.slots)
        assertTrue(c.saveNow?.loadApi == true)
        assertNull(c.saveNow?.continueName)
        // A single-file engine: one name, and it is what Continue reads.
        c.snapshot("""{"v":19,"save":{"blocked":null,"how":"game","file":"Game.rxdata",
            "load":{"api":true,"slots":["Game.rxdata"],"continue":"Game.rxdata"}}}""")
        assertEquals(listOf("Game.rxdata"), c.saveNow?.slots)
        assertEquals("Game.rxdata", c.saveNow?.continueName)
        // A load block without the API (an older engine): the list still names the game's file, nothing can be loaded.
        c.snapshot("""{"v":19,"save":{"blocked":null,"how":"pb","file":"Game.rxdata",
            "load":{"api":false,"slots":["Game.rxdata"],"continue":"Game.rxdata"}}}""")
        assertTrue(c.saveNow?.loadApi == false)
        // No load block at all: nothing claimed (no row promises a continue).
        c.snapshot("""{"v":19,"save":{"blocked":null,"how":"game","file":"File A.rxdata"}}""")
        assertEquals(emptyList<String>(), c.saveNow?.slots)
        assertTrue(c.saveNow?.loadApi == false)
        assertNull(c.saveNow?.continueName)
    }

    @Test fun theSnapshotsSaveBlockIsTheGamesOwnGate() {
        val c = PcCompanion(java.io.File("g-nosave"), java.io.File("f-nosave"))
        // A free field with a routine: the tab may offer SAVE and names the file the game's engine publishes.
        c.snapshot("""{"v":19,"save":{"blocked":null,"how":"game","file":"File A.rxdata"}}""")
        assertEquals(null, c.saveNow?.blocked)
        assertEquals("game", c.saveNow?.how)
        assertEquals("File A.rxdata", c.saveNow?.file)
        // Each of the game's reasons is the tab's own.
        for ((word, why) in listOf(
            "battle" to SaveFiles.Blocked.BATTLE,
            "menu" to SaveFiles.Blocked.MENU,
            "message" to SaveFiles.Blocked.MESSAGE,
            "busy" to SaveFiles.Blocked.BUSY,
            "scene" to SaveFiles.Blocked.OFF_THE_MAP,
            "routine" to SaveFiles.Blocked.NO_ROUTINE,
        )) {
            c.snapshot("""{"v":19,"save":{"blocked":"$word","how":null,"file":null}}""")
            assertEquals(word, why, c.saveNow?.blocked)
            assertEquals(null, c.saveNow?.how)
        }
        // No save block (an older preload): nothing claimed, and the SAVE keeps being offered on the request's word.
        c.snapshot("""{"v":19,"field":true}""")
        assertEquals(null, c.saveNow)
        // The JSON nulls read as null, not as the word "null" (a game that names no file still says it can save).
        c.snapshot("""{"v":19,"save":{"blocked":null,"how":"pb","file":null}}""")
        assertEquals(null, c.saveNow?.blocked)
        assertEquals("pb", c.saveNow?.how)
        assertEquals(null, c.saveNow?.file)
    }
}
