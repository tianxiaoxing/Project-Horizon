package com.droiddeck.launcher.ui

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.InputDevice
import android.hardware.input.InputManager
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.robolectric.shadows.InputDeviceBuilder
import org.robolectric.shadows.ShadowDialog
import org.robolectric.annotation.GraphicsMode
import com.droiddeck.launcher.input.PadBridgeRoutingTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import com.droiddeck.launcher.input.PadTuning
import com.droiddeck.launcher.input.Sticks
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.projecthorizon.library.Game
import org.projecthorizon.library.GamePlatform
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeExperienceTest {
    @get:Rule val compose = createRobolectricComposeRule()

    @Test fun firstLibraryRecentAndFavoritesAreSeparate() {
        val games = (0..14).map { Game("$it", GamePlatform.ANDROID, null, "Game $it", favorite = it == 3) }
        val played = games + games[0].copy(id = "last", lastPlayed = 235) + games[1].copy(id = "older", lastPlayed = 8)
        assertEquals(12, homeQueue(games, { false }, false).size)
        assertEquals(listOf("last", "older"), homeQueue(played, { false }, false).map { it.id })
        assertEquals(listOf(games[3]), homeQueue(played, { it.favorite == true }, true))
        assertTrue(homeQueue(games, { false }, true).isEmpty())
    }

    @Test fun wakeDoesNotOpenTheFocusedGame() {
        val idle = HomeIdle()
        val main = shadowOf(Looper.getMainLooper())
        idle.enable(true)
        main.idleFor(Duration.ofSeconds(29))
        assertFalse(idle.hidden)
        main.idleFor(Duration.ofSeconds(1))
        assertTrue(idle.hidden)
        val confirm = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A)
        assertTrue(idle.key(confirm))
        assertTrue(idle.key(KeyEvent.changeAction(confirm, KeyEvent.ACTION_UP)))
        assertFalse(idle.hidden)
        assertFalse(idle.key(confirm))
        main.idleFor(Duration.ofSeconds(30))
        val touch = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 20f, 20f, 0)
        assertTrue(idle.touch(touch))
        touch.action = MotionEvent.ACTION_UP
        assertTrue(idle.touch(touch))
        touch.recycle()
        idle.enable(false)
        main.idleFor(Duration.ofSeconds(31))
        assertFalse(idle.hidden)
    }

    @Test fun preferenceChangesSurviveReopen() {
        val ctx = RuntimeEnvironment.getApplication()
        val style = HomePresentation(ctx)
        assertTrue(style.immersive)
        assertEquals(0, style.volume)
        style.layout(false)
        style.hide(false)
        style.backdrop(2)
        val next = HomePresentation(ctx)
        assertFalse(next.immersive)
        assertFalse(next.idle)
        assertEquals(2, next.art)
    }

    @Test fun profilePreservesEndpointsAndOnlySwapsFaceButtons() {
        val p = PadTuning(center = Sticks(.17f, -.08f, -.11f, .06f), invertRight = true, swapButtons = true)
        assertTrue(p.corrected(p.center).near(Sticks(), .0001f))
        assertEquals(-1f, p.leftX(-1f), .0001f)
        assertEquals(1f, p.leftX(1f), .0001f)
        assertEquals(-1f, p.rightY(1f), .0001f)
        assertEquals(KeyEvent.KEYCODE_BUTTON_B, p.mapButton(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(KeyEvent.KEYCODE_BUTTON_X, p.mapButton(KeyEvent.KEYCODE_BUTTON_Y))
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, p.mapButton(KeyEvent.KEYCODE_DPAD_UP))
        assertFalse(PadTuning().adjustsNavigation)
    }

    @Test fun controllerScreenWaitsForRealDevice() {
        compose.setContent { DroidDeckTheme { ControllerLab {} } }
        compose.onNodeWithTag("pad-lab-empty").assertIsDisplayed()
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w800dp-h360dp-land-320dpi",
        shadows = [PadBridgeRoutingTest.RegisteredMotionEvent::class, PadBridgeRoutingTest.RegisteredKeyEvent::class])
    fun controllerTestDisplaysRealEventsAndSavesOnlyOnRequest() {
        val ctx = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(ctx.getSystemService(InputManager::class.java))
        val device = InputDeviceBuilder.newBuilder().setId(27).setName("Horizon Test Pad")
            .setSources(InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK).setDescriptor("lab-27")
            .setExternal(true).setKeyCharacterMap(android.view.KeyCharacterMap.load(-1)).build()
        shadowOf(manager).addInputDevice(device)
        PadTuning.init(ctx)
        compose.mainClock.autoAdvance = false
        compose.setContent { DroidDeckTheme { ControllerLab {} } }
        fun advance() = compose.mainClock.advanceTimeBy(350)
        advance()
        compose.onNodeWithText("校准中心").performClick()
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithText(ctx.getString(com.droiddeck.launcher.R.string.hz_pad_no_sample)).assertIsDisplayed()
        compose.onNodeWithText("开始检测").performClick()
        advance()
        compose.onNodeWithText("检测中").assertIsDisplayed()
        compose.onNodeWithText("待检测").assertDoesNotExist()
        val window = requireNotNull(ShadowDialog.getLatestDialog().window)
        fun stick(x: Float, y: Float) {
            val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, 1,
                arrayOf(MotionEvent.PointerProperties().apply { id = 0 }),
                arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y }),
                0, 0, 1f, 1f, device.id, 0, InputDevice.SOURCE_JOYSTICK, 0)
            compose.runOnIdle { assertTrue(window.callback.dispatchGenericMotionEvent(event)) }
            event.recycle()
            advance()
        }
        fun key(code: Int, action: Int) {
            val key = KeyEvent(0, 0, action, code, 0, 0, device.id, 0, 0, InputDevice.SOURCE_GAMEPAD)
            compose.runOnIdle { assertTrue(window.callback.dispatchKeyEvent(key)) }
            advance()
        }
        stick(.75f, -.62f)
        compose.onNodeWithText("检测中").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN)
        compose.onNodeWithText("检测中").assertIsDisplayed()
        compose.onNodeWithText("上次按键 X").assertIsDisplayed()
        compose.runOnIdle {
            val view = window.decorView
            val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bmp))
            val file = java.io.File("build/reports/handheld/pad-lab.png")
            file.parentFile?.mkdirs()
            file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        key(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP)
        stick(.15f, -.08f)
        key(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.ACTION_DOWN)
        key(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.ACTION_UP)
        compose.onNodeWithText("已连接").assertIsDisplayed()
        compose.onNodeWithText("校准中心").performClick()
        advance()
        compose.onNodeWithText("校准中").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithText("已记录中心点，保存后生效。").assertIsDisplayed()
        assertEquals(PadTuning(), PadTuning.forDevice(device))
        compose.onNodeWithText("保存").performClick()
        advance()
        assertEquals(.15f, PadTuning.forDevice(device).center.lx, .001f)
        compose.onNodeWithText("校准中心").performClick()
        advance()
        stick(.23f, .05f)
        stick(.04f, .03f)
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithText(ctx.getString(com.droiddeck.launcher.R.string.hz_pad_bad_center)).assertIsDisplayed()
        compose.onNodeWithText("保存").performClick()
        advance()
        assertEquals(.15f, PadTuning.forDevice(device).center.lx, .001f)
        compose.onNodeWithText("校准设置").performClick()
        advance()
        compose.onNodeWithText("恢复默认").performClick()
        advance()
        compose.onNodeWithText("保存").performClick()
        advance()
        assertEquals(PadTuning(), PadTuning.forDevice(device))
    }
}
