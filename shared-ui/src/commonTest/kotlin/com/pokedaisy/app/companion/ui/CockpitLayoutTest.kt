package com.pokedaisy.app.companion.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** BATTLE COCKPIT on every companion size (HomeLayoutTest's screens, the BATTLE tab's room in GBA pixels). */
class CockpitLayoutTest {
    private class Screen(val name: String, val w: Float, val h: Float, val short: Boolean, val text: CockpitLayouts.Text, val columns: Int)

    private val big = CockpitLayouts.Text(line = 21.4f, small = 16f)
    private val stepped = CockpitLayouts.Text(line = 16f, small = 16f)
    private val large = CockpitLayouts.Text(line = 26.7f, small = 21.4f)

    private val screens = listOf(
        Screen("RG DS", 320f, 206f, true, stepped, 2),
        Screen("phone upright, default", 360f, 265f, true, stepped, 2),
        Screen("phone upright, smallest", 360f, 170f, true, stepped, 2),
        Screen("phone upright, full", 360f, 480f, false, stepped, 1),
        Screen("Retroid Pocket Duo", 427f, 272f, false, big, 2),
        Screen("AYN Thor", 413f, 312f, false, big, 2),
        Screen("RP6 window", 443f, 270f, false, stepped, 2),
        Screen("side panel", 480f, 490f, false, big, 2),
        Screen("side panel 4:3", 320f, 430f, false, big, 1),
        Screen("docked narrow pane", 230f, 470f, false, big, 1),
        Screen("Thor top screen (SWAP SCREENS)", 640f, 312f, false, big, 2),
    )

    @Test
    fun everyScreenFitsWithoutScrolling() {
        for (s in screens) for (t in listOf(s.text, large)) for (hints in listOf(true, false)) for (team in listOf(true, false)) {
            val l = CockpitLayouts.layout(s.w, s.h, t, hasCoach = hints, hasTeam = team, short = s.short)
            val what = "${s.name}, text $t, hints $hints, team $team"
            assertEquals(s.columns, l.columns, what)
            val min = CockpitLayouts.minRow(l.columns, l.typeRow, t)
            assertTrue(l.rowH >= min - 0.01f, "$what: rows ${l.rowH} under $min")
            // The smallest screens with the largest text may only just fit the moves; everything else must fit whole.
            if (l.total > s.h + 0.01f) assertTrue(!l.coach && !l.team && !l.foePicture && !l.threat, "$what: ${l.total} over ${s.h} with parts left")
            if (!hints) assertFalse(l.coach || l.threat, "$what: hints off shows the plan")
        }
    }

    @Test
    fun thorKeepsEverything() {
        val l = CockpitLayouts.layout(413f, 312f, big, hasCoach = true, hasTeam = true)
        assertTrue(l.coach && l.team && l.foePicture && l.threat && l.typeRow)
    }

    @Test
    fun aShortScreenDropsThePlanFirst() {
        val l = CockpitLayouts.layout(320f, 206f, stepped, hasCoach = true, hasTeam = true, short = true)
        assertFalse(l.coach)
        assertTrue(l.total <= 206.01f)
    }

    @Test
    fun aNarrowPaneHasNoTypeLineOrPicture() {
        val l = CockpitLayouts.layout(230f, 470f, big, hasCoach = true, hasTeam = true)
        assertEquals(1, l.columns)
        assertFalse(l.typeRow)
        assertFalse(l.foePicture)
    }
}
