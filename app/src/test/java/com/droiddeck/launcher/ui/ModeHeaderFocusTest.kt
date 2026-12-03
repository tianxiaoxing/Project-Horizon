package com.droiddeck.launcher.ui

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import com.droiddeck.launcher.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w960dp-h540dp-land", application = android.app.Application::class)
class ModeHeaderFocusTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val label get() = context.getString(R.string.stores_search_open)

    @Test fun anAppliedQueryReopensAsAButtonWithoutAnEditableField() {
        var show by mutableStateOf(true)
        var query by mutableStateOf("celeste")
        compose.setContent {
            DroidDeckTheme {
                if (show) ModeHeader("Library", query, { query = it }, "Search games") {}
            }
        }
        compose.onNodeWithText("$label · celeste").assertHasClickAction()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.runOnIdle { show = false }
        compose.waitForIdle()
        compose.runOnIdle { show = true }
        compose.onNodeWithText("$label · celeste").assertHasClickAction()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test fun controllerOpensSearchAndApplyReturnsFocusToTheButton() {
        var query by mutableStateOf("")
        compose.setContent { DroidDeckTheme { ModeHeader("Library", query, { query = it }, "Search games") {} } }
        val button = compose.onNodeWithText(label)
        button.requestFocus()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        button.performKeyPress(key(KeyEvent.KEYCODE_BUTTON_A))
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("celeste")
        button.assertExists()
        compose.onNodeWithText(context.getString(R.string.common_ok)).performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("$label · celeste").assertIsFocused()
        compose.onNodeWithContentDescription(context.getString(R.string.settings_search_clear)).performClick()
        button.assertExists()
    }

    @Test fun controllerBackDiscardsTheDraftAndRestoresFocus() {
        var query by mutableStateOf("celeste")
        compose.setContent { DroidDeckTheme { ModeHeader("Library", query, { query = it }, "Search games") {} } }
        val button = compose.onNodeWithText("$label · celeste")
        button.requestFocus()
        button.performKeyPress(key(KeyEvent.KEYCODE_BUTTON_A))
        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement("hades")
        field.performKeyPress(key(KeyEvent.KEYCODE_BUTTON_B))
        field.assertDoesNotExist()
        button.assertIsFocused()
    }

    private fun key(code: Int) = androidx.compose.ui.input.key.KeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
}
