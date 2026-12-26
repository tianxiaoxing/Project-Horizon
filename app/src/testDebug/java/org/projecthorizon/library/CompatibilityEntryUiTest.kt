package org.projecthorizon.library

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.compose.ui.test.*
import com.droiddeck.launcher.R
import com.droiddeck.launcher.ui.DroidDeckTheme
import com.droiddeck.launcher.ui.SwitchCompatibilitySection
import com.droiddeck.launcher.ui.createRobolectricComposeRule
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.projecthorizon.sx.SxPresentation
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w480dp-h800dp-port", application = Application::class)
class CompatibilityEntryUiTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private val app: Context get() = RuntimeEnvironment.getApplication()

    @Test fun browseAndSearchFromSwitchSection() {
        compose.setContent { DroidDeckTheme { SwitchCompatibilitySection(true) } }
        compose.onNodeWithTag("switch-compatibility").performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("Eden").performClick()
        compose.onNodeWithText("土豆兄弟 / Brotato · nx2Arm 实验模式").assertDoesNotExist()
        compose.onNodeWithText("土豆兄弟 / Brotato · Eden").assertExists()
        compose.onNodeWithText("全部").performClick()
        compose.onNodeWithText("搜索兼容记录").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Brotato")
        compose.onNodeWithText(app.getString(R.string.common_ok)).performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("土豆兄弟 / Brotato · nx2Arm 实验模式").assertExists()
        compose.onNodeWithText("土豆兄弟 / Brotato · Eden").assertExists()
        compose.onNodeWithText("搜索兼容记录 · Brotato").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("unlisted-game")
        compose.onNodeWithText(app.getString(R.string.common_ok)).performClick()
        compose.onNodeWithText("暂无匹配记录。").assertExists()
        compose.onNodeWithText("收起兼容记录").performClick()
        compose.onNodeWithTag("switch-compatibility").assertExists()
    }
    @Test fun absentEdenDoesNotExposeFilePicker() {
        compose.setContent { SwitchCompatibilitySection(true) }
        compose.onNodeWithTag("eden-open").assertDoesNotExist()
        compose.onNodeWithTag("switch-compatibility").assertIsEnabled()
    }
    @Test fun explicitSingleDocumentReadOnlyIntent() {
        val uri=Uri.parse("content://local.fixture/document/my-own-demo.nro")
        val intent=EdenLaunch.intent(uri,"my-own-demo.NRO")
        assertEquals("dev.eden.eden_emulator", intent.component!!.packageName)
        assertEquals("org.yuzu.yuzu_emu.activities.EmulationActivity",intent.component!!.className)
        assertEquals("android.nfc.action.TECH_DISCOVERED",intent.action)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,intent.flags)
        assertEquals(uri,intent.data)
        assertEquals(1,intent.clipData!!.itemCount)
        assertEquals(uri,intent.clipData!!.getItemAt(0).uri)
        assertNull(intent.extras)
    }
    @Test fun nativeGameCardDoesNotConvertWhenEdenIsChosen() {
        val pm=org.robolectric.Shadows.shadowOf(app.packageManager)
        val comp=android.content.ComponentName(EdenLaunch.PACKAGE,"org.yuzu.yuzu_emu.activities.EmulationActivity")
        pm.addActivityIfNotPresent(comp).apply {
            exported=true; enabled=true; applicationInfo.enabled=true
        }
        var next: Intent?=null
        val testUri=Uri.parse("content://horizon.qa.provider/document/demo.nro")
        val tmp=java.io.File(app.cacheDir,"my-own-homebrew.nro").apply { writeText("fixture") }
        val provider=object: android.content.ContentProvider(){
            override fun onCreate()=true
            override fun getType(uri:Uri)="application/octet-stream"
            override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?)=
                android.database.MatrixCursor(arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("my-own-homebrew.nro")) }
            override fun openFile(uri:Uri,mode:String)=android.os.ParcelFileDescriptor.open(tmp,android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            override fun insert(uri:Uri,v:android.content.ContentValues?):Uri?=null
            override fun delete(uri:Uri,s:String?,a:Array<out String>?)=0
            override fun update(uri:Uri,v:android.content.ContentValues?,s:String?,a:Array<out String>?)=0
        }
        provider.attachInfo(app, android.content.pm.ProviderInfo().apply { authority = "horizon.qa.provider"; grantUriPermissions = true; exported = true })
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("horizon.qa.provider", provider)
        assertEquals("my-own-homebrew.nro",HnrRuntime.name(app,testUri))
        checkNotNull(app.contentResolver.openAssetFileDescriptor(testUri,"r")).close()
        val androidApp=RuntimeEnvironment.getApplication()
        val activityLog=org.robolectric.Shadows.shadowOf(androidApp)
        while (activityLog.nextStartedActivity!=null) {}
        val port = EmbeddedPort(java.io.File(app.cacheDir, "build"), "0100000000000000", "Demo", null, true, original = testUri)
        val game = Game("demo", GamePlatform.SWITCH, port.titleId, "Demo",
            listOf(port.entry, LaunchEntry(GameRuntime.HNR, "XCI|$testUri")))
        compose.setContent { com.droiddeck.launcher.ui.EdenEntryButton(game, listOf(port)) }
        compose.onAllNodesWithTag("eden-open").assertCountEquals(1)
        compose.onNodeWithTag("eden-open").performClick()
        try {
            compose.waitUntil(5000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                next = activityLog.peekNextStartedActivity()
                next?.component == comp
            }
        } catch (failure: AssertionError) {
            throw AssertionError(compose.onRoot(useUnmergedTree = true).printToString(), failure)
        }
        assertEquals(comp,next?.component)
        assertEquals(testUri,next?.data)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,next?.flags?.and(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
    }
    @Test fun rejectsWebNonGameAndDirectoryInputs() {
        val resolverUri=Uri.parse("content://local.fixture/document/demo")
        for (n in listOf("anything.keys","firmware.zip","build.json","game")) {
            assertThrows(IllegalArgumentException::class.java){ EdenLaunch.intent(resolverUri,n) }
        }
        for (u in listOf("https://example.invalid/a.nro","file:///a.nro","content:/no-authority",
            "content://local.fixture/tree/primary%3Agames")) {
            assertThrows(IllegalArgumentException::class.java){ EdenLaunch.intent(Uri.parse(u),"my-own-demo.nro") }
        }
    }
    @Test fun nxAndHnrResolveOnlyOneUnambiguousDocument() {
        val uri = Uri.parse("content://horizon.qa.provider/document/1")
        val port = EmbeddedPort(java.io.File(app.cacheDir, "demo"), "0100000000000000", "Demo", null, true, original = uri)
        val game = Game("demo", GamePlatform.SWITCH, port.titleId, "Demo", listOf(port.entry))
        assertNull(EdenLaunch.original(game, emptyList()))
        assertEquals(uri, EdenLaunch.original(game, listOf(port)))
        val multiple = game.copy(entries = game.entries + LaunchEntry(GameRuntime.HNR, "XCI|content://horizon.qa.provider/document/2"))
        assertNull(EdenLaunch.original(multiple, listOf(port)))
        assertEquals(uri, EdenLaunch.original(game.copy(entries = game.entries + LaunchEntry(GameRuntime.HNR, "XCI|$uri")), listOf(port)))
    }
    @Test fun originalSurfaceSurvivesNormalModeAndCorrectionIsReversible() {
        compose.runOnUiThread {
            val container = SxPresentation(app, {}, View.OnTouchListener { _,_ -> true })
            container.display(PresentationCorrection.NORMAL)
            val plain=container.getChildAt(0)
            assertTrue(plain is SurfaceView)
            container.display(PresentationCorrection.NORMAL)
            assertSame(plain,container.getChildAt(0))
            container.display(PresentationCorrection.MIRROR_X)
            val corrected=container.getChildAt(0)
            assertTrue(corrected is TextureView)
            container.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(180, View.MeasureSpec.EXACTLY))
            container.layout(0,0,320,180)
            container.display(PresentationCorrection.ROTATE_180)
            assertSame(corrected,container.getChildAt(0))
            val sample=floatArrayOf(10f,20f)
            (corrected as TextureView).getTransform(null).mapPoints(sample)
            assertEquals(corrected.width-10f,sample[0],0.01f)
            assertEquals(corrected.height-20f,sample[1],0.01f)
            container.display(PresentationCorrection.NORMAL)
            assertTrue(container.getChildAt(0) is SurfaceView)
            container.detachTarget()
            assertEquals(0,container.childCount)
        }
    }
}
