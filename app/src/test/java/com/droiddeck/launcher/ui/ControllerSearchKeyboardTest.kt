package com.droiddeck.launcher.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.AppUiPrefs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h360dp-land", application = android.app.Application::class)
class ControllerSearchKeyboardTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val search get() = context.getString(R.string.stores_search_open)
    private val confirm get() = context.getString(R.string.common_ok)

    @Test fun searchUsesAndroidInputByDefault() {
        val submitted = showSearch()
        compose.onNodeWithText(search).performClick()

        compose.onNodeWithText("q").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("中文")
        compose.onNodeWithText(confirm).performClick()

        assertEquals(listOf("中文"), submitted)
    }

    @Test fun gamepadSelectsKeysAndCancelRestoresTheSearchButtonWithoutSubmitting() {
        AppUiPrefs.setControllerSearchKeyboard(context, true)
        val submitted = showSearch()
        val trigger = compose.onNodeWithText(search)
        trigger.requestFocus().performKeyInput { pressKey(Key.ButtonA) }

        compose.onNodeWithText("ABC").assertIsFocused().performKeyInput {
            pressKey(Key.ButtonA)
            pressKey(Key.DirectionRight)
        }
        compose.onNodeWithText("DEF").assertIsFocused().performKeyInput { pressKey(Key.ButtonA) }
        compose.onNodeWithText("ad").assertIsDisplayed()
        compose.onNodeWithText("DEF").performKeyInput { pressKey(Key.ButtonB) }
        trigger.assertIsFocused()
        assertEquals(emptyList<String>(), submitted)

        trigger.performKeyInput { pressKey(Key.ButtonA) }
        compose.onNodeWithText("ABC").assertIsFocused().performKeyInput {
            pressKey(Key.ButtonA)
            pressKey(Key.ButtonY)
            pressKey(Key.ButtonA)
            pressKey(Key.ButtonX)
        }
        compose.onNodeWithText("a ").assertIsDisplayed()
        compose.onNodeWithText("ABC").performKeyInput {
            pressKey(Key.ButtonX)
            pressKey(Key.ButtonStart)
        }
        compose.onNodeWithText("$search · a").assertIsFocused()
        assertEquals(listOf("a"), submitted)
    }

    @Test fun nineKeyCanCycleLettersAndKeepTheDraftThroughLayoutChanges() {
        AppUiPrefs.setControllerSearchKeyboard(context, true)
        val submitted = showSearch()
        compose.onNodeWithText(search).requestFocus().performKeyInput { pressKey(Key.ButtonA) }
        compose.onNodeWithText("q").assertDoesNotExist()
        compose.onNodeWithText(confirm).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.pckb_android)).assertIsDisplayed()
        compose.onNodeWithText("ABC").assertIsFocused().performKeyInput {
            pressKey(Key.ButtonA)
            pressKey(Key.ButtonA)
        }
        compose.onNodeWithText("b").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.horizon_controller_keyboard_numbers)).performClick()
        compose.onNodeWithText("1").assertIsFocused().performKeyInput { pressKey(Key.ButtonA) }
        compose.onNodeWithText("0").performClick()
        compose.onNodeWithText(context.getString(R.string.horizon_controller_keyboard_qwerty)).performClick()
        compose.onNodeWithText("q").assertIsFocused().performKeyInput {
            pressKey(Key.ButtonA)
            pressKey(Key.ButtonStart)
        }
        assertEquals(listOf("b10q"), submitted)
    }

    @Test fun backspaceDeletesAWholeGraphemeAndAndroidInputKeepsTheDraft() {
        AppUiPrefs.setControllerSearchKeyboard(context, true)
        val initial = "Steam👨‍👩‍👧"
        val submitted = showSearch(initial)
        compose.onNodeWithText("$search · $initial").performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.horizon_controller_keyboard_delete)).performClick()
        compose.onNodeWithText("Steam").assertIsDisplayed()

        compose.onNodeWithText(context.getString(R.string.pckb_android)).assertIsDisplayed().performClick()
        val editor = compose.onNode(hasSetTextAction())
        editor.assertTextEquals("Steam").performTextInput(" 中文")
        compose.onNodeWithText(context.getString(R.string.horizon_controller_search_keyboard)).performClick()
        compose.onNodeWithText("Steam 中文").assertIsDisplayed()
        compose.onNodeWithText(confirm).performClick()

        assertEquals(listOf("Steam 中文"), submitted)
    }

    private fun showSearch(initial: String = ""): List<String> {
        val submitted = mutableListOf<String>()
        lateinit var inputMode: InputModeManager
        compose.setContent {
            DroidDeckTheme {
                inputMode = LocalInputModeManager.current
                var query by remember { mutableStateOf(initial) }
                SearchFilterButton(query, {
                    submitted.add(it)
                    query = it
                }, search)
            }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        return submitted
    }
}
