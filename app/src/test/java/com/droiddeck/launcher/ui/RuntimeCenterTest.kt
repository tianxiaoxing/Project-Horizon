package com.droiddeck.launcher.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.DownloadSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.projecthorizon.library.GameLibrary
import org.projecthorizon.library.PeanutsRuntime
import org.projecthorizon.library.SwitchPreference
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w640dp-h360dp-land", application = Application::class)
class RuntimeCenterTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val calls = mutableListOf<String>()
    private val actions = FrontEndActions(
        onPlay = {}, onPlayDesktopUi = {}, onSteamGame = {}, onDesktop = {}, onEmulator = {},
        onRom = {}, onResume = {}, onSteamSettings = {}, onDesktopSettings = {},
        onInstallPackage = {}, onRemovePackage = {}, onRuntime = { calls.add("runtime") }, onFrameGenPick = {},
        onImportLossless = {}, onProtons = {}, onComponents = {}, onPerformance = {},
        onRoms = {}, onFiles = {}, onLogs = {}, onOffline = {}, onSetPhantomProcessLimit = { _, _ -> },
        onDownloadSource = { calls.add(it) }, onComponentsTab = { calls.add(it) },
    )

    private fun state(installed: String? = "v1", release: String? = "v1", pending: Boolean = false,
                      running: Boolean = false) = FrontEndState(
        installed = installed, ready = installed != null, available = release, removalPending = pending,
        busy = false, stage = "", percent = -1, desktopInstalled = false, offlineAccount = null,
        offline = false, frameGenLabel = "", romsDir = null, logsEnabled = false,
        steamGames = emptyList(), emulators = emptyList(), running = null, sessionRunning = running,
        downloadSource = DownloadSource.MODE_CUSTOM,
    )

    private fun show(initial: FrontEndState, library: GameLibrary? = null): (FrontEndState) -> Unit {
        val current = mutableStateOf(initial)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            DroidDeckTheme {
                CompositionLocalProvider(LocalGameLibrary provides library) {
                    RuntimeCenterDialog(current.value, actions) { calls.add("dismiss") }
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        return {
            current.value = it
            compose.mainClock.advanceTimeBy(500)
        }
    }

    // The clock is paused for focus animations. Let the scroll update the dialog's
    // layout before dispatching a touch to the center of the target.
    private fun SemanticsNodeInteraction.scrollAndClick() {
        performScrollTo()
        compose.mainClock.advanceTimeBy(500)
        assertIsDisplayed().assertIsEnabled().performClick()
        compose.mainClock.advanceTimeBy(250)
    }

    @Test fun linuxRetryInstallUpdateAndRepairFollowHostState() {
        val update = show(state(null, null))
        val action = compose.onNodeWithTag("runtime-pc-action")
        action.assertTextEquals(context.getString(R.string.horizon_pc_retry_catalog)).performClick()
        assertEquals(listOf("runtime"), calls)
        update(state(null))
        action.assertTextEquals(context.getString(R.string.horizon_pc_install))
        update(state(release = "v2"))
        action.assertTextEquals(context.getString(R.string.hz_runtime_update))
        update(state())
        action.assertTextEquals(context.getString(R.string.hz_runtime_repair)).performClick()
        assertEquals(listOf("runtime", "dismiss", "runtime"), calls)
    }

    @Test fun noRepairOrInstallerDuringSessionOrPendingRemoval() {
        val update = show(state(running = true))
        compose.onNodeWithTag("runtime-pc-action").assertDoesNotExist()
        compose.onNodeWithTag("runtime-auto-source").assertIsNotEnabled()
        update(state(pending = true))
        compose.onNodeWithTag("runtime-pc-action").assertDoesNotExist()
        assertTrue(calls.isEmpty())
        update(state())
        compose.onNodeWithTag("runtime-auto-source").scrollAndClick()
        compose.onNodeWithText(context.getString(R.string.horizon_upstream_components)).scrollAndClick()
        assertEquals(listOf(DownloadSource.MODE_AUTO, "dismiss", "dxvk"), calls)
    }

    @Test fun runtimesCanBeToggledIndependentlyWithoutChangingPreference() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        val library = GameLibrary(host, { emptyList() }, { true }) { calls.add("scan") }
        library.preferSwitch(SwitchPreference.PEANUTS)
        show(state(), library)
        compose.onNodeWithText("Switch").performClick()
        compose.mainClock.advanceTimeBy(500)
        fun toggle(key: String) {
            compose.onNodeWithTag("setting-switch-$key").scrollAndClick()
        }
        toggle("peanuts")
        assertFalse(library.peanutsEnabled)
        assertTrue(library.nxEnabled)
        if (BuildConfig.DEBUG) {
            toggle("nx")
            assertFalse(library.nxEnabled)
            assertFalse(library.peanutsEnabled)
            toggle("peanuts")
            assertTrue(library.peanutsEnabled)
            assertFalse(library.nxEnabled)
            toggle("nx")
            assertTrue(library.nxEnabled)
        }
        compose.onNodeWithTag("runtime-rescan").scrollAndClick()
        assertEquals(listOf("scan"), calls)
        assertEquals(SwitchPreference.PEANUTS, library.switchPreference)
    }

    @Test fun choosingSamePeanutsFolderRestoresRevokedGrant() {
        val uri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3APeanuts")
        val resolver = context.contentResolver
        PeanutsRuntime.changeFolder(context, uri)
        resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertFalse(resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission })
        PeanutsRuntime.changeFolder(context, uri)
        assertTrue(resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission })
    }

    @Test fun stagedHnrFileActionsAreReachableOnHandheldAndDisabledDuringPcSessions() {
        org.junit.Assume.assumeTrue(org.hnr.experimental.HnrPlatform.available)
        val host = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        val library = GameLibrary(host, { emptyList() }, { true }) {}
        val update = show(state(), library)
        compose.onNodeWithText("Switch").performClick()
        compose.mainClock.advanceTimeBy(500)
        val buttons = listOf("添加 XCI / NSP", "导入配置或固件")
        for (name in buttons) {
            val button = compose.onNodeWithText(name)
            button.performScrollTo()
            compose.mainClock.advanceTimeBy(500)
            button.assertIsDisplayed().assertIsEnabled()
        }
        update(state(running = true))
        for (name in buttons) compose.onNodeWithText(name).assertIsNotEnabled()
    }
}
