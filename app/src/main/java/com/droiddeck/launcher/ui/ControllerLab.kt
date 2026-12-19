package com.droiddeck.launcher.ui

import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.droiddeck.launcher.R
import com.droiddeck.launcher.input.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun connectedPads(): List<InputDevice> {
    val manager = LocalContext.current.getSystemService(InputManager::class.java) ?: return emptyList()
    fun scan() = manager.inputDeviceIds.map { manager.getInputDevice(it) }.filterNotNull().filter { PadBridge.isFromController(it) }
    var pads by remember(manager) { mutableStateOf(scan()) }
    DisposableEffect(manager) {
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) { pads = scan() }
            override fun onInputDeviceRemoved(id: Int) { pads = scan() }
            override fun onInputDeviceChanged(id: Int) { pads = scan() }
        }
        manager.registerInputDeviceListener(listener, Handler(Looper.getMainLooper()))
        onDispose { manager.unregisterInputDeviceListener(listener) }
    }
    return pads
}

@Composable
internal fun ControllerLabRow() {
    var open by remember { mutableStateOf(false) }
    ActionRow(stringResource(R.string.hz_pad_lab), stringResource(R.string.hz_pad_help),
        stringResource(R.string.hz_pad_open), { open = true }, modifier = Modifier.testTag("pad-lab-open"))
    if (open) ControllerLab { open = false }
}

@Composable
internal fun ControllerLab(close: () -> Unit) {
    val pads = connectedPads()
    var selected by remember { mutableIntStateOf(-1) }
    val device = pads.firstOrNull { it.id == selected } ?: pads.firstOrNull()
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(8.dp).widthIn(max = 760.dp).fillMaxWidth().heightIn(max = 580.dp),
            shape = Shape12, color = MaterialTheme.colorScheme.surface) {
            key(device?.id, device?.descriptor) {
                if (device == null) {
                    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(stringResource(R.string.hz_pad_lab), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.hz_pad_connect), Modifier.testTag("pad-lab-empty"))
                        SecondaryButton(stringResource(R.string.horizon_game_back), modifier = Modifier.controllerBack(close), onClick = close)
                    }
                } else PadPanel(device, pads, { selected = it }, close)
            }
        }
    }
}

private val faceKeys = linkedMapOf(
    KeyEvent.KEYCODE_BUTTON_A to "A", KeyEvent.KEYCODE_BUTTON_B to "B",
    KeyEvent.KEYCODE_BUTTON_X to "X", KeyEvent.KEYCODE_BUTTON_Y to "Y",
    KeyEvent.KEYCODE_BUTTON_L1 to "L1", KeyEvent.KEYCODE_BUTTON_R1 to "R1",
    KeyEvent.KEYCODE_BUTTON_THUMBL to "L3", KeyEvent.KEYCODE_BUTTON_THUMBR to "R3",
    KeyEvent.KEYCODE_BUTTON_SELECT to "Select", KeyEvent.KEYCODE_BUTTON_START to "Start",
    KeyEvent.KEYCODE_DPAD_LEFT to "←", KeyEvent.KEYCODE_DPAD_UP to "↑",
    KeyEvent.KEYCODE_DPAD_DOWN to "↓", KeyEvent.KEYCODE_DPAD_RIGHT to "→",
)

