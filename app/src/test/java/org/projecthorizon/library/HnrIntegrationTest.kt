package org.projecthorizon.library

import android.net.Uri
import android.provider.DocumentsContract
import com.droiddeck.launcher.update.HorizonComponents
import com.droiddeck.launcher.core.AppUiPrefs
import org.hnr.experimental.HnrPlatform
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HnrIntegrationTest {
    private val id = "0100000000000010"
    private val authority = "com.android.externalstorage.documents"
    private val doc = "primary:Games/example.xci"
    private val uri = DocumentsContract.buildDocumentUri(authority, doc)

    @Test fun threeRuntimesShareOneCardAndOriginalIsProtectedAcrossTreeAliases() {
        val direct = HnrRuntime.game(uri, "Example [$id].XCI")
        val hnr = direct.entries.single()
        val nx = LaunchEntry(GameRuntime.EMBEDDED_SWITCH, "/ports/example")
        val peanut = LaunchEntry(GameRuntime.PEANUTS_NATIVE, id)
        val merged = GameCore.reconcile(listOf(direct), listOf(nx, peanut).map {
            GameCore.discovered(GamePlatform.SWITCH, id, "Example", it)
        }).single()
        assertEquals(hnr, switchEntry(merged.entries, null, SwitchPreference.HNR))
        assertEquals(nx, switchEntry(merged.entries, null, SwitchPreference.NX2ARM))
        assertEquals(peanut, switchEntry(merged.entries, peanut.id, SwitchPreference.HNR))
        assertNull(switchEntry(merged.entries, null, SwitchPreference.ASK))
        val tree = DocumentsContract.buildTreeDocumentUri(authority, "primary:Games")
        assertTrue(HnrRuntime.uses(merged, DocumentsContract.buildDocumentUriUsingTree(tree, doc)))
        assertFalse(HnrRuntime.uses(merged.without(hnr), uri))
        assertThrows(IllegalArgumentException::class.java) { HnrRuntime.game(uri, "unrelated.zip") }
    }

    @Test fun stagedPlayerUsesPrivateRetailProcessAndOriginalDocument() {
        assumeTrue(HnrPlatform.available)
        val ctx = RuntimeEnvironment.getApplication()
        val entry = HnrRuntime.game(uri, "Example.xci").entries.single()
        val intent = HnrRuntime.intent(ctx, "Example", entry)
        assertEquals(uri, intent.data)
        assertEquals("XCI", intent.getStringExtra("format"))
        assertEquals(3, intent.getIntExtra("graphics", -1))
        val info = ctx.packageManager.getActivityInfo(requireNotNull(intent.component), 0)
        assertFalse(info.exported)
        assertTrue(info.processName.endsWith(":retail"))
        assertTrue(android.app.Activity::class.java.isAssignableFrom(Class.forName(info.name, false, ctx.classLoader)))
        ctx.assets.open("phone-arm64-v8a.zip").use { assertEquals(80, it.read()) }
    }

    @Test fun embeddedPlayerReceivesTheY700ChoiceEvenIfThePadArrivesMidGame() {
        assumeTrue(HnrPlatform.available)
        val ctx = RuntimeEnvironment.getApplication()
        val entry = HnrRuntime.game(uri, "Example.xci").entries.single()
        fun enabled() = HnrRuntime.intent(ctx, "Example", entry).getBooleanExtra("y700Handheld", false)
        org.robolectric.shadows.ShadowBuild.setManufacturer("Lenovo")
        org.robolectric.shadows.ShadowBuild.setModel("TB321FU")
        assertTrue(enabled())
        AppUiPrefs.setHandheldMode(ctx, AppUiPrefs.HANDHELD_OFF)
        assertFalse(enabled())
        org.robolectric.shadows.ShadowBuild.setModel("TB322FU")
        AppUiPrefs.setHandheldMode(ctx, AppUiPrefs.HANDHELD_AUTO)
        assertFalse(enabled())
        AppUiPrefs.setHandheldMode(ctx, AppUiPrefs.HANDHELD_Y700)
        assertTrue(enabled())
    }

    @Test fun embeddedPlayerReceivesHardwarePerformanceSeparatelyFromLayout() {
        assumeTrue(HnrPlatform.available)
        val ctx = RuntimeEnvironment.getApplication()
        val entry = HnrRuntime.game(uri, "Example.xci").entries.single()
        fun flag() = HnrRuntime.intent(ctx, "Example", entry).getBooleanExtra("y700Performance", false)
        org.robolectric.shadows.ShadowBuild.setManufacturer("Lenovo")
        org.robolectric.shadows.ShadowBuild.setModel("TB321FU")
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "SOC_MODEL", "SM8650")
        AppUiPrefs.setHandheldMode(ctx, AppUiPrefs.HANDHELD_OFF)
        assertTrue(flag())
        AppUiPrefs.setY700Performance(ctx, false)
        assertFalse(flag())
        AppUiPrefs.setY700Performance(ctx, true)
        assertTrue(flag())
        org.robolectric.shadows.ShadowBuild.setModel("TB322FU")
        AppUiPrefs.setHandheldMode(ctx, AppUiPrefs.HANDHELD_Y700)
        assertFalse(flag())
    }

    @Test fun officialPeanutsHotfixIsRecognisedWithoutWeakeningAssetChecks() {
        fun apk(tag: String, name: String, host: String = "github.com") =
            HorizonComponents.readRelease(HorizonComponents.PEANUTS, JSONObject().put("tag_name", tag)
                .put("assets", JSONArray().put(JSONObject().put("name", name).put("state", "uploaded")
                    .put("browser_download_url", "https://$host/igawa6/peanuts-native/releases/download/$tag/$name")
                    .put("size", 37540486)
                    .put("digest", "sha256:5ec4a38b2d1317318d00667762d9d70888897072b5a1ef4da35ae5714b8e0de5")))).apk
        val name = "PeanutsNative-0.2.2.1.apk"
        assertEquals(200201, apk("v0.2.2.1-1", name)?.versionCode)
        assertEquals(200100, apk("v0.2.1-2", "PeanutsNative-0.2.1.apk")?.versionCode)
        assertNull(apk("v0.2.2.1-1", "PeanutsNative-0.2.2.apk"))
        assertNull(apk("v0.2.2.1-1", name, "invalid.example"))
    }

    @Test fun independentStoreUpdatesUsePublicationTimeAndOnlyMatchingAssets() {
        fun pack(name: String, digit: String, date: String, wrong: Boolean = false): JSONObject {
            val tag = "pack-$name-" + digit.repeat(16)
            val url = "https://github.com/Droid-Deck/DroidDeck-Components/releases/download/$tag/$name.tar.zst"
            return JSONObject().put("tag_name", tag).put("published_at", date)
                .put("assets", JSONArray().put(JSONObject().put("state", "uploaded")
                    .put("name", "$name.tar.zst").put("digest", "sha256:" + digit.repeat(64))
                    .put("browser_download_url", if (wrong) "https://invalid.example" else url)))
        }
        val result = HorizonComponents.storePacks(JSONArray().put(pack("rockstar", "a", "2026-12-17"))
            .put(pack("rockstar", "b", "2026-12-19")).put(pack("ubisoft", "c", "2026-12-18"))
            .put(pack("epic", "d", "2026-12-19", true)).put(JSONObject().put("tag_name", "fex-2612-r29")))
        assertEquals(listOf("Ubisoft", "Rockstar"), result.map { it.name })
        assertEquals("2026-12-19", result.last().date)
        assertFalse(result.last().matchesHost)
    }
}
