package org.projecthorizon.sx

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w640dp-h360dp-land", application = android.app.Application::class,
    shadows = [SxArchiveTest.Storage::class])
class SxStorageUiTest {
    @get:Rule val compose = createAndroidComposeRule<SxBuildActivity>()

    @Test fun storageOptionsAreReachableOnHandheld() {
        compose.onNodeWithText("接入目录 / 恢复备份").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("环境设置").assertIsDisplayed().performClick()
        compose.onNodeWithText("选择直读目录").performScrollTo().assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("选择备份目录").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }

    @Test fun deletionDefaultsToKeepAndCancellationLeavesGameOnHandheld() {
        val scope = SxGuest.scope(compose.activity)
        val job = File(scope, "jobs/" + UUID.randomUUID())
        val pack = File(job, "ports/Test-data").apply { mkdirs() }
        File(pack, "nx2a-data.json").writeText("""{"title_id":"0100000000000001","name":"Example"}""")
        File(job, "completed").writeText(pack.canonicalPath)
        try {
            compose.runOnIdle { SxBuildService.state.value = SxBuildService.State(running = true, operation = "move-game") }
            compose.waitForIdle()
            compose.runOnIdle { SxBuildService.state.value = SxBuildService.State() }
            compose.waitUntil(8000) { compose.onAllNodesWithText("删除游戏").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("删除游戏").performScrollTo().performClick()
            compose.onNodeWithText("保留本地存档").performScrollTo().assertIsOn().performClick().assertIsOff()
            compose.onNodeWithText("保留配置", substring = true).performScrollTo().assertIsOn()
            compose.onNodeWithText("取消").assertIsDisplayed().performClick()
            compose.onNodeWithText("删除游戏").performScrollTo().performClick()
            compose.onNodeWithText("保留本地存档").performScrollTo().assertIsOn()
            compose.onNodeWithText("确认删除").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithText("取消").performClick()
            check(pack.isDirectory)
        } finally {
            SxBuildService.state.value = SxBuildService.State()
            job.deleteRecursively()
        }
    }
}
