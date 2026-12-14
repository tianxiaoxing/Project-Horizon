package com.droiddeck.launcher.core

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class HandheldTest {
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
