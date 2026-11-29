package com.wenking.samoyedmusic.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.playback.AudioEffectPreset
import com.wenking.samoyedmusic.playback.GlobalPlaybackQualityPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class PhoneSettingsScreenTest {
    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneBlankContentSwipesAcrossSettingsAndUpdatesTabSelection() {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.Playback))
        setScreenContent(width = 393.dp, height = 852.dp, stateProvider = { state }) { action ->
            if (action is SettingsAction.SelectCategory) state = state.copy(selectedCategory = action.category)
        }
        val content = compose.onNodeWithContentDescription("设置分类内容分页")
        content.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(SettingsCategory.SoundEffects, state.selectedCategory)
        compose.onNodeWithText("音效模式").assertIsDisplayed()
        content.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(SettingsCategory.DownloadsAndStorage, state.selectedCategory)
        compose.onNodeWithText("下载位置").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun padRightContentSwipesWhileKeepingVerticalCategoryRail() {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.Playback))
        setScreenContent(width = 1280.dp, height = 800.dp, stateProvider = { state }) { action ->
            if (action is SettingsAction.SelectCategory) state = state.copy(selectedCategory = action.category)
        }
        compose.waitForIdle()
        // Pad uses vertical AnimatedContent driven by the left rail rather than HorizontalPager.
        compose.onNodeWithContentDescription("设置分类内容分页").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放设置内容").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(SettingsCategory.Playback, state.selectedCategory)
        compose.onNodeWithText("与其它应用同时播放").assertIsDisplayed()

        // Switch downward via the left rail: Playback -> SoundEffects -> LyricsAndSystem -> About.
        compose.onNodeWithContentDescription("设置分类：音效").performClick()
        compose.waitForIdle()
        assertEquals(SettingsCategory.SoundEffects, state.selectedCategory)
        compose.onNodeWithText("音效模式").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置分类：音效")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))

        compose.onNodeWithContentDescription("设置分类：歌词与系统").performClick()
        compose.waitForIdle()
        assertEquals(SettingsCategory.LyricsAndSystem, state.selectedCategory)
        compose.onNodeWithContentDescription("设置分类：歌词与系统")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithContentDescription("歌词与系统设置内容").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals(SettingsCategory.LyricsAndSystem, state.selectedCategory)
        compose.onNodeWithText("桌面歌词字号").performScrollTo().assertIsDisplayed()

        compose.onNodeWithContentDescription("设置分类：关于").performClick()
        compose.waitForIdle()
        assertEquals(SettingsCategory.About, state.selectedCategory)
        compose.onNodeWithText("版本信息").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置分类：关于")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))

        // Switch upward via the left rail: About -> Playback.
        compose.onNodeWithContentDescription("设置分类：播放").performClick()
        compose.waitForIdle()
        assertEquals(SettingsCategory.Playback, state.selectedCategory)
        compose.onNodeWithText("与其它应用同时播放").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置分类：播放")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phonePlayback_displaysRealThreeRowsAndHandlesBackToggleAndChoice() {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.Playback))
        var backCount = 0
        val dispatched = mutableListOf<SettingsAction>()

        setScreenContent(width = 393.dp, height = 852.dp, stateProvider = { state }) { action ->
            dispatched += action
            state = when (action) {
                is SettingsAction.SelectCategory -> state.copy(selectedCategory = action.category)
                is SettingsAction.Toggle -> if (action.control == SettingsControl.PlayWithOtherApps) {
                    state.copy(playWithOtherApps = !state.playWithOtherApps)
                } else state
                is SettingsAction.SelectChoice -> {
                    val quality = action.globalPlaybackQualityPreferenceEditOrNull()
                    if (quality != null) state.projectPlaybackQualityPreference(quality) else state
                }
            }
        }.also { backCountRef ->
            backCountRef.onBack = { backCount++ }
        }

        compose.onNodeWithText("设置").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        assertEquals(1, backCount)

        // Real 3 Playback rows exist; Figma mock rows must NOT exist
        compose.onNodeWithText("与其它应用同时播放").assertIsDisplayed()
        compose.onNodeWithText("在线播放音质").assertIsDisplayed()
        compose.onNodeWithText("定时关闭").assertIsDisplayed()
        compose.onNodeWithText("优先播放本地歌曲").assertDoesNotExist()
        compose.onNodeWithText("推荐音乐自动连播").assertDoesNotExist()

        // Toggle real setting
        compose.onNodeWithContentDescription("与其它应用同时播放").performClick()
        compose.runOnIdle {
            assertEquals(false, state.playWithOtherApps)
            assertTrue(dispatched.contains(SettingsAction.Toggle(SettingsControl.PlayWithOtherApps)))
        }

        // Open choice popup and select Hi-Res
        compose.onNodeWithText("在线播放音质").performClick()
        compose.onNodeWithText("Hi-Res").performClick()
        compose.runOnIdle {
            assertEquals(GlobalPlaybackQualityPreference.HiRes, state.playbackQualityPreference)
        }
        compose.onNodeWithText("Hi-Res").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneAudio_usesSharedSingleChoicePickerAndClosesAfterSelection() {
        verifyAudioChoice(393.dp, 852.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun padAudio_usesSharedSingleChoicePicker() {
        verifyAudioChoice(1280.dp, 800.dp)
    }

    @Test
    @Config(qualifiers = "w740dp-h290dp-land")
    fun shortLandscapeAudio_canReachLastPreset() {
        verifyAudioChoice(740.dp, 290.dp)
    }

    private fun verifyAudioChoice(width: Dp, height: Dp) {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.SoundEffects))
        val selections = mutableListOf<AudioEffectPreset>()
        setScreenContent(width = width, height = height, stateProvider = { state }) { action ->
            action.audioEffectPresetEditOrNull()?.let {
                selections += it
                state = state.copy(audioEffectPreset = it)
            }
        }

        compose.onNodeWithText("关闭音效").assertIsDisplayed()
        compose.onNodeWithText("音效模式").performClick()
        val vinyl = compose.onNodeWithText("黑胶唱片")
        vinyl.performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(AudioEffectPreset.VINYL), selections) }
        compose.onNodeWithText("黑胶唱片").assertIsDisplayed()
        compose.onNodeWithText("超重低音").assertDoesNotExist()

        compose.onNodeWithText("音效模式").performClick()
        compose.onAllNodesWithText("黑胶唱片").filterToOne(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phonePersonalization_rendersRealControlsWithoutMockRows() {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.Personalization))
        setScreenContent(width = 393.dp, height = 852.dp, stateProvider = { state }) { action ->
            if (action is SettingsAction.Toggle && action.control == SettingsControl.ShowProfileBackground) {
                state = state.copy(showProfileBackground = !state.showProfileBackground)
            }
        }

        compose.onNodeWithText("主题风格").assertIsDisplayed()
        compose.onNodeWithText("浅色").assertIsDisplayed()
        compose.onNodeWithText("显示个人背景图").assertIsDisplayed()
        compose.onNodeWithText("播放器外观").assertIsDisplayed()
        compose.onNodeWithText("语言").assertIsDisplayed()
        compose.onNodeWithText("简体中文").assertIsDisplayed()

        // Figma mock rows must NOT appear
        compose.onNodeWithText("主题外观").assertDoesNotExist()
        compose.onNodeWithText("乳白毛玻璃视觉效果").assertDoesNotExist()
        compose.onNodeWithText("主题强调色").assertDoesNotExist()
        compose.onNodeWithText("背景随专辑封面动态取色").assertDoesNotExist()

        compose.onNodeWithText("暂未开放").assertDoesNotExist()
        compose.runOnIdle { assertEquals(true, state.showProfileBackground) }
        compose.onNodeWithText("显示个人背景图").performClick()
        compose.runOnIdle { assertEquals(false, state.showProfileBackground) }
        compose.onNodeWithText("显示个人背景图").performClick()
        compose.runOnIdle { assertEquals(true, state.showProfileBackground) }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phoneNarrow360dp_allEightTabsReachableAndRestoredCategoryAutoRevealed() {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.AccountAndPrivacy))
        setScreenContent(width = 360.dp, height = 800.dp, fontScale = 1.3f, stateProvider = { state }) { action ->
            if (action is SettingsAction.SelectCategory) {
                state = state.copy(selectedCategory = action.category)
            }
        }

        // Restored far-right tab should auto-reveal inside 360dp viewport
        compose.waitForIdle()
        val accountTab = compose.onNodeWithContentDescription("设置分类：账户与隐私")
        accountTab.assertIsDisplayed()
        accountTab.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        val accountBounds = accountTab.fetchSemanticsNode().boundsInRoot
        val maxWidthPx = with(compose.density) { 360.dp.toPx() }
        assertTrue("Expected tab right (${accountBounds.right}) <= viewport ($maxWidthPx)", accountBounds.right <= maxWidthPx + 1f)
        assertTrue("Expected tab left (${accountBounds.left}) >= 0", accountBounds.left >= -1f)
        compose.onNodeWithText("账号和绑定设置").assertIsDisplayed()

        // Select rightmost tab '关于' and verify it becomes displayed & active
        val aboutTab = compose.onNodeWithContentDescription("设置分类：关于")
        aboutTab.performScrollTo()
        aboutTab.performClick()
        compose.waitForIdle()
        aboutTab.assertIsDisplayed()
        aboutTab.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithText("版本信息").assertIsDisplayed()

        // Select leftmost tab '播放' and verify scroll returns to reveal it
        val playbackTab = compose.onNodeWithContentDescription("设置分类：播放")
        playbackTab.performClick()
        compose.waitForIdle()
        playbackTab.assertIsDisplayed()
        playbackTab.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithText("与其它应用同时播放").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phoneNarrow360dpLargeFont_longCategoryScrollsAndDoesNotOverflow() {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.LyricsAndSystem))
        setScreenContent(width = 360.dp, height = 800.dp, fontScale = 1.6f, stateProvider = { state }) { action ->
            if (action is SettingsAction.SelectCategory) {
                state = state.copy(selectedCategory = action.category)
            }
        }

        compose.waitForIdle()
        val maxWidthPx = with(compose.density) { 360.dp.toPx() }
        val panelBounds = compose.onNodeWithContentDescription("歌词与系统设置内容").fetchSemanticsNode().boundsInRoot
        assertTrue("Card width (${panelBounds.right}) exceeded viewport ($maxWidthPx)", panelBounds.right <= maxWidthPx + 1f)

        // Last row in 9-row category should be reachable via vertical scroll
        compose.onNodeWithText("桌面歌词字号").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun phoneWide411dp_allCategoriesRenderRealContent() {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.Playback))
        setScreenContent(width = 411.dp, height = 915.dp, stateProvider = { state }) { action ->
            if (action is SettingsAction.SelectCategory) {
                state = state.copy(selectedCategory = action.category)
            }
        }

        SettingsCategory.frozenOrder.forEach { category ->
            val tab = compose.onNodeWithContentDescription("设置分类：${category.label}")
            tab.performScrollTo()
            tab.performClick()
            compose.waitForIdle()
            tab.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            when (val expected = settingsContentFor(state, category)) {
                is SettingsPanelContent.Rows -> compose.onNodeWithText(expected.rows.first().title).assertIsDisplayed()
                is SettingsPanelContent.Deferred -> compose.onNodeWithText("${expected.title}功能将在后续版本提供").assertIsDisplayed()
            }
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun pad1280dp_preservesSidebarLayoutUnchanged() {
        var state by mutableStateOf(SettingsUiState(selectedCategory = SettingsCategory.Playback))
        setScreenContent(width = 1280.dp, height = 800.dp, stateProvider = { state }) { action ->
            if (action is SettingsAction.SelectCategory) {
                state = state.copy(selectedCategory = action.category)
            }
        }

        compose.waitForIdle()
        // Pad renders all 8 tabs in a 240dp vertical rail; '关于' is visible immediately at bottom of rail
        val aboutTab = compose.onNodeWithContentDescription("设置分类：关于")
        aboutTab.assertIsDisplayed()
        val aboutBounds = aboutTab.fetchSemanticsNode().boundsInRoot
        assertTrue("Expected Pad vertical rail item within left ~300dp, was ${aboutBounds.right}", aboutBounds.right < with(compose.density) { 350.dp.toPx() })
        aboutTab.performClick()
        compose.waitForIdle()
        compose.onNodeWithText("版本信息").assertIsDisplayed()
    }

    private class BackCallbackHolder {
        var onBack: () -> Unit = {}
    }

    private fun setScreenContent(
        width: Dp,
        height: Dp,
        fontScale: Float = 1.0f,
        stateProvider: () -> SettingsUiState,
        onAction: (SettingsAction) -> Unit,
    ): BackCallbackHolder {
        val backHolder = BackCallbackHolder()
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                MaterialTheme {
                    Box(modifier = Modifier.size(width, height)) {
                        SettingsScreen(
                            state = stateProvider(),
                            onAction = onAction,
                            onNavigate = {},
                            onBack = { backHolder.onBack() },
                        )
                    }
                }
            }
        }
        return backHolder
    }
}