@Composable
private fun PadPanel(device: InputDevice, pads: List<InputDevice>, select: (Int) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val host = rememberMenuHost()
    val globalZone = ControllerPrefs.deadZone(context)
    val split = JoyCon.side(device) >= 0
    var draft by remember { mutableStateOf(PadTuning.forDevice(device)) }
    var testing by remember { mutableStateOf(false) }
    var adjusting by remember { mutableStateOf(false) }
    var centering by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<PadReading?>(null) }
    var triggers by remember { mutableStateOf(PadTriggers()) }
    var held by remember { mutableStateOf(emptySet<Int>()) }
    var last by remember { mutableStateOf("") }
    var message by remember { mutableIntStateOf(0) }
    val reader = remember { PadReader() }
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    fun stop() {
        testing = false
        centering = false
        held = emptySet()
        reader.resetTriggers()
        triggers = PadTriggers()
    }
    fun back() {
        when {
            testing || centering -> stop()
            adjusting -> { adjusting = false; message = 0 }
            else -> close()
        }
    }
    val capture = testing || centering
    var unstable by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf<Sticks?>(null) }
    LaunchedEffect(centering) {
        if (centering) {
            delay(1500)
            val value = reading?.normalized
            message = when {
                value == null -> R.string.hz_pad_no_sample
                unstable || !value.near(Sticks(), .25f) -> R.string.hz_pad_bad_center
                else -> {
                    draft = draft.copy(center = value)
                    R.string.hz_pad_center_ready
                }
            }
            stop()
        }
    }
    DisposableEffect(window, capture) {
        if (window == null) return@DisposableEffect onDispose {}
        val previous = window.callback
        val stick = LauncherStickNavigation(Handler(Looper.getMainLooper())) { event -> previous.dispatchKeyEvent(event) }
        window.callback = object : Window.Callback by previous {
            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                if (!PadBridge.isControllerMotionEvent(event)) return previous.dispatchGenericMotionEvent(event)
                if (event.deviceId == device.id && !split && event.actionMasked == MotionEvent.ACTION_MOVE) {
                    val sample = reader.read(event, device)
                    reading = sample
                    triggers = sample.triggers
                    if (centering) {
                        if (origin == null) origin = sample.normalized
                        if (!sample.normalized.near(origin!!, .035f)) unstable = true
                    }
                }
                return capture || stick.handle(event) || previous.dispatchGenericMotionEvent(event)
            }
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (!capture || !PadBridge.isControllerKeyEvent(event)) return previous.dispatchKeyEvent(event)
                if (event.deviceId != device.id) return true
                val code = event.keyCode
                triggers = reader.key(event, device, triggers)
                if (event.action == KeyEvent.ACTION_DOWN) {
                    held = held + code
                    last = faceKeys[code] ?: KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_BUTTON_").removePrefix("KEYCODE_")
                } else if (event.action == KeyEvent.ACTION_UP) {
                    held = held - code
                    if (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK) stop()
                }
                return true
            }
        }
        onDispose { stick.cancel(); window.callback = previous }
    }
    val zone = (if (draft.deadZone < 0) globalZone else draft.deadZone) / 100f
    val raw = reading?.raw ?: Sticks()
    val out = reading?.let { draft.corrected(it.normalized).withDeadZone(zone) } ?: Sticks()
    val pal = LocalPalette.current
    Column(Modifier.controllerBack(::back).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(device.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Bold, fontSize = 16.sp)
            val status = when {
                centering -> R.string.hz_pad_centering
                testing -> R.string.hz_pad_testing
                adjusting -> R.string.hz_pad_adjust
                reading != null || last.isNotBlank() -> R.string.hz_pad_connected
                else -> R.string.hz_pad_ready
            }
            Text(stringResource(status), Modifier.testTag("pad-status"), color = pal.signal,
                fontSize = 12.sp, maxLines = 1)
            if (testing && last.isNotBlank()) {
                Text(stringResource(R.string.hz_pad_last, last), Modifier.padding(start = 10.dp),
                    color = pal.onSurfaceVariant, fontSize = 12.sp, maxLines = 1)
            }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (pads.size > 1 && !capture) {
                ChoiceRow(host, "pad-picker", stringResource(R.string.hz_pad_device), null,
                    pads.map { it.id to ("${it.name} #${it.id}") }, device.id, onPick = select)
            }
            if (adjusting) {
                ChoiceRow(host, "pad-zone", stringResource(R.string.hz_pad_dead), null,
                    listOf(-1 to stringResource(R.string.hz_pad_inherit, globalZone)) +
                        ControllerPrefs.deadZones.map { it to "$it%" }, draft.deadZone) { draft = draft.copy(deadZone = it) }
                ChoiceRow(host, "pad-speed", stringResource(R.string.hz_pad_speed), null,
                    (70..130 step 10).map { it to "$it%" }, draft.sensitivity) { draft = draft.copy(sensitivity = it) }
                ToggleRow(host, "pad-l", stringResource(R.string.hz_pad_invert_left), null, draft.invertLeft) { draft = draft.copy(invertLeft = it) }
                ToggleRow(host, "pad-r", stringResource(R.string.hz_pad_invert_right), null, draft.invertRight) { draft = draft.copy(invertRight = it) }
                ToggleRow(host, "pad-swap", stringResource(R.string.hz_pad_swap), null, draft.swapButtons) { draft = draft.copy(swapButtons = it) }
                Text(stringResource(R.string.hz_pad_scope), style = MaterialTheme.typography.bodySmall)
            } else {
                if (split) Text(stringResource(R.string.hz_pad_unsupported))
                else BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val small = maxWidth < 428.dp
                    val instruments: @Composable RowScope.() -> Unit = {
                        StickGauge(R.string.hz_pad_left, raw.lx, raw.ly, out.lx, out.ly, zone, small)
                        StickGauge(R.string.hz_pad_right, raw.rx, raw.ry, out.rx, out.ry, zone, small)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = instruments)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TriggerMeter("L2", triggers.left)
                    TriggerMeter("R2", triggers.right)
                }
                val x = reading?.hatX ?: 0f
                val y = reading?.hatY ?: 0f
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        faceKeys.entries.chunked(if (this@BoxWithConstraints.maxWidth < 560.dp) 7 else 14).forEach { keys ->
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                for ((code, name) in keys) {
                                    val on = code in held || when (code) {
                                        KeyEvent.KEYCODE_DPAD_LEFT -> x < -.5f
                                        KeyEvent.KEYCODE_DPAD_RIGHT -> x > .5f
                                        KeyEvent.KEYCODE_DPAD_UP -> y < -.5f
                                        KeyEvent.KEYCODE_DPAD_DOWN -> y > .5f
                                        else -> false
                                    }
                                    Box(Modifier.weight(if (name.length > 3) 1.7f else 1f)
                                        .background(if (on) pal.primary else pal.surfaceVariant, Shape12).height(25.dp),
                                        contentAlignment = Alignment.Center) {
                                        Text(name, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1,
                                            color = if (on) pal.onPrimary else pal.onBackground)
                                    }
                                }
                            }
                        }
                    }
                }
                val label = when {
                    centering -> R.string.hz_pad_still
                    testing -> R.string.hz_pad_test_hint
                    message != 0 -> message
                    else -> R.string.hz_pad_scope
                }
                Text(stringResource(label), fontSize = 12.sp, lineHeight = 16.sp,
                    color = if (message == R.string.hz_pad_bad_center) pal.error else pal.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (capture) {
                PrimaryButton(stringResource(R.string.hz_pad_stop), compact = true, onClick = ::stop)
            } else {
                if (adjusting) {
                    SecondaryButton(stringResource(R.string.hz_pad_back), compact = true) { adjusting = false }
                    SecondaryButton(stringResource(R.string.hz_pad_reset), compact = true) { draft = PadTuning(); adjusting = false; message = 0 }
                } else {
                    PrimaryButton(stringResource(R.string.hz_pad_test), compact = true) { message = 0; last = ""; testing = true }
                    if (!split) {
                        SecondaryButton(stringResource(R.string.hz_pad_center), compact = true) {
                            message = 0
                            unstable = false
                            origin = reading?.normalized
                            centering = true
                        }
                        SecondaryButton(stringResource(R.string.hz_pad_adjust), compact = true) { message = 0; adjusting = true }
                    }
                }
                if (!split && device.descriptor.isNotBlank()) {
                    SecondaryButton(stringResource(R.string.hz_pad_save), compact = true) {
                        PadTuning.save(device.descriptor, draft)
                        adjusting = false
                        message = R.string.hz_pad_saved
                    }
                }
                SecondaryButton(stringResource(R.string.horizon_game_back), compact = true, onClick = close)
            }
        }
    }
}

