package com.droiddeck.launcher.input

import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import java.time.Duration
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.robolectric.shadows.InputDeviceBuilder
import org.robolectric.shadows.ShadowKeyEvent
import org.robolectric.shadows.ShadowMotionEvent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, instrumentedPackages = ["com.droiddeck.launcher.input.FakeInputWriter"],
    shadows = [PadBridgeRoutingTest.RegisteredKeyEvent::class, PadBridgeRoutingTest.RegisteredMotionEvent::class,
        JoyConPadTest.RecordingWriter::class])
class PadBridgeRoutingTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun aCompositeKeyboardDoesNotCountAsAConnectedPad() {
        val keyboard = device(COMPOSITE, InputDevice.KEYBOARD_TYPE_ALPHABETIC)
        assertFalse(PadBridge.isFromController(keyboard))
        assertFalse(PadBridge.anyControllerConnected())
        assertFalse(PadBridge.isFromController(device(InputDevice.SOURCE_KEYBOARD, InputDevice.KEYBOARD_TYPE_ALPHABETIC)))
    }

    @Test fun mouseAxesDoNotMakeACompositeKeyboardAJoystick() {
        val keyboard = device(COMPOSITE, InputDevice.KEYBOARD_TYPE_ALPHABETIC, rangeSource = InputDevice.SOURCE_MOUSE)
        assertFalse(PadBridge.isFromController(keyboard))
        assertFalse(PadBridge.anyControllerConnected())
    }

    @Test fun gamepadsKeepTheirKeyboardCapabilities() {
        for (type in listOf(InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC, InputDevice.KEYBOARD_TYPE_ALPHABETIC)) {
            assertTrue(PadBridge.isFromController(device(InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_KEYBOARD, type)))
        }
        assertTrue(PadBridge.anyControllerConnected())
    }

    @Test fun aJoystickWithoutKeyboardCapabilitiesRemainsAController() {
        assertTrue(PadBridge.isFromController(device(InputDevice.SOURCE_JOYSTICK, InputDevice.KEYBOARD_TYPE_NONE)))
        assertTrue(PadBridge.isFromController(device(COMPOSITE, InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC)))
    }

    @Test fun joystickRangesDistinguishAHybridFromIncidentalSourceBits() {
        for (axis in listOf(MotionEvent.AXIS_X, MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)) {
            val hybrid = device(COMPOSITE, InputDevice.KEYBOARD_TYPE_ALPHABETIC,
                rangeSource = InputDevice.SOURCE_JOYSTICK, axis = axis)
            assertTrue(PadBridge.isFromController(hybrid))
        }
    }

    @Test fun physicalControllerButtonsDistinguishAHybridWithoutAxes() {
        val hybrid = device(COMPOSITE, InputDevice.KEYBOARD_TYPE_ALPHABETIC,
            keys = intArrayOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_BUTTON_A))
        assertTrue(hybrid.hasKeys(KeyEvent.KEYCODE_BUTTON_A)[0])
        assertTrue(PadBridge.isFromController(hybrid))
    }

    @Test fun absentAndVirtualDevicesDoNotCountAsControllers() {
        assertFalse(PadBridge.isFromController(null))
        val virtual = device(InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK,
            InputDevice.KEYBOARD_TYPE_NONE, id = -1)
        assertTrue(virtual.isVirtual)
        assertFalse(PadBridge.isFromController(virtual))
        for (uinputName in listOf("uinput-xiaomi", "uinput-fpc", "uinput_nav")) {
            val phantom = device(
                InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK,
                InputDevice.KEYBOARD_TYPE_NONE,
                name = uinputName,
            )
            assertFalse(phantom.isVirtual)
            assertFalse(PadBridge.isFromController(phantom))
            assertFalse(PadBridge.isControllerKeyEvent(key(phantom, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_DOWN)))
        }
        assertFalse(PadBridge.anyControllerConnected())
    }

    @Test fun homeShortcutsIgnoreHomeFromSystemKeys() {
        val gpio = device(InputDevice.SOURCE_KEYBOARD, InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC, name = "gpio-keys")
        val pad = device(InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_KEYBOARD, InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC)
        assertFalse(PadBridge.isControllerKeyEvent(key(gpio, KeyEvent.KEYCODE_HOME, KeyEvent.ACTION_DOWN)))
        assertTrue(PadBridge.isControllerKeyEvent(key(pad, KeyEvent.KEYCODE_HOME, KeyEvent.ACTION_DOWN)))
        val owner = Any()
        HomeButtonShortcuts.attach(owner, { true }, { fail("system Home must not press Guide") }, {})
        try {
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                assertFalse(HomeButtonShortcuts.onKeyEvent(RuntimeEnvironment.getApplication(), key(gpio, KeyEvent.KEYCODE_HOME, action)))
            }
        } finally { HomeButtonShortcuts.detach(owner) }
    }

    @Test fun keyAndMotionOwnershipDoesNotFollowEverySourceOnTheDevice() {
        val keyboard = device(InputDevice.SOURCE_KEYBOARD, InputDevice.KEYBOARD_TYPE_ALPHABETIC)
        val composite = device(COMPOSITE, InputDevice.KEYBOARD_TYPE_ALPHABETIC)
        val hybrid = device(COMPOSITE, InputDevice.KEYBOARD_TYPE_ALPHABETIC, rangeSource = InputDevice.SOURCE_JOYSTICK)
        val gamepad = device(COMPOSITE or InputDevice.SOURCE_GAMEPAD, InputDevice.KEYBOARD_TYPE_ALPHABETIC)
        val joystick = device(InputDevice.SOURCE_JOYSTICK, InputDevice.KEYBOARD_TYPE_NONE)
        val virtual = device(InputDevice.SOURCE_GAMEPAD, InputDevice.KEYBOARD_TYPE_NONE, id = -1)
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            for (device in listOf(keyboard, composite, hybrid, gamepad, joystick)) {
                assertFalse(PadBridge.isControllerKeyEvent(key(device, KeyEvent.KEYCODE_A, action)))
                assertFalse(PadBridge.isControllerKeyEvent(key(device, KeyEvent.KEYCODE_A, action, InputDevice.SOURCE_GAMEPAD)))
                assertFalse(PadBridge.isControllerKeyEvent(key(device, KeyEvent.KEYCODE_VOLUME_UP, action)))
            }
            for (code in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_HOME)) {
                for (device in listOf(keyboard, composite, hybrid)) {
                    assertFalse(PadBridge.isControllerKeyEvent(key(device, code, action)))
                    assertFalse(PadBridge.isControllerKeyEvent(key(device, code, action, InputDevice.SOURCE_DPAD)))
                }
                assertTrue(PadBridge.isControllerKeyEvent(key(gamepad, code, action)))
                assertTrue(PadBridge.isControllerKeyEvent(key(joystick, code, action)))
                assertTrue(PadBridge.isControllerKeyEvent(key(hybrid, code, action, InputDevice.SOURCE_JOYSTICK)))
            }
            for (code in listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
                KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_MODE)) {
                assertFalse(PadBridge.isControllerKeyEvent(key(keyboard, code, action)))
                assertFalse(PadBridge.isControllerKeyEvent(key(virtual, code, action)))
                for (device in listOf(composite, hybrid, gamepad, joystick)) {
                    assertTrue(PadBridge.isControllerKeyEvent(key(device, code, action)))
                }
            }
        }
        assertNull(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A, 0, 0, 999, 0).device)
        assertFalse(PadBridge.isControllerKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A, 0, 0, 999, 0)))
        for (device in listOf(keyboard, composite, hybrid, gamepad, joystick, virtual)) {
            val motion = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, 1,
                arrayOf(MotionEvent.PointerProperties().apply { id = 0 }),
                arrayOf(MotionEvent.PointerCoords().apply { setAxisValue(MotionEvent.AXIS_X, 0.75f) }),
                0, 0, 1f, 1f, device.id, 0, InputDevice.SOURCE_JOYSTICK, 0)
            try {
                assertSame(device, motion.device)
                assertEquals(device in listOf(composite, hybrid, gamepad, joystick), PadBridge.isControllerMotionEvent(motion))
                motion.source = InputDevice.SOURCE_MOUSE
                assertFalse(PadBridge.isControllerMotionEvent(motion))
            } finally { motion.recycle() }
        }
    }

    @Test fun onlyAxesTheDeviceReportsReplaceKeyDrivenTriggersAndDpad() {
        val js = InputDevice.SOURCE_JOYSTICK
        val sticksOnly = device(js or InputDevice.SOURCE_GAMEPAD, InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC, rangeSource = js, axis = MotionEvent.AXIS_X)
        val withTrigger = device(js or InputDevice.SOURCE_GAMEPAD, InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC, rangeSource = js, axis = MotionEvent.AXIS_LTRIGGER)
        val withHat = device(js or InputDevice.SOURCE_GAMEPAD, InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC, rangeSource = js, axis = MotionEvent.AXIS_HAT_Y)
        val triggers = intArrayOf(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS)
        val hat = intArrayOf(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y)
        assertFalse(PadBridge.hasAxis(sticksOnly, js, *triggers))
        assertFalse(PadBridge.hasAxis(sticksOnly, js, *hat))
        assertTrue(PadBridge.hasAxis(withTrigger, js, *triggers))
        assertFalse(PadBridge.hasAxis(withTrigger, js, *hat))
        assertTrue(PadBridge.hasAxis(withHat, js, *hat))
        assertFalse(PadBridge.hasAxis(null, js, *hat))
    }

    @Test fun launcherLeavesStandardControllerMotionOnTheOriginalPath() {
        val generic = device(InputDevice.SOURCE_JOYSTICK, InputDevice.KEYBOARD_TYPE_NONE)
        val switchPro = switchPro()
        val keys = mutableListOf<KeyEvent>()
        val navigation = LauncherStickNavigation(Handler(Looper.getMainLooper())) { keys.add(it) }
        assertFalse(stickMove(navigation, generic, 0.5f, x = -0.5f))
        assertFalse(stickMove(navigation, switchPro, 0f))
        assertFalse(stickMove(navigation, switchPro, .5f, x = -.5f))
        assertFalse(stickMove(navigation, switchPro, -0.9f))
        assertTrue(keys.isEmpty())
    }

    @Test fun launcherCorrectsHalfRangeSwitchProStickInBothDirections() {
        val stick = switchPro()
        val keys = mutableListOf<KeyEvent>()
        val navigation = LauncherStickNavigation(Handler(Looper.getMainLooper())) { keys.add(it) }

        assertTrue(stickMove(navigation, stick, 0.50f, x = -0.50f, rightOffset = true))
        assertTrue(stickMove(navigation, stick, 0.65f, x = -0.50f))
        assertTrue(keys.isEmpty())
        assertTrue(stickMove(navigation, stick, 0.99f, x = -0.50f))
        assertTrue(stickMove(navigation, stick, 0.65f, x = -0.50f))
        assertTrue(stickMove(navigation, stick, 0f, x = -0.50f))
        assertEquals(listOf(
            KeyEvent.ACTION_DOWN to KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.ACTION_UP to KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.ACTION_DOWN to KeyEvent.KEYCODE_DPAD_UP,
        ), keys.map { it.action to it.keyCode })

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getKeyRepeatTimeout().toLong()))
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, keys.last().keyCode)
        assertTrue(keys.last().repeatCount > 0)
        assertTrue(stickMove(navigation, stick, 0.50f, x = -0.50f))
        assertEquals(KeyEvent.ACTION_UP, keys.last().action)
        val events = keys.size
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(events, keys.size)
    }

    @Test fun launcherHatReleaseDoesNotGenerateAnExtraDirectionOnSwitchPro() {
        val stick = switchPro()
        val keys = mutableListOf<KeyEvent>()
        val navigation = LauncherStickNavigation(Handler(Looper.getMainLooper())) { keys.add(it) }
        assertTrue(stickMove(navigation, stick, 0.50f, x = -0.50f, hatY = -1f, rightOffset = true))
        assertTrue(stickMove(navigation, stick, 0.50f, x = -0.50f))
        assertTrue(stickMove(navigation, stick, 0.50f, x = -0.50f, hatY = 1f))
        navigation.removeDevice(stick.id)
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN), keys.map { it.keyCode })
        assertEquals(KeyEvent.ACTION_UP, keys.last().action)
        assertTrue(keys.last().isCanceled)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(4, keys.size)
        assertFalse(stickMove(navigation, stick, -0.9f))
    }

    @Test fun launcherWaitsForBothOffsetSticksBeforeOverridingTheOriginalPath() {
        val keys = mutableListOf<KeyEvent>()
        val navigation = LauncherStickNavigation(Handler(Looper.getMainLooper())) { keys.add(it) }
        val stick = switchPro()
        assertFalse(stickMove(navigation, stick, 0f, x = -0.43f, rightOffset = true))
        assertTrue(stickMove(navigation, stick, 0.5f, x = -0.5f, rightOffset = true))
        assertTrue(stickMove(navigation, stick, 0f, x = -0.43f, rightOffset = true))
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, keys.single().keyCode)
        navigation.cancel()
    }

    @Test fun sessionCentersBothOffsetSticksAndReconnectLeavesNormalInputUnchanged() {
        for (rightAxes in listOf(MotionEvent.AXIS_Z to MotionEvent.AXIS_RZ, MotionEvent.AXIS_RX to MotionEvent.AXIS_RY)) {
            val bridge = PadBridge(temporaryFolder.newFolder())
            val controller = switchPro(rightAxes = rightAxes)
            val state = ReflectionHelpers.getField<PadState>(bridge, "state")
            fun report(device: InputDevice, lx: Float, ly: Float, rx: Float, ry: Float) {
                val event = stickReport(device, lx, ly, rightAxes = rightAxes, rx = rx, ry = ry)
                try { assertTrue(bridge.onMotionEvent(event)) } finally { event.recycle() }
            }
            try {
                report(controller, -.497f, .497f, -.5f, .5f)
                assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f),
                    floatArrayOf(state.leftX, state.leftY, state.rightX, state.rightY), .001f)
                report(controller, 0f, 1f, -1f, 0f)
                assertArrayEquals(floatArrayOf(1f, 1f, -1f, -1f),
                    floatArrayOf(state.leftX, state.leftY, state.rightX, state.rightY), .001f)
                report(controller, -.5f, .5f, -.5f, .5f)
                assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f),
                    floatArrayOf(state.leftX, state.leftY, state.rightX, state.rightY), .001f)

                bridge.onDeviceRemoved(controller.id)
                report(controller, -.5f, .5f, 0f, 0f)
                assertArrayEquals(floatArrayOf(-.5f, .5f, 0f, 0f),
                    floatArrayOf(state.leftX, state.leftY, state.rightX, state.rightY), .001f)
            } finally {
                bridge.stop()
            }
        }
    }

    @Test fun customCenterAfterSwitchCorrectionMatchesPreviewNavigationAndPc() {
        PadTuning.init(RuntimeEnvironment.getApplication())
        val pad = switchPro()
        val bridge = PadBridge(temporaryFolder.newFolder())
        val reader = PadReader()
        val keys = mutableListOf<KeyEvent>()
        val navigation = LauncherStickNavigation(Handler(Looper.getMainLooper())) { keys.add(it) }
        val state = ReflectionHelpers.getField<PadState>(bridge, "state")
        fun sample(x: Float, y: Float): Sticks {
            val event = stickReport(pad, x, y, rx = -.5f, ry = .5f)
            try {
                val reading = reader.read(event, pad)
                assertTrue(bridge.onMotionEvent(event))
                assertTrue(navigation.handle(event))
                val menu = PadTuning.sessionSticks(event, pad)
                assertEquals(state.leftX, menu.lx, .001f)
                assertEquals(state.leftY, menu.ly, .001f)
                return reading.normalized
            } finally { event.recycle() }
        }
        try {
            assertEquals(Sticks(), sample(-.5f, .5f))
            val config = PadTuning(Sticks(.16f, -.12f), deadZone = 8, invertLeft = true, swapButtons = true)
            PadTuning.save(pad.descriptor, config)
            val rest = sample(-.42f, .44f)
            assertEquals(Sticks(), config.corrected(rest).withDeadZone(.08f))
            assertEquals(0f, state.leftX, .001f)
            assertEquals(0f, state.leftY, .001f)
            assertTrue(keys.isEmpty())
            sample(-.41f, .45f)
            assertTrue(keys.isEmpty())
            sample(-.42f, 1f)
            assertEquals(-1f, state.leftY, .001f)
            assertEquals(KeyEvent.KEYCODE_DPAD_UP, keys.last().keyCode)
            sample(-.42f, .44f)
            assertEquals(KeyEvent.ACTION_UP, keys.last().action)
            assertEquals(config, PadTuning.load(pad.descriptor))
            assertEquals(PadTuning(), PadTuning.forDevice(switchPro()))
            PadTuning.save(pad.descriptor, PadTuning())
            assertEquals(PadTuning(), PadTuning.forDevice(pad))
        } finally { navigation.cancel(); bridge.stop() }
    }

    @Test fun sessionSticksIgnoreCustomSettingsForSplitControllers() {
        PadTuning.init(RuntimeEnvironment.getApplication())
        val half = device(InputDevice.SOURCE_JOYSTICK, InputDevice.KEYBOARD_TYPE_NONE,
            vendor = 0x057e, product = 0x2006)
        PadTuning.save(half.descriptor, PadTuning(invertLeft = true))
        val event = stickReport(half, 0f, .8f, rx = 0f, ry = 0f)
        try {
            assertEquals(.8f, PadTuning.sessionSticks(event, half).ly, .001f)
        } finally {
            event.recycle()
            PadTuning.save(half.descriptor, PadTuning())
        }
    }

    private fun switchPro(id: Int = nextId++, rightAxes: Pair<Int, Int> = MotionEvent.AXIS_Z to MotionEvent.AXIS_RZ) =
        device(InputDevice.SOURCE_JOYSTICK, InputDevice.KEYBOARD_TYPE_NONE, id = id, vendor = 0x057e, product = 0x2009,
            rangeSource = InputDevice.SOURCE_JOYSTICK,
            axes = intArrayOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, rightAxes.first, rightAxes.second))

    private fun stickMove(
        navigation: LauncherStickNavigation, device: InputDevice, y: Float, x: Float = 0f, hatY: Float = 0f, rightOffset: Boolean = false,
    ): Boolean {
        val event = stickReport(device, x, y, hatY, rx = if (rightOffset) -.5f else 0f, ry = if (rightOffset) .5f else 0f)
        return try { navigation.handle(event) } finally { event.recycle() }
    }

    private fun stickReport(
        device: InputDevice, x: Float, y: Float, hatY: Float = 0f,
        rightAxes: Pair<Int, Int> = MotionEvent.AXIS_Z to MotionEvent.AXIS_RZ, rx: Float, ry: Float,
    ): MotionEvent =
        MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, 1,
            arrayOf(MotionEvent.PointerProperties().apply { id = 0 }),
            arrayOf(MotionEvent.PointerCoords().apply {
                setAxisValue(MotionEvent.AXIS_X, x)
                setAxisValue(MotionEvent.AXIS_Y, y)
                setAxisValue(MotionEvent.AXIS_HAT_Y, hatY)
                setAxisValue(rightAxes.first, rx)
                setAxisValue(rightAxes.second, ry)
            }),
            0, 0, 1f, 1f, device.id, 0, InputDevice.SOURCE_JOYSTICK, 0)

    private fun key(device: InputDevice, code: Int, action: Int, source: Int = InputDevice.SOURCE_KEYBOARD): KeyEvent {
        val event = KeyEvent(0L, 0L, action, code, 0, 0, device.id, 0, 0, source)
        assertSame(device, event.device)
        return event
    }

    private var nextId = 10

    private fun device(sources: Int, type: Int, keys: IntArray = intArrayOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_DPAD_UP),
        rangeSource: Int? = null, axis: Int = MotionEvent.AXIS_X, id: Int = nextId++, name: String = "routing fixture $id",
        vendor: Int = 0, product: Int = 0, axes: IntArray = intArrayOf(axis)): InputDevice {
        val builder = InputDeviceBuilder.newBuilder().setId(id).setName(name)
            .setDescriptor("routing-$id").setExternal(true).setSources(sources).setKeyboardType(type)
            .setVendorId(vendor).setProductId(product)
            .setKeyCharacterMap(KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD))
        if (rangeSource != null) for (reportedAxis in axes) builder.addMotionRange(reportedAxis, rangeSource, -1f, 1f, 0f, 0f, 0f)
        val device = builder.build()
        val manager = RuntimeEnvironment.getApplication().getSystemService(InputManager::class.java)
        shadowOf(manager).addInputDevice(device)
        shadowOf(manager).addInputDeviceKeys(id, keys)
        assertSame(device, InputDevice.getDevice(id))
        assertEquals(sources, device.sources)
        assertEquals(type, device.keyboardType)
        return device
    }

    private companion object { const val COMPOSITE = 0x1002313 }

    @Implements(KeyEvent::class)
    class RegisteredKeyEvent : ShadowKeyEvent() {
        @RealObject private lateinit var event: KeyEvent
        @Implementation override fun getDevice(): InputDevice? {
            if (lookupsLeft == 0) return null
            if (lookupsLeft > 0) lookupsLeft--
            return Shadow.directlyOn(event as InputEvent, InputEvent::class.java, "getDevice")
        }

        companion object { @JvmField var lookupsLeft = -1 }
    }

    @Implements(MotionEvent::class)
    class RegisteredMotionEvent : ShadowMotionEvent() {
        @RealObject private lateinit var event: MotionEvent
        @Implementation override fun getDevice(): InputDevice? {
            if (lookupsLeft == 0) return null
            if (lookupsLeft > 0) lookupsLeft--
            return Shadow.directlyOn(event as InputEvent, InputEvent::class.java, "getDevice")
        }

        companion object { @JvmField var lookupsLeft = -1 }
    }
}
