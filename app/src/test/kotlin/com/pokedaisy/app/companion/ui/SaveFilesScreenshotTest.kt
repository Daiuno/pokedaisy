package com.pokedaisy.app.companion.ui

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.ScreenOrientation
import com.pokedaisy.app.companion.SaveFiles
import com.pokedaisy.app.companion.data.GameKind
import com.pokedaisy.app.companion.data.SnapshotView
import com.pokedaisy.app.companion.data.activeGame
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * A PC game's SAVES tab (SaveFilesScreen) in the companion's size class, drawn by the real screen over an invented list:
 * a free field (the SAVE offered, the file named), a battle (the SAVE refused with the game's own reason), and a save in
 * progress. Looking at these is how a UI change is checked (CLAUDE.md's "UI work"); the rendering asserts nothing.
 */
class SaveFilesScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(
            screenWidth = 1240, screenHeight = 1080, orientation = ScreenOrientation.LANDSCAPE,
        ),
        theme = "android:Theme.Material.NoActionBar",
    )

    @Before
    fun hosts() {
        installTestHosts(paparazzi.context)
        activeGame = GameKind.ESSENTIALS
        OptionColors.inGame = true
    }

    /**
     * The list an invented game's folder would give: two slots the game names (its own load), one of the game's own backups
     * (listed, not loadable) and two host backups (restored, then the game starts again).
     */
    private val rows = listOf(
        row("File A.rxdata", "File A.rxdata", 1_790_600_000_000L, 148_000, SaveFiles.Row.Kind.GAME, current = true, load = SaveFiles.Row.Load.SLOT),
        row("File B.rxdata", "File B.rxdata", 1_790_500_000_000L, 96_500, SaveFiles.Row.Kind.GAME, load = SaveFiles.Row.Load.SLOT),
        row("Backup000.rxdata", "Backup000.rxdata", 1_790_400_000_000L, 148_000, SaveFiles.Row.Kind.OWN_BACKUP),
        row(
            "backup:20261213-154942", "BACKUP 2026-12-13 15:49:42 · 3 files", 1_790_400_000_000L, 341_000,
            SaveFiles.Row.Kind.HOST_BACKUP, files = 3, load = SaveFiles.Row.Load.RESTART,
        ),
        row(
            "backup:20261210-090000", "BACKUP 2026-12-10 09:00:00 · 2 files", 1_789_900_000_000L, 244_000,
            SaveFiles.Row.Kind.HOST_BACKUP, files = 2, load = SaveFiles.Row.Load.RESTART,
        ),
    )

    private fun row(
        id: String, name: String, at: Long, size: Long, kind: SaveFiles.Row.Kind, current: Boolean = false, files: Int = 1,
        load: SaveFiles.Row.Load = SaveFiles.Row.Load.NONE,
    ) = SaveFiles.Row(id, name, at, size, kind, current, files, load)

    private fun saves(
        blocked: SaveFiles.Blocked? = null, saving: Boolean = false, loading: Boolean = false,
        last: SaveFiles.Result? = null, listed: List<SaveFiles.Row> = rows,
    ) = object : SaveFiles {
        override fun list() = listed
        override val revision get() = 1L
        override val blocked get() = blocked
        override val savingTo get() = "File A.rxdata"
        override val saving get() = saving
        override val loading get() = loading
        override val last get() = last
        override fun requestSave() = Unit
        override fun requestLoad(id: String) = Unit
    }

    /** The companion, on the tab: what a PC game shows (the tab reads SAVES, and there is no STATES). */
    private fun shot(saves: SaveFiles, shown: List<SaveFiles.Row> = rows) = paparazzi.snapshot {
        CompanionScreen(
            SnapshotView(connected = true, game = GameKind.ESSENTIALS, frameCounter = 1),
            saves = saves, initialTab = "STATES", initialSaveRows = shown,
        )
    }

    /** The list without a game's slots: a backup the game won't load, and host backups that restart it. */
    @Test fun savesBackupsOnly() {
        val backups = rows.filter { it.kind != SaveFiles.Row.Kind.GAME }
        shot(saves(listed = backups), backups)
    }

    @Test fun savesOnTheField() = shot(saves())

    @Test fun savesInABattle() = shot(saves(blocked = SaveFiles.Blocked.BATTLE, last = SaveFiles.Result.Refused(SaveFiles.Blocked.BATTLE)))

    @Test fun savesWhileSaving() = shot(saves(saving = true))

    @Test fun savesWhileLoading() = shot(saves(loading = true, last = SaveFiles.Result.Loaded("File B.rxdata")))

    @Test fun savesWhenTheGameHasNoRoutine() = shot(saves(blocked = SaveFiles.Blocked.NO_ROUTINE))
}
