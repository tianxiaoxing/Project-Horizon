package com.droiddeck.launcher.core

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyCharacterMap
import com.droiddeck.launcher.R
import com.droiddeck.launcher.ui.SettingsIndex
import com.droiddeck.launcher.ui.SettingsSection
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.InputDeviceBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class HandheldTest {
    @Test fun performanceIsHardwareScopedAndIndependentOfHandheldLayout() {
        val ctx = RuntimeEnvironment.getApplication()
        ShadowBuild.setManufacturer("Lenovo")
        ShadowBuild.setModel("TB322FU")
        AppUiPrefs.setHandheldMode(ctx, AppUiPrefs.HANDHELD_Y700)
        assertFalse(AppUiPrefs.y700PerformanceSupported("SM8650"))
        assertFalse(AppUiPrefs.y700Performance(ctx))
        ShadowBuild.setModel("Lenovo TB321FU")
        assertTrue(AppUiPrefs.y700PerformanceSupported("Qualcomm SM8650-AB"))
        assertTrue(AppUiPrefs.y700PerformanceSupported("SM8650"))
        assertTrue(AppUiPrefs.y700PerformanceSupported("unknown"))
        assertFalse(AppUiPrefs.y700PerformanceSupported("SM86500"))
        assertFalse(AppUiPrefs.y700PerformanceSupported("SM8750"))
        AppUiPrefs.setHandheldMode(ctx, AppUiPrefs.HANDHELD_OFF)
        AppUiPrefs.setY700Performance(ctx, false)
        assertFalse(AppUiPrefs.y700Performance(ctx))
        AppUiPrefs.setY700Performance(ctx, true)
        assertEquals(AppUiPrefs.HANDHELD_OFF, AppUiPrefs.handheldMode(ctx))
    }

    @Test fun handheldModeIsSearchableByModelAndBrand() {
        val entry = SettingsIndex.entries.single { it.title == R.string.horizon_handheld_mode }
        assertEquals(SettingsSection.LAUNCHER, entry.section)
        val ctx = RuntimeEnvironment.getApplication()
        for (term in listOf("y700", "TB321FU", "Legion Tab", "拯救者", "奥丁")) {
            assertTrue(term, entry.matches(ctx, term))
        }
        assertFalse(entry.matches(ctx, "TB322FU"))
    }

    @Test fun y700KeyboardAndVirtualInputDoNotCountAsAShell() {
        val ctx = RuntimeEnvironment.getApplication()
        ShadowBuild.setManufacturer("Lenovo")
        ShadowBuild.setModel("TB321FU")
        val input = shadowOf(ctx.getSystemService(InputManager::class.java))
        fun attach(id: Int, name: String, sources: Int) {
            val device = InputDeviceBuilder.newBuilder().setId(id).setName(name)
                .setDescriptor("h01-test-$id").setSources(sources).setExternal(true)
                .setKeyCharacterMap(KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)).build()
            input.addInputDevice(device)
        }
        attach(21, "Keyboard", InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD)
        attach(22, "uinput-virtual", InputDevice.SOURCE_GAMEPAD)
        assertFalse(AppUiPrefs.controllerSearchKeyboard(ctx))
        attach(23, "GP2040-CE", InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK)
        assertTrue(AppUiPrefs.controllerSearchKeyboard(ctx))
        AppUiPrefs.setControllerSearchKeyboard(ctx, false)
        assertFalse(AppUiPrefs.controllerSearchKeyboard(ctx))
    }

    @Test fun onlyLenovoThirdGenerationActivatesTheShellProfile() {
        assertTrue(AppUiPrefs.isY700("LENOVO", "Lenovo", "Lenovo TB321FU", "", ""))
        assertTrue(AppUiPrefs.isY700("other", "Lenovo", "Legion Tab", "TB-321FU", ""))
        assertTrue(AppUiPrefs.isY700("Lenovo", "", "Legion Tab", "", "TB321FU"))
        for (model in listOf("TB320FC", "TB322FU", "TB323FU", "TB324ZC", "TB321FU2", "Y700", "Legion Tab", "SM8650")) {
            assertFalse(model, AppUiPrefs.isY700("Lenovo", "Lenovo", model, "", ""))
        }
        assertFalse(AppUiPrefs.isY700("OPPO", "OPPO", "PMA120", "", "TB321FU"))
    }

    @Test fun y700DockingChangesOnlyTheEffectiveMode() {
        val ctx = RuntimeEnvironment.getApplication()
        ShadowBuild.setManufacturer("Lenovo")
        ShadowBuild.setModel("Lenovo TB321FU")
        val auto = AppUiPrefs.HANDHELD_AUTO
        val shell = AppUiPrefs.HANDHELD_Y700
        val off = AppUiPrefs.HANDHELD_OFF
        AppUiPrefs.setHandheldMode(ctx, auto)
        AppUiPrefs.setScale(ctx, 115)
        AppUiPrefs.setControllerSearchKeyboard(ctx, false)
        assertTrue(AppUiPrefs.y700Profile(auto))
        assertEquals(off, AppUiPrefs.resolveHandheld(auto, false))
        assertEquals(shell, AppUiPrefs.resolveHandheld(auto, true))
        assertEquals(off, AppUiPrefs.resolveHandheld(auto, false))
        assertEquals(auto, AppUiPrefs.handheldMode(ctx))
        assertEquals(115, AppUiPrefs.launcherScaleChoice(ctx))
        assertFalse(AppUiPrefs.controllerSearchKeyboard(ctx))
        assertFalse(AppUiPrefs.y700Profile(off))
        assertEquals(off, AppUiPrefs.resolveHandheld(off, true))
        assertEquals(shell, AppUiPrefs.resolveHandheld(shell, false))
        assertEquals(AppUiPrefs.HANDHELD_SEVEN, AppUiPrefs.resolveHandheld(AppUiPrefs.HANDHELD_SEVEN, true))
    }

    @Test fun y700UsesSixteenByTenAndRespectsPortraitAndDenseWindows() {
        val mode = AppUiPrefs.HANDHELD_Y700
        val ctx = RuntimeEnvironment.getApplication()
        AppUiPrefs.setHandheldMode(ctx, mode)
        assertEquals(mode, AppUiPrefs.handheldMode(ctx))
        assertTrue(AppUiPrefs.handheldEnabled(mode))
        assertEquals(125, AppUiPrefs.handheldScale(mode, 1280, 800))
        assertEquals(115, AppUiPrefs.handheldScale(mode, 1280, 744))
        assertEquals(100, AppUiPrefs.handheldScale(mode, 1024, 640))
        assertEquals(100, AppUiPrefs.handheldScale(mode, 720, 480))
        assertEquals(100, AppUiPrefs.handheldScale(mode, 800, 1280))
        assertEquals(150, AppUiPrefs.handheldScale(mode, 1707, 1067))
    }

    @Test fun odinNamesAndVendorFallbackDoNotMatchUnrelatedPhonesOrThor() {
        for (model in listOf("Odin", "AYN Odin Pro", "Odin Lite", "Odin2", "Odin 2 Max",
                "Odin2_Mini", "ODIN2 Portal Pro", "AYN Odin 3 Ultra")) {
            assertTrue(model, AppUiPrefs.isOdin("unknown", "", model, "", ""))
        }
        assertTrue(AppUiPrefs.isOdin("AYN", "", "unknown", "odin_2", ""))
        assertFalse(AppUiPrefs.isOdin("AYN", "AYN", "Thor", "thor", "thor"))
        assertFalse(AppUiPrefs.isOdin("Xiaomi", "Xiaomi", "MIX 4", "odin", "odin"))
        assertFalse(AppUiPrefs.isOdin("OPPO", "OPPO", "PMA120", "PMA120", "PMA120"))
    }

    @Test fun handheldScalingDoesNotOverrideAManualChoiceOrShrinkPhoneControls() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(100, AppUiPrefs.handheldScale(AppUiPrefs.HANDHELD_SIX, 792, 360))
        assertEquals(100, AppUiPrefs.handheldScale(AppUiPrefs.HANDHELD_FIVE, 800, 360))
        assertEquals(150, AppUiPrefs.handheldScale(AppUiPrefs.HANDHELD_FIVE, 960, 540))
        assertEquals(100, AppUiPrefs.handheldScale(AppUiPrefs.HANDHELD_OFF, 960, 540))
        assertEquals(100, AppUiPrefs.handheldScale(AppUiPrefs.HANDHELD_SIX, 540, 960))
        assertEquals(125, AppUiPrefs.handheldScale(AppUiPrefs.HANDHELD_SIX, 960, 540))
        assertEquals(115, AppUiPrefs.handheldScale(AppUiPrefs.HANDHELD_SEVEN, 960, 540))
        AppUiPrefs.setScale(context, 100)
        AppUiPrefs.setHandheldMode(context, AppUiPrefs.HANDHELD_SEVEN)
        assertEquals(100, AppUiPrefs.launcherScaleChoice(context))
        AppUiPrefs.setScale(context, AppUiPrefs.SCALE_AUTO)
        assertEquals(AppUiPrefs.SCALE_AUTO, AppUiPrefs.launcherScaleChoice(context))
    }

    @Test fun miniAndPortalUseTheirOwnSizesWithoutRenumberingSavedModes() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals(AppUiPrefs.HANDHELD_FIVE, AppUiPrefs.odinSize("AYN Odin2 Mini Pro"))
        assertEquals(AppUiPrefs.HANDHELD_SEVEN, AppUiPrefs.odinSize("AYN", "odin2_portal"))
        assertEquals(AppUiPrefs.HANDHELD_SIX, AppUiPrefs.odinSize("Odin 2 Pro"))
        AppUiPrefs.setHandheldMode(context, AppUiPrefs.HANDHELD_FIVE)
        assertTrue(AppUiPrefs.handheldEnabled(AppUiPrefs.handheldMode(context)))
        assertFalse(AppUiPrefs.handheldEnabled(2))
        assertEquals(AppUiPrefs.HANDHELD_SEVEN, 3)
    }

    @Test fun manualModePersistsAndDoesNotOverwriteKeyboardPreference() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(AppUiPrefs.HANDHELD_AUTO, AppUiPrefs.handheldMode(context))
        AppUiPrefs.setHandheldMode(context, AppUiPrefs.HANDHELD_SIX)
        assertTrue(AppUiPrefs.controllerSearchKeyboard(context))
        AppUiPrefs.setControllerSearchKeyboard(context, false)
        AppUiPrefs.setHandheldMode(context, AppUiPrefs.HANDHELD_OFF)
        assertFalse(AppUiPrefs.handheldEnabled(AppUiPrefs.handheldMode(context)))
        AppUiPrefs.setHandheldMode(context, AppUiPrefs.HANDHELD_SIX)
        assertFalse(AppUiPrefs.controllerSearchKeyboard(context))
    }
}
