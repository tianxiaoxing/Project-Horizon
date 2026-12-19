package com.droiddeck.launcher.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import com.droiddeck.launcher.frontend.Library
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.projecthorizon.library.*
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w640dp-h360dp-land", application = Application::class)
class HomeShortcutsTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private val launches = mutableListOf<Int>()
    private val details = mutableListOf<String>()
    private val pc = (1..3).map { Library.SteamGame(it, "Title $it", null, "internal") }
    @org.junit.After fun forgetTestGames() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        check(GameStore.update(ctx, emptyList(), pc.map { "PC:steam:${it.appId}" }.toSet()))
    }
    private fun advance() = compose.mainClock.advanceTimeBy(400)
    private fun node(tag: String) = compose.onNodeWithTag(tag)
    private fun card(number: Int) = node("home-game-PC:steam:$number")

    private fun home(ports: List<EmbeddedPort> = emptyList(), ready: Boolean = true): GameLibrary {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        val library = GameLibrary(activity, { pc }, { ready }) {}
        library.scanned(GameDiscovery(emptyList(), ports, null, PeanutsRuntime.Scan(), false, false))
        val style = HomePresentation(activity)
        if (ports.isNotEmpty()) style.platform = LibraryFilter.SWITCH
        val focus = FrontFocus()
        lateinit var input: InputModeManager
        compose.mainClock.autoAdvance = false
        compose.setContent {
            input = LocalInputModeManager.current
            DroidDeckTheme {
                CompositionLocalProvider(LocalFrontFocus provides focus) {
                    ImmersiveHome(style, library, { launches += it.appId }, Modifier.fillMaxSize(),
                        { game, _ -> details += game.id }, {})
                }
            }
        }
        advance()
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        return library
    }

    @Test fun focusedCoverHasSeparateLaunchDetailsAndFavoriteActions() {
        home()
        card(1).requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
        advance()
        node("home-title").assertTextEquals("Title 2")
        card(2).assertIsFocused().performKeyInput { pressKey(Key.ButtonY) }
        advance()
        node("home-favorite").assertIsSelected()
        card(2).assertIsFocused().performKeyInput { pressKey(Key.ButtonX) }
        advance()
        card(2).performKeyInput { pressKey(Key.ButtonA) }
        advance()
        assertEquals(listOf(2), launches)
        assertEquals(listOf("PC:steam:2"), details)
        node("home-favorite").performClick()
        advance()
        node("home-favorite").assertIsNotSelected()
    }

    @Test fun unstarKeepsAnAdjacentCoverFocusedThenReturnsToTheEmptyShelfTab() {
        val library = home()
        compose.runOnIdle { library.games.forEach { library.toggleFavorite(it) } }
        advance()
        node("home-stars").performClick()
        advance()
        for (id in listOf(2, 3, 1)) {
            if (id == 2) card(id).requestFocus()
            advance()
            card(id).assertIsFocused().performKeyInput { pressKey(Key.ButtonY) }
            advance()
            card(id).assertDoesNotExist()
        }
        node("home-stars").assertIsSelected().assertIsFocused()
        assertTrue(launches.isEmpty())
        assertTrue(details.isEmpty())
    }

    @Test fun unavailableEntryCannotLaunchAndTwoTouchesStillOpenDetails() {
        home(ready = false)
        node("home-play").assertDoesNotExist()
        card(1).requestFocus().performKeyInput { pressKey(Key.ButtonX) }
        advance()
        card(2).performClick()
        advance()
        assertTrue(details.isEmpty())
        card(2).performClick()
        advance()
        assertEquals(listOf("PC:steam:2"), details)
        assertTrue(launches.isEmpty())
    }

    @Test fun switchPickerClosesWithBWithoutChangingDefaultOrOpeningDetails() {
        val ports = listOf(false, true).map { edge ->
            EmbeddedPort(File("test-$edge"), "0100123456789ABC", "Test", null, true, edge = edge)
        }
        val library = home(ports)
        val card = node("home-game-SWITCH:0100123456789ABC")
        card.requestFocus()
        advance()
        card.performKeyInput { pressKey(Key.ButtonX) }
        advance()
        node("switch-entry-picker").assertIsDisplayed().performKeyInput { pressKey(Key.ButtonB) }
        advance()
        node("switch-entry-picker").assertDoesNotExist()
        card.assertIsFocused()
        assertNull(library.default(library.games.single { it.platform == GamePlatform.SWITCH }))
        assertTrue(details.isEmpty())
    }
}