@Composable
private fun RowScope.TriggerMeter(label: String, value: Float) {
    val pal = LocalPalette.current
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.weight(1f).height(6.dp).background(pal.line2, Shape12)) {
            Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).fillMaxHeight().background(pal.signal, Shape12))
        }
        Text("${(value * 100).roundToInt()}%", fontSize = 12.sp)
    }
}

@Composable
private fun RowScope.StickGauge(label: Int, x: Float, y: Float, ox: Float, oy: Float, zone: Float, small: Boolean) {
    val pal = LocalPalette.current
    val gauge: @Composable () -> Unit = {
        Canvas(Modifier.size(if (small) 68.dp else 90.dp)) {
            val r = size.minDimension / 2 - 5.dp.toPx()
            drawCircle(pal.line2, r, style = Stroke(1.5.dp.toPx()))
            drawCircle(pal.signal.copy(alpha = .22f), r * zone)
            drawLine(pal.line2, center - Offset(r, 0f), center + Offset(r, 0f))
            drawLine(pal.line2, center - Offset(0f, r), center + Offset(0f, r))
            drawCircle(pal.onSurfaceVariant, 5.dp.toPx(), center + Offset(r * x, r * y), style = Stroke(1.dp.toPx()))
            drawCircle(pal.signal, 3.5.dp.toPx(), center + Offset(r * ox, r * oy))
        }
    }
    val values: @Composable () -> Unit = {
        Column {
            Text(stringResource(label), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            fun fmt(a: Float, b: Float) = "%+.2f %+.2f".format(java.util.Locale.ROOT, a, b)
            Text(stringResource(R.string.hz_pad_raw) + " " + fmt(x, y), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = pal.onSurfaceVariant)
            Text(stringResource(R.string.hz_pad_output) + " " + fmt(ox, oy), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = pal.signal)
        }
    }
    val frame = Modifier.weight(1f).background(pal.surfaceVariant.copy(alpha = .45f), Shape12).padding(6.dp)
    if (small) Column(frame, horizontalAlignment = Alignment.CenterHorizontally) { gauge(); values() }
    else Row(frame, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { gauge(); values() }
}
