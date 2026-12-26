package com.droiddeck.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.droiddeck.launcher.core.AppUiPrefs
import com.droiddeck.launcher.HomeApp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.Library
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.projecthorizon.library.EmbeddedPort
import org.projecthorizon.library.GameDiscovery
import org.projecthorizon.library.GameLibrary
import org.projecthorizon.library.GameStore
import org.projecthorizon.library.InstalledGameApp

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h752dp-land", application = android.app.Application::class)
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class NavTabsTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val defaultBar = listOf(HORIZON_HOME, HORIZON_LIBRARY, "switch", HORIZON_ANDROID_GAMES, "pc", "setup", NavTabs.MORE)
    private val defaultMore = listOf("downloads", "updates", "soundtracks", "components", "storage", "sync", "decky", "boot-movies")

    @Before @After fun reset() {
        ctx.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit()
        // Favorite edits keep the title and ID in memory across Robolectric activities.
        if (GameStore.records.isNotEmpty()) {
            check(GameStore.update(ctx, emptyList(), GameStore.records.map { it.id }.toSet()))
        }
        NavTabs.load(ctx)
    }

    @Test fun aFreshInstallShowsTheDefaultBarMoreAndHiddenTabs() {
        assertEquals(defaultBar, navigationKeys(state()))
        assertEquals(defaultMore, NavTabs.more(state()))
        assertEquals(TabPlace.HIDDEN, NavTabs.place(state(), HORIZON_ANDROID_APPS))
        assertEquals(TabPlace.HIDDEN, NavTabs.place(state(), "agent"))
        assertFalse(com.droiddeck.launcher.agent.AgentTab.shown)
        assertTrue(NavTabs.isDefault())
    }

    @Test fun showingMusicOnceKeepsItShownAfterReload() {
        place("soundtracks", TabPlace.BAR)
        NavTabs.load(ctx)
        assertEquals(defaultBar.dropLast(1) + listOf("soundtracks", NavTabs.MORE), navigationKeys(state()))
    }

    @Test fun shelvedTabsLeaveTheBarAndAddMoreAtTheEnd() {
        place("pc", TabPlace.MORE)
        val s = state()
        assertEquals(listOf("pc") + defaultMore, NavTabs.more(s))
        assertEquals(NavTabs.MORE, navigationKeys(s).last())
        assertFalse("pc" in navigationKeys(s))
    }

    @Test fun appsAndTheDevHarnessCanBeShownWithoutHomeScreenOrDeveloperTools() {
        place(HORIZON_ANDROID_GAMES, TabPlace.MORE)
        assertTrue(HORIZON_ANDROID_GAMES in NavTabs.more(state()))
        place("agent", TabPlace.BAR)
        assertTrue(com.droiddeck.launcher.agent.AgentTab.shown)
    }

    @Test fun resettingPutsBackTheDefaultLayout() {
        place("downloads", TabPlace.BAR)
        place("updates", TabPlace.HIDDEN)
        moveTab("downloads", -1)
        assertFalse(NavTabs.isDefault())
        NavTabs.reset(ctx)
        NavTabs.load(ctx)
        assertTrue(NavTabs.isDefault())
        assertEquals(defaultBar, navigationKeys(state()))
    }

    @Test fun anOldLayoutKeepsWhatItsSwitchesShowed() {
        ctx.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear()
            .putBoolean("gameStoresEnabled", false).putBoolean("soundtracksEnabled", false).commit()
        NavTabs.load(ctx)
        val s = state()
        assertTrue(navigationKeys(s).containsAll(listOf(HORIZON_HOME, "pc", HORIZON_ANDROID_GAMES, "components", "setup")))
        assertEquals(listOf("storage", "sync", "decky", "boot-movies"), NavTabs.more(s))
        listOf("stores", "downloads", "soundtracks", "android-apps", "agent").forEach { assertEquals(it, TabPlace.HIDDEN, NavTabs.place(s, it)) }
        val prefs = ctx.getSharedPreferences("session", Context.MODE_PRIVATE)
        assertFalse(prefs.contains("gameStoresEnabled"))
        assertFalse(prefs.contains("soundtracksEnabled"))
    }

    @Test fun hiddenTabsAreNowhereAndSetupCannotBeHidden() {
        place("updates", TabPlace.HIDDEN)
        place("setup", TabPlace.HIDDEN)
        val s = state()
        assertFalse("updates" in navigationKeys(s))
        assertFalse("updates" in NavTabs.more(s))
        assertTrue("setup" in navigationKeys(s))
    }

    @Test fun updatesAndMusicHideLikeAnyOtherTab() {
        place("updates", TabPlace.HIDDEN)
        place("soundtracks", TabPlace.HIDDEN)
        assertEquals(TabPlace.HIDDEN, NavTabs.place(state(), "updates"))
        assertEquals(TabPlace.MORE, NavTabs.place(state(), "components"))
        assertEquals(TabPlace.MORE, NavTabs.place(state(), "downloads"))
        assertEquals(listOf("downloads", "components", "storage", "sync", "decky", "boot-movies"), NavTabs.more(state()))
    }

    @Test fun movingSwapsWithTheNextVisibleTabAndPersists() {
        moveTab("pc", -1)
        val expected = listOf(HORIZON_HOME, HORIZON_LIBRARY, "switch", "pc", HORIZON_ANDROID_GAMES)
        assertEquals(expected, navigationKeys(state()).take(5))
        NavTabs.load(ctx)
        assertEquals(expected, navigationKeys(state()).take(5))
    }

    @Test fun existingLayoutsFoldRelatedPagesIntoEachPlatformAndPreserveItsPosition() {
        val saved = listOf("stores", "updates", "desktop", HORIZON_ANDROID_APPS, "pc", HORIZON_ANDROID_GAMES, "downloads", "setup")
        val arranged = NavTabs.arrange(saved)
        assertEquals(NavTabs.ALL.toSet(), arranged.toSet())
        assertEquals(listOf("updates", "pc", HORIZON_ANDROID_GAMES, "downloads", "setup"),
            arranged.filter { it in saved })
        val legacy = NavTabs.arrange(listOf(HORIZON_ANDROID_APPS, "steam", "games", "desktop", "stores", "setup"))
        assertEquals(listOf(HORIZON_ANDROID_GAMES, "pc", "setup"), legacy.filter { it in listOf(HORIZON_ANDROID_GAMES, "pc", "setup") })
        assertEquals("pc", topLevelPage("stores"))
        assertEquals(HORIZON_ANDROID_GAMES, topLevelPage(HORIZON_ANDROID_APPS))
        assertEquals("pc", parentPage("steam"))
    }

    @Test fun storageAndSyncJoinMoreForUsersWithASavedLayout() {
        ctx.getSharedPreferences("session", Context.MODE_PRIVATE).edit()
            .putString("navTabOrder", "steam,games,soundtracks,stores,desktop,agent,components,android-apps,setup,updates")
            .putString("navTabShelved", "soundtracks").commit()
        NavTabs.load(ctx)
        assertEquals(listOf("soundtracks", "storage", "sync", "decky", "boot-movies"), NavTabs.more(state()))
        place("sync", TabPlace.BAR)
        NavTabs.load(ctx)
        assertTrue("sync" in navigationKeys(state()))
    }

    @Test fun moreCarriesTheDownloadCountAndBadgesOfShelvedTabs() {
        place("downloads", TabPlace.MORE)
        place("setup", TabPlace.MORE)
        val s = state(downloads = 3, setupReady = false)
        assertEquals(3, railCount(s, NavTabs.MORE))
        assertTrue(railBadge(s, NavTabs.MORE))
        place("downloads", TabPlace.BAR)
        assertEquals(0, railCount(s, NavTabs.MORE))
        assertEquals(3, railCount(s, "downloads"))
        assertEquals(0, railCount(s, "stores"))
    }

    @Test fun phonePortraitKeepsAllSevenActionsOnScreen() {
        compose.setContent {
            DroidDeckTheme {
                Box(Modifier.width(360.dp)) { BottomBar(state(), HORIZON_HOME, {}, {}, actions(), Modifier) }
            }
        }
        defaultBar.forEach { compose.onNodeWithTag("rail-$it").assertIsDisplayed().assertWidthIsAtLeast(48.dp) }
    }

    @Test fun shortLandscapeKeepsTheWholeRailReachable() {
        compose.setContent {
            DroidDeckTheme {
                Box(Modifier.height(330.dp)) { SideRail(state(), HORIZON_HOME, {}, {}, actions(), Modifier) }
            }
        }
        defaultBar.forEach { compose.onNodeWithTag("rail-$it").assertIsDisplayed().assertHeightIsAtLeast(44.dp) }
    }

    @Test @Config(qualifiers = "zh-rCN-w853dp-h480dp-land-360dpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun homeOnFiveInchHandheld() = homeJourney(AppUiPrefs.HANDHELD_FIVE,
        AppUiPrefs.handheldScale(AppUiPrefs.HANDHELD_FIVE, 853, 480), "five")

    @Test @Config(qualifiers = "zh-rCN-w960dp-h540dp-land-320dpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun homeOnSixInchHandheld() = homeJourney(AppUiPrefs.HANDHELD_SIX, 125, "six")

    @Test @Config(qualifiers = "zh-rCN-w1097dp-h617dp-land-280dpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun homeOnSevenInchHandheld() = homeJourney(AppUiPrefs.HANDHELD_SEVEN, 125, "seven")

    @Test @Config(qualifiers = "zh-rCN-w800dp-h360dp-land-320dpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun homeOnPhone() = homeJourney(AppUiPrefs.HANDHELD_OFF, 100, "phone")

    @Test @Config(qualifiers = "zh-rCN-w1920dp-h1080dp-land-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun homeOnTvKeepsNavigationInsideTheSafeArea() {
        val saved = AppUiPrefs.externalUi(ctx)
        try {
            AppUiPrefs.setExternalUi(ctx, AppUiPrefs.ExternalUi(margin = 5))
            homeJourney(AppUiPrefs.HANDHELD_SIX, 125, "tv", external = true)
        } finally {
            AppUiPrefs.setExternalUi(ctx, saved)
        }
    }

    private fun homeJourney(mode: Int, scale: Int, name: String, external: Boolean = false) {
        val host = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).create().get()
        val library = GameLibrary(host, { emptyList() }, { true }, {})
        val games = listOf("Aurora", "Blue Skies", "City Lights", "Daybreak", "Echo", "Forest", "Galaxy", "Harbor").mapIndexed { i, title ->
            EmbeddedPort(File(host.cacheDir, "$i.nxpack"), "010000000000000$i", title, null, true)
        }
        library.scanned(GameDiscovery(emptyList(), games, null, org.projecthorizon.library.PeanutsRuntime.Scan(), false, false))
        lateinit var view: android.view.View
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            LauncherDisplayLayout(null, scale, external) {
                CompositionLocalProvider(LocalGameLibrary provides library) {
                    FrontEndScreen(state(handheldMode = mode), actions())
                }
            }
        }
        fun advance() = compose.mainClock.advanceTimeBy(1300)
        advance()
        compose.runOnIdle { view.requestFocusFromTouch() }
        compose.onNodeWithText(ctx.getString(R.string.horizon_game_all)).requestFocus()
        advance()
        val item = compose.onNodeWithTag("home-game-" + library.games[1].id)
        val initial = compose.onNodeWithTag("home-game-" + library.games[0].id)
        initial.requestFocus()
        advance()
        initial.performKeyPress(pad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        advance()
        compose.runOnIdle {
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(image))
            val file = File("build/reports/handheld", "home-$name.png")
            file.parentFile?.mkdirs()
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        item.assertIsFocused().assertIsSelected()
        compose.onNode(hasTestTag("home-title") and hasText("Blue Skies")).assertIsDisplayed()
        compose.onNodeWithTag("home-play").assertIsDisplayed()
        compose.onNodeWithTag("home-quick").assertIsDisplayed()
        compose.onNodeWithTag("home-favorite").assertIsDisplayed()
        if (external) {
            compose.onNodeWithTag("handheld-hints").assertDoesNotExist()
            val menu = compose.onNodeWithTag("home-quick").fetchSemanticsNode().boundsInRoot
            val rail = compose.onNodeWithTag("rail-$HORIZON_HOME").fetchSemanticsNode().boundsInRoot
            assertTrue("TV safe area: $menu $rail", rail.left >= 95f && menu.right <= 1825f && menu.top >= 53f)
        }
        val bounds = item.fetchSemanticsNode().boundsInRoot
        assertTrue("visible card $bounds", bounds.height >= bounds.width)
        item.performKeyPress(pad(android.view.KeyEvent.KEYCODE_BUTTON_A))
        advance()
        compose.onNodeWithTag("horizon-play").assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.horizon_game_favorite)).performClick()
        advance()
        compose.onNode(hasText(ctx.getString(R.string.horizon_game_back)) and hasClickAction()).performClick()
        advance()
        item.assertIsSelected().assertIsFocused()
        compose.onNodeWithTag("home-stars").performClick()
        advance()
        item.assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("home-game-" + library.games.first().id).assertDoesNotExist()
        compose.onNodeWithTag("home-main").performClick()
        advance()
        item.assertIsSelected()
        if (name == "phone") {
            fun shoulder(code: Int, expected: LibraryFilter) {
                val presentation = compose.runOnIdle {
                    val handler = PageBumpers.attached.last { it.belongsTo(view.rootView) }
                    val home = requireNotNull(handler.currentValueOf(LocalHomePresentation))
                    val event = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)
                    assertTrue(PageBumpers.handle(event, view))
                    assertTrue(PageBumpers.handle(android.view.KeyEvent.changeAction(event, android.view.KeyEvent.ACTION_UP), view))
                    assertEquals("shoulder press", expected, home.platform)
                    home
                }
                compose.waitForIdle()
                advance()
                compose.runOnIdle { assertEquals("focus settled", expected, presentation.platform) }
            }
            shoulder(android.view.KeyEvent.KEYCODE_BUTTON_R1, LibraryFilter.SWITCH)
            compose.onNode(hasText(ctx.getString(R.string.horizon_switch_platform)) and hasClickAction() and
                hasAnyAncestor(hasTestTag("home-immersive"))).assertIsSelected()
            val third = compose.onNodeWithTag("home-game-" + library.games[2].id)
            third.performClick()
            advance()
            third.assertIsSelected()
            shoulder(android.view.KeyEvent.KEYCODE_BUTTON_R1, LibraryFilter.ANDROID)
            compose.onNodeWithText(ctx.getString(R.string.hz_home_no_games)).assertIsDisplayed()
            shoulder(android.view.KeyEvent.KEYCODE_BUTTON_L1, LibraryFilter.SWITCH)
            third.assertIsSelected()
            shoulder(android.view.KeyEvent.KEYCODE_BUTTON_L1, LibraryFilter.ALL)
            compose.onNodeWithText(ctx.getString(R.string.horizon_game_all)).assertIsSelected()
            item.assertIsSelected()
            initial.performClick()
            advance()
            initial.assertIsSelected()
            compose.onNode(hasTestTag("home-title") and hasText("Aurora")).assertIsDisplayed()
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w960dp-h540dp-land-320dpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun sixInchHandheldAtFullHd() = handheldLibrary(AppUiPrefs.HANDHELD_SIX, 125)

    @Test @Config(qualifiers = "zh-rCN-w1097dp-h617dp-land-280dpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun sevenInchHandheldAtFullHd() = handheldLibrary(AppUiPrefs.HANDHELD_SEVEN, 125)

    private fun handheldLibrary(mode: Int, expectedScale: Int) {
        val config = ctx.resources.configuration
        val scale = AppUiPrefs.handheldScale(mode, config.screenWidthDp, config.screenHeightDp)
        assertEquals(expectedScale, scale)
        val host = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).create().get()
        val library = GameLibrary(host, { emptyList() }, { true }, {})
        val games = listOf("Sunrise", "Paper Moon", "Metro", "Cloud Nine", "Neon", "Lakeside").mapIndexed { i, name ->
            EmbeddedPort(File(host.cacheDir, "$i.nxpack"), "010000000000000$i", name, null, true)
        }
        library.scanned(GameDiscovery(emptyList(), games, null, org.projecthorizon.library.PeanutsRuntime.Scan(), false, false))
        lateinit var view: android.view.View
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            DroidDeckTheme(appScale = scale) {
                CompositionLocalProvider(LocalGameLibrary provides library) {
                    FrontEndScreen(state(handheldMode = mode), actions())
                }
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithTag("rail-$HORIZON_LIBRARY").performClick()
        compose.mainClock.advanceTimeBy(2_000)
        val hints = compose.onNodeWithTag("handheld-hints").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val card = compose.onNode(hasText("Sunrise") and hasClickAction()).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Card ends at $card above $hints", card.bottom <= hints.top)
        assertTrue("Card too small at $card", card.width >= 260f)
        defaultBar.forEach { compose.onNodeWithTag("rail-$it").assertIsDisplayed() }
        compose.runOnIdle {
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(image))
            val file = File("build/reports/handheld", "screen-$mode.png")
            file.parentFile?.mkdirs()
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h360dp-land-320dpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun quickMenuFromGamepadPreservesTheRail() {
        compose.mainClock.autoAdvance = false
        lateinit var view: android.view.View
        compose.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            DroidDeckTheme { FrontEndScreen(state(downloads = 2), actions()) }
        }
        fun advance() = compose.mainClock.advanceTimeBy(900)
        advance()
        compose.runOnIdle { view.requestFocusFromTouch() }
        val rail = compose.onNodeWithTag("rail-pc")
        rail.performClick()
        advance()
        rail.requestFocus()
        advance()
        rail.assertIsSelected().assertIsFocused().performKeyInput { pressKey(Key.ButtonStart) }
        advance()
        compose.onNodeWithTag("quick-menu").assertExists()
        advance()
        compose.onNodeWithText(com.droiddeck.launcher.BuildConfig.VERSION_NAME).assertExists()
        val first = compose.onNodeWithTag("quick-pad")
        compose.runOnIdle {
            val decor = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
            val image = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            decor.draw(android.graphics.Canvas(image))
            val file = File("build/reports/handheld", "quick-phone.png")
            file.parentFile?.mkdirs()
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        first.assertIsDisplayed().assertIsFocused().performKeyInput { pressKey(Key.ButtonB) }
        advance()
        compose.onNodeWithTag("quick-menu").assertDoesNotExist()
        advance()
        rail.assertIsSelected().assertIsFocused()
        val handled = rail.performKeyPress(pad(android.view.KeyEvent.KEYCODE_BUTTON_START))
        assertTrue("Start not consumed after dismiss. View focus ${view.hasFocus()}, window ${view.hasWindowFocus()}", handled)
        // Allow the dialog window to attach between frames after the raw key-down.
        compose.mainClock.advanceTimeUntil(900) {
            compose.onAllNodesWithTag("quick-menu").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("quick-menu").assertExists()
        advance()
        first.assertIsDisplayed().assertIsFocused()
    }

    @Test fun quickMenuFromKeyboardOpensRuntimeCenter() {
        compose.mainClock.autoAdvance = false
        compose.setContent { DroidDeckTheme { FrontEndScreen(state(), actions()) } }
        fun advance() = compose.mainClock.advanceTimeBy(900)
        advance()
        val rail = compose.onNodeWithTag("rail-$HORIZON_HOME")
        rail.requestFocus()
        advance()
        rail.assertIsFocused().performKeyInput { pressKey(Key.F10) }
        advance()
        compose.onNodeWithTag("quick-menu").assertExists()
        advance()
        compose.onNodeWithTag("quick-pad").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        advance()
        compose.onNodeWithTag("quick-runtime").assertIsFocused().performKeyInput { pressKey(Key.ButtonA) }
        advance()
        compose.onNodeWithTag("runtime-center").assertExists()
        advance()
        compose.onNodeWithTag("runtime-center").assertIsDisplayed()
        compose.onNodeWithTag("quick-menu").assertDoesNotExist()
    }

    @Test fun railLongPressOpensMenuWithoutSwitchingTabs() {
        compose.mainClock.autoAdvance = false
        compose.setContent { DroidDeckTheme { FrontEndScreen(state(), actions()) } }
        compose.mainClock.advanceTimeBy(1200)
        compose.onNodeWithTag("rail-pc").performTouchInput { longClick() }
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithTag("quick-menu").assertIsDisplayed()
        compose.onNodeWithTag("quick-pad").performClick()
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithTag("pad-lab-empty").assertIsDisplayed()
        compose.onNodeWithTag("rail-$HORIZON_HOME").assertIsSelected()
    }

    @Test fun handheldAtSixteenByNineShowsHintsAndWrapsAcrossTheRail() {
        val mode = mutableStateOf(com.droiddeck.launcher.core.AppUiPrefs.HANDHELD_SIX)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            DroidDeckTheme {
                Box(Modifier.width(960.dp).height(540.dp)) {
                    FrontEndScreen(state(handheldMode = mode.value), actions())
                }
            }
        }
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithTag("handheld-hints").assertIsDisplayed()
        defaultBar.forEach { compose.onNodeWithTag("rail-$it").assertIsDisplayed() }
        compose.runOnIdle { checkNotNull(MainTabSteps.handler)(-1) }
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithTag("rail-more").assertIsSelected()
        compose.runOnIdle { checkNotNull(MainTabSteps.handler)(1) }
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithTag("rail-$HORIZON_HOME").assertIsSelected()
        compose.runOnIdle { mode.value = com.droiddeck.launcher.core.AppUiPrefs.HANDHELD_OFF }
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithTag("handheld-hints").assertDoesNotExist()
    }

    @Test fun handheldShouldersReachAppsAndCycleBackWithoutChangingMainPage() {
        val route = mutableStateOf(HORIZON_ANDROID_GAMES)
        compose.setContent {
            CompositionLocalProvider(LocalHandheld provides true, LocalShortPane provides true) {
                DroidDeckTheme { HorizonPlatformHeader(route.value, Modifier.width(620.dp)) { route.value = it } }
            }
        }
        val games = compose.onNodeWithText(ctx.getString(R.string.horizon_tab_games))
        val apps = compose.onNodeWithText(ctx.getString(R.string.horizon_tab_apps))
        games.requestFocus()
        games.performKeyPress(pad(android.view.KeyEvent.KEYCODE_BUTTON_R1))
        apps.assertIsSelected().assertIsFocused()
        apps.performKeyPress(pad(android.view.KeyEvent.KEYCODE_BUTTON_R1))
        games.assertIsSelected().assertIsFocused()
        games.performKeyPress(pad(android.view.KeyEvent.KEYCODE_BUTTON_L1))
        apps.assertIsSelected().assertIsFocused()
    }

    @Test fun narrowPcTabsFitIncludingPorts() {
        compose.setContent {
            CompositionLocalProvider(LocalNarrowPane provides true) {
                DroidDeckTheme { HorizonPlatformHeader("pc", Modifier.width(328.dp)) {} }
            }
        }
        for (label in listOf(R.string.horizon_tab_games, R.string.horizon_short_runtime, R.string.horizon_short_stores, R.string.horizon_short_ports)) {
            compose.onNodeWithText(ctx.getString(label)).assertIsDisplayed().assertWidthIsAtLeast(64.dp)
        }
    }

    @Test fun sideRailShowsTheDownloadCountOnMoreWhenDownloadsIsShelved() {
        place("downloads", TabPlace.MORE)
        val s = state(downloads = 2)
        compose.setContent {
            DroidDeckTheme {
                CompositionLocalProvider(LocalFrontFocus provides FrontFocus()) {
                    Box(Modifier.height(752.dp)) { SideRail(s, HORIZON_HOME, {}, {}, actions(), Modifier) }
                }
            }
        }
        compose.onNodeWithTag("rail-downloads").assertDoesNotExist()
        compose.onNode(hasTestTag("rail-more")).assertIsDisplayed()
        compose.onNode(hasText("2") and hasParentTag("rail-more"), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun morePageListsShelvedTabsWithTheirCount() {
        place("downloads", TabPlace.MORE)
        place("components", TabPlace.MORE)
        val s = state(downloads = 4)
        compose.setContent {
            DroidDeckTheme {
                CompositionLocalProvider(LocalFrontFocus provides FrontFocus()) {
                    FocusGlideHost { Box(Modifier.fillMaxSize()) { MorePage(s, actions(), {}, Modifier.fillMaxSize()) } }
                }
            }
        }
        compose.onNodeWithTag("more-downloads").assertIsDisplayed()
        compose.onNodeWithTag("more-components").assertIsDisplayed()
        compose.onNode(hasText("4") and hasParentTag("more-downloads"), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun backFromAShelvedTabReturnsToMore() {
        place("pc", TabPlace.MORE)
        var back: androidx.activity.OnBackPressedDispatcher? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            back = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            DroidDeckTheme { FrontEndScreen(state(), actions(), page = null) }
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithTag("rail-more").performClick()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithTag("more-pc").performClick()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithTag("more-pc").assertDoesNotExist()
        compose.runOnIdle { back!!.onBackPressed() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("more-pc").assertIsDisplayed()
    }

    @Test fun startupWithHomeHiddenNeverLandsOnABareComponentsSelection() {
        place(HORIZON_HOME, TabPlace.HIDDEN)
        repeat(NavTabs.ALL.size) { moveTab("components", -1) }
        assertEquals("components", navigationKeys(state()).first())
        compose.mainClock.autoAdvance = false
        compose.setContent { DroidDeckTheme { FrontEndScreen(state(), actions(), page = null) } }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNode(hasText(ctx.getString(com.droiddeck.launcher.R.string.content_page_gone))).assertDoesNotExist()
        compose.onNode(hasTestTag("rail-$HORIZON_LIBRARY") and androidx.compose.ui.test.isSelected()).assertExists()
    }

    @Test fun androidPaneEntryTargetsGamesAndDirectionsReachAppsAndReturn() {
        val focus = FrontFocus()
        val route = mutableStateOf(HORIZON_ANDROID_GAMES)
        compose.setContent {
            CompositionLocalProvider(LocalFrontFocus provides focus) {
                DroidDeckTheme { HorizonPlatformHeader(route.value, Modifier) { route.value = it } }
            }
        }
        compose.runOnIdle { focus.paneEntry().requestFocus() }
        val games = compose.onNodeWithText(ctx.getString(R.string.horizon_tab_games))
        val apps = compose.onNodeWithText(ctx.getString(R.string.horizon_tab_apps))
        games.assertIsSelected().assertIsFocused()
        games.performKeyPress(pad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        apps.assertIsSelected().assertIsFocused()
        compose.runOnIdle { assertEquals(HORIZON_ANDROID_APPS, route.value) }
        apps.performKeyPress(pad(android.view.KeyEvent.KEYCODE_DPAD_LEFT))
        games.assertIsSelected().assertIsFocused()
    }

    @Test fun pcGamesOffersSteamLaunchAndSteamPageSeparately() {
        val host = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).create()
        val library = GameLibrary(host.get(), { emptyList() }, { false }, {})
        var starts = 0
        var page: String? = null
        compose.setContent {
            DroidDeckTheme {
                CompositionLocalProvider(LocalGameLibrary provides library) {
                    HorizonGamePage("pc", state(), actions(onPlay = { starts++ }), Modifier.fillMaxSize()) { page = it }
                }
            }
        }
        val play = compose.onNodeWithTag("pc-play-steam")
        play.assertIsDisplayed().requestFocus()
        play.performKeyPress(pad(android.view.KeyEvent.KEYCODE_BUTTON_A))
        compose.runOnIdle {
            assertEquals(1, starts)
            assertEquals(null, page)
        }
        compose.onNodeWithText(ctx.getString(R.string.horizon_pc_steam_page)).performClick()
        compose.runOnIdle {
            assertEquals(1, starts)
            assertEquals("steam", page)
        }
    }

    @Test fun shortPcPaneKeepsGamesVisibleAndManagementAccessible() {
        val host = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).create().get()
        val pc = Library.SteamGame(12, "Local game", null, "steam")
        val library = GameLibrary(host, { listOf(pc) }, { true }, {})
        library.scanned(GameDiscovery(emptyList(), emptyList(), null, org.projecthorizon.library.PeanutsRuntime.Scan(), false, false))
        compose.setContent {
            DroidDeckTheme {
                CompositionLocalProvider(LocalGameLibrary provides library, LocalShortPane provides true) {
                    Box(Modifier.width(480.dp).height(204.dp)) {
                        HorizonGamePage("pc", state(), actions(), Modifier.fillMaxSize()) {}
                    }
                }
            }
        }
        compose.onNodeWithTag("pc-play-steam").assertIsDisplayed()
        compose.onNode(hasText("Local game") and hasClickAction()).assertIsDisplayed()
        val manage = compose.onNodeWithTag("horizon-manage")
        manage.assertIsDisplayed().performClick()
        compose.onNodeWithText(ctx.getString(R.string.horizon_pc_steam_page)).assertIsDisplayed()
        manage.performClick()
        compose.onNode(hasText("Local game") and hasClickAction()).assertIsDisplayed()
    }

    @Test fun libraryCardsAlignAcrossAndroidIconsPcCoversAndSwitchPlaceholders() {
        val host = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).create().get()
        val cover = File(host.cacheDir, "pc-cover.png")
        cover.outputStream().use { Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val pc = Library.SteamGame(1, "PC game", cover, "steam")
        val library = GameLibrary(host, { listOf(pc) }, { true }, {})
        val icon = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val android = HomeApp.LaunchableApp("Android game", "test.game", "MainActivity", icon, game = true)
        val switchTitle = "Switch game with a longer title in the library"
        val switch = EmbeddedPort(File(host.cacheDir, "game.nxpack"), "0100000000000001", switchTitle, null, true)
        library.scanned(GameDiscovery(listOf(InstalledGameApp(android, false)), listOf(switch), null,
            org.projecthorizon.library.PeanutsRuntime.Scan(), false, false))

        compose.setContent {
            DroidDeckTheme {
                CompositionLocalProvider(LocalGameLibrary provides library) {
                    Box(Modifier.width(468.dp)) {
                        HorizonGamePage(HORIZON_LIBRARY, state(), actions(), Modifier.fillMaxSize()) {}
                    }
                }
            }
        }

        fun card(title: String) = compose.onNode(hasText(title) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val androidCard = card("Android game")
        assertTrue(androidCard.height > androidCard.width)
        assertEquals(androidCard.height, card("PC game").height, 1f)
        assertEquals(androidCard.height, card(switchTitle).height, 1f)
    }

    @Test fun setupListMovesATabAcrossTheMoreLineWithTheControllerAndHidesWithItsSwitch() {
        moveTab("pc", 1)
        compose.setContent {
            DroidDeckTheme {
                CompositionLocalProvider(LocalFrontFocus provides FrontFocus()) {
                    androidx.compose.foundation.layout.Column(Modifier.height(752.dp).verticalScroll(rememberScrollState())) {
                        TabsSettingsGroup(MenuHost(), state(), actions())
                    }
                }
            }
        }
        val last = navigationKeys(state()).last { it != NavTabs.MORE }
        compose.onNodeWithTag("tab-row-$last").requestFocus()
        compose.onNodeWithTag("tab-row-$last").performKeyPress(pad(android.view.KeyEvent.KEYCODE_BUTTON_Y))
        compose.onNodeWithTag("tab-row-$last").performKeyPress(pad(android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        compose.onNodeWithTag("tab-row-$last").performKeyPress(pad(android.view.KeyEvent.KEYCODE_BUTTON_Y))
        compose.runOnIdle { assertEquals(last, NavTabs.more(state()).first()) }
        compose.onNodeWithTag("tab-shown-pc").performClick()
        compose.runOnIdle { assertFalse("pc" in navigationKeys(state())) }
        compose.onNodeWithTag("tab-shown-setup").performClick()
        compose.runOnIdle { assertTrue("setup" in navigationKeys(state())) }
    }

    private fun pad(code: Int) = androidx.compose.ui.input.key.KeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))

    private fun place(key: String, where: TabPlace, s: FrontEndState = state()) {
        NavTabs.setHidden(ctx, key, where == TabPlace.HIDDEN)
        if (where == TabPlace.HIDDEN) return
        val keys = NavTabs.listed(s)
        val more = keys.filter { if (it == key) where == TabPlace.MORE else it in NavTabs.shelved }
        NavTabs.rearrange(ctx, s, keys - more.toSet(), more)
    }

    private fun moveTab(key: String, step: Int, s: FrontEndState = state()) {
        val keys = NavTabs.listed(s)
        val rows = moveTabRow(tabRows(keys.filter { it !in NavTabs.shelved }, keys.filter { it in NavTabs.shelved }), key, step) ?: return
        val split = rows.indexOf(rows.first { it !in keys })
        NavTabs.rearrange(ctx, s, rows.subList(0, split), rows.subList(split + 1, rows.size))
    }

    private fun hasParentTag(tag: String) = androidx.compose.ui.test.hasAnyAncestor(hasTestTag(tag))

    private fun state(downloads: Int = 0, setupReady: Boolean = true, handheldMode: Int = 0) = FrontEndState(
        handheldMode = handheldMode,
        installed = "r9", ready = setupReady, available = null, busy = false, stage = "", percent = -1,
        desktopInstalled = true, offlineAccount = null, offline = false, frameGenLabel = "", romsDir = null, logsEnabled = false,
        steamGames = emptyList(), emulators = emptyList(), running = null,
        storeDownloadsActive = downloads,
    )

    private fun actions(onPlay: () -> Unit = {}) = FrontEndActions(
        onPlay = onPlay, onPlayDesktopUi = {}, onSteamGame = {}, onDesktop = {}, onEmulator = {}, onRom = {}, onResume = {},
        onSteamSettings = {}, onDesktopSettings = {}, onInstallPackage = {}, onRemovePackage = {},
        onRuntime = {}, onFrameGenPick = {}, onImportLossless = {}, onProtons = {}, onComponents = {},
        onPerformance = {}, onRoms = {}, onFiles = {}, onLogs = {}, onOffline = {},

        onSetPhantomProcessLimit = { _, _ -> }, onRemoveDesktop = {},
    )
}
