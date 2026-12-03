package com.droiddeck.launcher.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.R
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NavigationSelectionTest {
    @get:Rule val compose = createRobolectricComposeRule()

    @Before fun controlAnimationFrames() {
        compose.mainClock.autoAdvance = false
    }

    @Test fun tabStripAnnouncesSelectionAndUpdatesAfterClick() {
        val selected = mutableIntStateOf(0)
        compose.setContent { DroidDeckTheme { TabStrip(listOf("First", "Second"), selected.intValue, { selected.intValue = it }) } }
        verify("First", "Second")
    }

    @Test fun sheetChipsAnnounceSelectionAndUpdateAfterClick() {
        val selected = mutableIntStateOf(0)
        compose.setContent { DroidDeckTheme { SheetChips(listOf("First", "Second"), selected.intValue) { selected.intValue = it } } }
        verify("First", "Second")
    }

    @Test fun segmentedTabsHaveOneTabRoleAndAnnounceTheirGroup() {
        val selected = mutableIntStateOf(0)
        compose.setContent { DroidDeckTheme { SegmentedTabs(listOf(0 to "First", 1 to "Second"), selected.intValue) { selected.intValue = it } } }
        verify("First", "Second")
    }

    @Test fun switchGameHeaderKeepsTheRuntimeRouteAndTheWayBackToGames() {
        assumeTrue(BuildConfig.DEBUG)
        val current = mutableStateOf("switch")
        compose.setContent {
            DroidDeckTheme {
                HorizonPlatformHeader(current.value, Modifier.size(360.dp, 600.dp)) { current.value = it }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        val context = RuntimeEnvironment.getApplication()
        val games = compose.onNodeWithText(context.getString(R.string.horizon_tab_games))
        val runtime = compose.onNodeWithText(context.getString(R.string.horizon_game_embedded_switch))
        assertTab(games, true)
        assertTab(runtime, false)

        runtime.performClick()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("switch-tools", current.value)
        assertTab(runtime, true)
        games.performClick()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("switch", current.value)
        assertTab(games, true)
    }

    @Test fun sideRailExposesSelectionEvenWhenOnlyIconsAreVisible() {
        val selected = mutableStateOf(HORIZON_HOME)
        Hops.railPreview = null
        compose.setContent {
            DroidDeckTheme {
                SideRail(FrontEndState(
                    installed = "r9", ready = true, available = null, busy = false, stage = "", percent = -1,
                    desktopInstalled = true, offlineAccount = null, offline = false, frameGenLabel = "",
                    romsDir = null, logsEnabled = false, steamGames = emptyList(), emulators = emptyList(), running = null,
                ), selected.value, { selected.value = it }, {}, actions, Modifier.size(300.dp, 600.dp))
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        val home = compose.onNodeWithTag("rail-$HORIZON_HOME")
        val games = compose.onNodeWithTag("rail-$HORIZON_LIBRARY")
        assertTab(home, true)
        assertTab(games, false)
        games.performClick()
        compose.mainClock.advanceTimeBy(1_000)
        assertTab(home, false)
        assertTab(games, true)
        assertGroup()
    }

    private fun verify(first: String, second: String) {
        compose.mainClock.advanceTimeBy(1_000)
        val a = compose.onNodeWithText(first)
        val b = compose.onNodeWithText(second)
        assertTab(a, true)
        assertTab(b, false)
        b.performClick()
        compose.mainClock.advanceTimeBy(1_000)
        assertTab(a, false)
        assertTab(b, true)
        assertGroup()
    }

    private fun assertTab(node: SemanticsNodeInteraction, selected: Boolean) {
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertHasClickAction()
        if (selected) node.assertIsSelected() else node.assertIsNotSelected()
    }

    private fun assertGroup() {
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)).assertCountEquals(1)
    }

    private val actions = FrontEndActions(
        onPlay = {}, onPlayDesktopUi = {}, onSteamGame = {}, onDesktop = {}, onEmulator = {},
        onRom = {}, onResume = {}, onSteamSettings = {}, onDesktopSettings = {},
        onInstallPackage = {}, onRemovePackage = {}, onRuntime = {}, onFrameGenPick = {},
        onImportLossless = {}, onProtons = {}, onComponents = {}, onPerformance = {},
        onRoms = {}, onFiles = {}, onLogs = {}, onOffline = {},
        onSetPhantomProcessLimit = { _, _ -> },
    )
}
