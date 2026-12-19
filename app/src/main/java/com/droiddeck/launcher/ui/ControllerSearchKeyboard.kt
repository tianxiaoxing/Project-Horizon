package com.droiddeck.launcher.ui

import android.icu.text.BreakIterator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.droiddeck.launcher.R
import com.droiddeck.launcher.input.LauncherStickNavigation

private enum class SearchKeyboardLayout(val label: Int, val rows: List<List<String>>) {
    NINE_KEYS(
        R.string.horizon_controller_keyboard_nine,
        listOf(listOf(".-_'", "abc", "def"), listOf("ghi", "jkl", "mno"), listOf("pqrs", "tuv", "wxyz")),
    ),
    NUMBERS(R.string.horizon_controller_keyboard_numbers, listOf("123", "456", "789").map { row -> row.map(Char::toString) }),
    QWERTY(
        R.string.horizon_controller_keyboard_qwerty,
        listOf("qwertyuiop", "asdfghjkl", "zxcvbnm-_.'").map { row -> row.map(Char::toString) },
    ),
}

private data class SearchKeyTap(val group: String, val draft: String, val index: Int, val at: Long)

private const val SEARCH_MULTITAP_MS = 750

internal fun deleteSearchCharacter(value: String): String {
    if (value.isEmpty()) return value
    val characters = BreakIterator.getCharacterInstance().apply { setText(value) }
    return value.substring(0, characters.preceding(value.length))
}

@Composable
internal fun ControllerSearchKeyboard(value: String, onEdit: ((String) -> String) -> Unit, firstKey: FocusRequester, compact: Boolean) {
    CaptureDialogStick()
    var layout by remember { mutableStateOf(SearchKeyboardLayout.NINE_KEYS) }
    var uppercase by remember { mutableStateOf(false) }
    var lastTap by remember { mutableStateOf<SearchKeyTap?>(null) }
    val height = LocalConfiguration.current.screenHeightDp
    val keyHeight = when {
        !compact -> 40.dp
        height >= 386 -> 34.dp
        height >= 340 -> 28.dp
        else -> 24.dp
    }
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(layout) { focusSoon { firstKey } }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (option in SearchKeyboardLayout.entries) {
            SearchKey(
                stringResource(option.label),
                Modifier.weight(1f).heightIn(min = keyHeight).semantics { selected = layout == option },
                active = layout == option,
            ) {
                if (layout != option) {
                    lastTap = null
                    layout = option
                }
            }
        }
    }
    if (!compact) Text(
        value, color = colors.onSurface, minLines = 1, maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().background(colors.surface, Shape12).padding(horizontal = 12.dp, vertical = 8.dp),
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((rowIndex, row) in layout.rows.withIndex()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((column, key) in row.withIndex()) {
                    val letters = if (uppercase) key.uppercase() else key
                    val initialColumn = if (layout == SearchKeyboardLayout.NINE_KEYS) 1 else 0
                    val keyModifier = if (rowIndex == 0 && column == initialColumn) Modifier.focusRequester(firstKey) else Modifier
                    val label = if (layout == SearchKeyboardLayout.NINE_KEYS) key.uppercase() else letters
                    SearchKey(label, keyModifier.weight(1f).heightIn(min = keyHeight)) {
                        if (layout != SearchKeyboardLayout.NINE_KEYS) {
                            onEdit { it + letters }
                        } else {
                            val now = SystemClock.elapsedRealtime()
                            onEdit { draft ->
                                val pending = lastTap?.takeIf { it.group == letters && it.draft == draft && now - it.at < SEARCH_MULTITAP_MS }
                                val index = if (pending == null) 0 else (pending.index + 1) % letters.length
                                val updated = (if (pending == null) draft else draft.dropLast(1)) + letters[index]
                                lastTap = SearchKeyTap(letters, updated, index, now)
                                updated
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val shift = stringResource(R.string.horizon_controller_keyboard_shift)
            val delete = stringResource(R.string.horizon_controller_keyboard_delete)
            if (layout == SearchKeyboardLayout.NUMBERS) {
                SearchKey("0", Modifier.weight(1f).heightIn(min = keyHeight)) { onEdit { it + '0' } }
            } else {
                SearchKey("⇧", Modifier.weight(1f).heightIn(min = keyHeight).semantics {
                    contentDescription = shift
                    selected = uppercase
                }, uppercase) {
                    lastTap = null
                    uppercase = !uppercase
                }
            }
            SearchKey(stringResource(R.string.pckb_key_space), Modifier.weight(3f).heightIn(min = keyHeight)) { onEdit { it + ' ' } }
            SearchKey("⌫", Modifier.weight(1f).heightIn(min = keyHeight).semantics { contentDescription = delete }) {
                onEdit(::deleteSearchCharacter)
            }
        }
    }
}

@Composable
internal fun CaptureDialogStick() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    DisposableEffect(window) {
        val previous = window.callback
        val stick = LauncherStickNavigation(Handler(Looper.getMainLooper())) { event ->
            val decor = window.decorView
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && decor.isInTouchMode) {
                decor.requestFocusFromTouch()
            }
            previous.dispatchKeyEvent(event)
        }
        // The dialog window receives joystick events before they reach the launcher.
        window.callback = object : Window.Callback by previous {
            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
                stick.handle(event) || previous.dispatchGenericMotionEvent(event)
        }
        onDispose {
            stick.cancel()
            window.callback = previous
        }
    }
}

@Composable
private fun SearchKey(label: String, modifier: Modifier, active: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.clip(shape)
            .background(if (active || focused) palette.signal.copy(alpha = 0.20f) else colors.surface)
            .glideBorder(focused, shape, palette.signal, palette.line2)
            .clickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Button, onClick = onClick)
            .controllerConfirm(onClick = onClick),
    ) {
        Text(label, color = colors.onSurface, fontFamily = FontFamily.SansSerif, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
    }
}
