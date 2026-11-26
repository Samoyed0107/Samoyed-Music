package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlbumFavoriteButtonTest {
    @get:Rule val compose = createComposeRule()

    @Test fun realAlbumHeaderRetainsPendingControlAndAmbiguousClickOnlyRefreshes() {
        val confirmed = mutableStateOf(false)
        val desired = mutableStateOf<Boolean?>(null)
        val outcome = mutableStateOf<AccountWriteOutcome?>(null)
        var writes = 0
        var refreshes = 0
        compose.setContent {
            val visuals = albumCollectionVisuals(confirmed.value, desired.value, outcome.value)
            val action: (() -> Unit)? = when {
                visuals.refreshOnly -> ({ refreshes++ })
                visuals.canSubmit -> ({
                    desired.value = !confirmed.value
                    outcome.value = null
                    writes++
                })
                else -> null
            }
            KugouConceptTheme {
                SharedAlbumActionStrip(liteAlbumHeaderActions(
                    onCollectionAction = action,
                    collectionLabel = visuals.label,
                    collectionSelected = visuals.selected,
                ) {})
            }
        }
        compose.onNodeWithContentDescription("收藏").performClick()
        compose.onNodeWithText("收藏中 · 待确认").assertExists().assertHasNoClickAction()
        compose.runOnIdle { assertEquals(1, writes); outcome.value = AccountWriteOutcome.Ambiguous }
        compose.onNodeWithContentDescription("收藏结果待核对 · 点此刷新").performClick()
        compose.runOnIdle { assertEquals(1, writes); assertEquals(1, refreshes) }
        compose.onNodeWithText("收藏结果待核对 · 点此刷新").assertExists()

        // A fresh exact relation hands off to the opposite next action.
        compose.runOnIdle { confirmed.value = true; desired.value = null }
        compose.onNodeWithContentDescription("已收藏").performClick()
        compose.onNodeWithText("取消收藏中 · 待确认").assertExists().assertHasNoClickAction()
        compose.runOnIdle {
            assertEquals(2, writes)
            outcome.value = AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure)
        }
        compose.onNodeWithContentDescription("收藏操作失败 · 重试").performClick()
        compose.runOnIdle { assertEquals(3, writes); assertEquals(1, refreshes) }
        compose.onNodeWithText("取消收藏中 · 待确认").assertExists().assertHasNoClickAction()
    }
}
