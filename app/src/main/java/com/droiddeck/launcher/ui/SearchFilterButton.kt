package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.AppUiPrefs

@Composable
internal fun SearchFilterButton(
    query: String,
    onQuery: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.stores_search_open),
) {
    val button = remember { FocusRequester() }
    val keyboard = LocalInputModeManager.current
    var editing by remember { mutableStateOf(false) }
    var restoreFocus by remember { mutableStateOf(false) }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            if (keyboard.inputMode == InputMode.Keyboard) focusSoon { button }
            restoreFocus = false
        }
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        SecondaryButton(
            if (query.isBlank()) label else "$label · $query",
            compact = true,
            modifier = Modifier.widthIn(max = 208.dp).focusRequester(button),
        ) { editing = true }
        if (query.isNotBlank()) {
            HeaderIconButton(stringResource(R.string.settings_search_clear), Icons.Filled.Close, "clear-search") {
                onQuery("")
                restoreFocus = true
            }
        }
    }
    if (editing) TextEntryDialog(
        hint, query,
        onDismiss = { editing = false; restoreFocus = true },
        showKeyboardOnOpen = true,
        controllerKeyboard = AppUiPrefs.controllerSearchKeyboard(LocalContext.current),
        onSave = onQuery,
    )
}
