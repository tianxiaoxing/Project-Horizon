package org.projecthorizon.sx

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
}
