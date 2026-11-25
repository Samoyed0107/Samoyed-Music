package com.wenking.samoyedmusic.core.design

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-mdpi")
class ThirdBatchConfirmDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun downloadConfirmIsRightButtonAndSingleCallback() {
        var confirm = 0
        var cancel = 0
        compose.setContent {
            KugouConceptTheme {
                KcpConfirmDialog("下载歌曲", "确定下载吗？", "下载",
                    onConfirm = { confirm++ },
                    onDismiss = { cancel++ })
            }
        }
        compose.onNodeWithText("下载").performClick()
        compose.runOnIdle {
            assertEquals(1, confirm)
            assertEquals(0, cancel)
        }
    }

    @Test
    fun destructiveCancelNeverCallsDelete() {
        var deleted = 0
        var cancel = 0
        compose.setContent {
            KugouConceptTheme {
                KcpConfirmDialog("删除歌曲", "确定删除吗？", "删除",
                    onConfirm = { deleted++ },
                    onDismiss = { cancel++ },
                    destructive = true)
            }
        }
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle {
            assertEquals(0, deleted)
            assertEquals(1, cancel)
        }
    }

    @Test
    fun disabledConfirmCannotSubmitButCancelWorks() {
        var submitted = 0
        var cancelled = 0
        compose.setContent {
            KugouConceptTheme {
                KcpConfirmDialog("处理中", "请稍候", "确认",
                    onConfirm = { submitted++ },
                    onDismiss = { cancelled++ },
                    confirmEnabled = false,
                    onOutsideDismiss = {})
            }
        }
        compose.onNodeWithText("确认").assertIsNotEnabled()
        compose.onNodeWithText("取消").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(0, submitted)
            assertEquals(1, cancelled)
        }
    }
}
