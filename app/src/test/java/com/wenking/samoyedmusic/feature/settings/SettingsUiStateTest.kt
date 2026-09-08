package com.wenking.samoyedmusic.feature.settings

import com.wenking.samoyedmusic.core.navigation.AppDestination
import androidx.compose.runtime.saveable.SaverScope
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUiStateTest {
    @Test fun categories_matchFrozenArtworkOrder() {
        assertEquals(listOf("播放", "音效", "下载与存储", "个性化", "歌词与系统", "账户与隐私", "关于"),
            SettingsCategory.frozenOrder.map(SettingsCategory::label))
    }

    @Test fun everyCategory_hasIntentionalRenderableContent() {
        SettingsCategory.entries.forEach { category ->
            when (val content = settingsContentFor(SettingsUiState(), category)) {
                is SettingsPanelContent.Rows -> assertTrue(content.rows.isNotEmpty())
                is SettingsPanelContent.Deferred -> assertTrue(content.message.isNotBlank())
            }
        }
    }

    @Test fun rows_matchNewestFrozenStage1Contract() {
        val state = SettingsUiState()
        assertEquals(listOf("与其它应用同时播放", "定时关闭"), titles(state, SettingsCategory.Playback))
        assertEquals(listOf("下载音质", "下载位置", "清除缓存"), titles(state, SettingsCategory.DownloadsAndStorage))
        assertEquals(listOf("主题风格", "语言"), titles(state, SettingsCategory.Personalization))
        assertEquals(listOf("使用 App 通知栏样式", "车载蓝牙歌词", "桌面歌词", "锁屏歌词", "状态栏歌词",
            "页面歌词字体", "页面歌词字号", "桌面歌词字体", "桌面歌词字号"),
            titles(state, SettingsCategory.LyricsAndSystem))
        assertEquals(listOf("账号和绑定设置", "消息中心", "隐私设置", "应用权限说明", "个人信息收集清单", "第三方共享及 SDK 清单"),
            titles(state, SettingsCategory.AccountAndPrivacy))
        assertEquals(listOf("版本信息", "更新日志", "项目源码（GitHub）", "免责声明", "简版隐私说明"),
            titles(state, SettingsCategory.About))
    }

    @Test fun playbackPreferences_andSleepTimer_areRealIndependentState() {
        val toggled = updateSettingsState(SettingsUiState(), SettingsAction.Toggle(SettingsControl.PlayWithOtherApps))
        val timed = updateSettingsState(toggled,
            SettingsAction.SelectChoice(SettingsControl.SleepTimer, SleepTimerOption.ThirtyMinutes.name))
        assertFalse(timed.playWithOtherApps)
        assertEquals(SleepTimerOption.ThirtyMinutes, timed.sleepTimer)
        assertTrue(settingsContentFor(timed, SettingsCategory.Playback).toString().contains("当前未连接播放停止执行"))
    }

    @Test fun downloadQuality_isPreferenceAndUnavailableSqCannotBeSelected() {
        val changed = updateSettingsState(SettingsUiState(),
            SettingsAction.SelectChoice(SettingsControl.DownloadQuality, DownloadQualityPreference.High.name))
        assertEquals(DownloadQualityPreference.High, changed.downloadQuality)
        val ignored = updateSettingsState(changed,
            SettingsAction.SelectChoice(SettingsControl.DownloadQuality, "SuperQuality"))
        assertEquals(changed, ignored)
        assertFalse(choiceOptionsFor(SettingsControl.DownloadQuality).single { it.id == "SuperQuality" }.available)
    }

    @Test fun cacheClear_requiresConfirmationAndExposesCompletion() {
        val requested = updateSettingsState(SettingsUiState(), SettingsAction.RequestCacheClear)
        assertEquals(CacheClearState.Confirmation, requested.cacheClearState)
        assertNotEquals(0L, requested.cacheBytes)
        val clearing = updateSettingsState(requested, SettingsAction.ConfirmCacheClear)
        assertEquals(CacheClearState.Clearing, clearing.cacheClearState)
        val completed = updateSettingsState(clearing, SettingsAction.CompleteCacheClear)
        assertEquals(0L, completed.cacheBytes)
        assertEquals(CacheClearState.Completed, completed.cacheClearState)
    }

    @Test fun themeOnlyAllowsLight_andLanguageIsPassive() {
        val initial = SettingsUiState()
        listOf(ThemePreference.FollowSystem, ThemePreference.Dark).forEach { deferred ->
            assertEquals(initial, updateSettingsState(initial,
                SettingsAction.SelectChoice(SettingsControl.ThemeStyle, deferred.name)))
        }
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.Language.interaction)
        assertTrue(settingsContentFor(initial, SettingsCategory.Personalization).toString().contains("简体中文"))
    }

    @Test fun pageAndDesktopLyricsTypography_areIndependentSevenLevelModels() {
        assertEquals(7, LyricSizeLevel.entries.size)
        val pageFontChanged = updateSettingsState(SettingsUiState(),
            SettingsAction.SelectChoice(SettingsControl.PageLyricsFont, LyricFontChoice.SystemSans.name))
        assertEquals(LyricFontChoice.SystemSans, pageFontChanged.pageLyricsFont)
        assertEquals(LyricFontChoice.FollowDefault, pageFontChanged.desktopLyricsFont)
        val bothFontsChanged = updateSettingsState(pageFontChanged,
            SettingsAction.SelectChoice(SettingsControl.DesktopLyricsFont, LyricFontChoice.SystemSerif.name))
        assertEquals(LyricFontChoice.SystemSans, bothFontsChanged.pageLyricsFont)
        assertEquals(LyricFontChoice.SystemSerif, bothFontsChanged.desktopLyricsFont)

        val pageSizeChanged = updateSettingsState(bothFontsChanged,
            SettingsAction.SelectChoice(SettingsControl.PageLyricsSize, LyricSizeLevel.Huge.name))
        assertEquals(LyricSizeLevel.Huge, pageSizeChanged.pageLyricsSize)
        assertEquals(LyricSizeLevel.Standard, pageSizeChanged.desktopLyricsSize)
        val bothSizesChanged = updateSettingsState(pageSizeChanged,
            SettingsAction.SelectChoice(SettingsControl.DesktopLyricsSize, LyricSizeLevel.VeryLarge.name))
        assertEquals(LyricSizeLevel.Huge, bothSizesChanged.pageLyricsSize)
        assertEquals(LyricSizeLevel.VeryLarge, bothSizesChanged.desktopLyricsSize)
        assertEquals(
            PageLyricsTypographyPreference(LyricFontChoice.SystemSans, LyricSizeLevel.Huge),
            bothSizesChanged.pageLyricsTypography,
        )
    }

    @Test fun settingsRightPanelIsScrollableAndChoiceCardsUseOneTriggerLocalAnchor() {
        val components = File("src/main/java/com/wenking/samoyedmusic/feature/settings/SettingsComponents.kt").readText()
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/settings/SettingsScreen.kt").readText()

        assertTrue(SettingsPanelLayoutContract.rightContentScrollable)
        assertTrue(SettingsPanelLayoutContract.oneActiveChoiceAtATime)
        assertEquals(SettingsChoiceAnchorPolicy.TriggerLocal, SettingsPanelLayoutContract.choiceAnchorPolicy)
        assertTrue(components.contains(".verticalScroll(rememberScrollState())"))
        assertTrue(components.contains("Box(contentAlignment = Alignment.CenterEnd)"))
        assertTrue(components.contains("SettingsChoiceCard("))
        assertTrue(screen.contains("var activeChoiceName"))
        assertTrue(screen.contains("activeChoiceName = null"))
    }

    @Test fun restoredLyricsPreferences_toggleOnlyLocalState() {
        val initial = SettingsUiState()
        val controls = listOf(
            SettingsControl.AppNotificationStyle,
            SettingsControl.CarBluetoothLyrics,
            SettingsControl.DesktopLyrics,
            SettingsControl.LockScreenLyrics,
        )
        val changed = controls.fold(initial) { state, control ->
            updateSettingsState(state, SettingsAction.Toggle(control))
        }

        assertFalse(changed.useAppNotificationStyle)
        assertTrue(changed.carBluetoothLyrics)
        assertTrue(changed.desktopLyrics)
        assertFalse(changed.lockScreenLyrics)
        assertEquals(initial.pageLyricsFont, changed.pageLyricsFont)
        assertEquals(initial.pageLyricsSize, changed.pageLyricsSize)
        assertEquals(initial.desktopLyricsFont, changed.desktopLyricsFont)
        assertEquals(initial.desktopLyricsSize, changed.desktopLyricsSize)

        val rows = rows(SettingsUiState(), SettingsCategory.LyricsAndSystem)
        controls.forEach { control ->
            val row = rows.single { it.control == control }
            assertTrue(row.supportingText!!.startsWith("仅记录本机偏好"))
            assertTrue(row.supportingText!!.contains("当前未连接"))
        }
    }

    @Test fun statusBarLyrics_isPassiveUnavailableAndCannotMutateState() {
        val initial = SettingsUiState()
        val row = rows(initial, SettingsCategory.LyricsAndSystem)
            .single { it.control == SettingsControl.StatusBarLyrics }

        assertEquals(SettingsControlInteraction.Passive, row.interaction)
        assertEquals("当前版本暂不支持", row.value)
        assertEquals(initial,
            updateSettingsState(initial, SettingsAction.Toggle(SettingsControl.StatusBarLyrics)))
    }

    @Test fun lyricsAndSystemSaver_roundtripPreservesRestoredAndTypographyFields() {
        val original = SettingsUiState(
            selectedCategory = SettingsCategory.LyricsAndSystem,
            useAppNotificationStyle = false,
            carBluetoothLyrics = true,
            desktopLyrics = true,
            lockScreenLyrics = false,
            pageLyricsFont = LyricFontChoice.SystemSans,
            pageLyricsSize = LyricSizeLevel.VerySmall,
            desktopLyricsFont = LyricFontChoice.SystemMonospace,
            desktopLyricsSize = LyricSizeLevel.VeryLarge,
        )
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saved = with(SettingsUiStateSaver) { with(scope) { save(original) } }

        assertEquals(original, SettingsUiStateSaver.restore(requireNotNull(saved)))
    }

    @Test fun messageAndAboutRows_areNavigation_notDeadChevrons() {
        val interactive = setOf(SettingsControl.AccountBinding, SettingsControl.MessageCenter,
            SettingsControl.VersionInformation, SettingsControl.Changelog, SettingsControl.ProjectSource,
            SettingsControl.Disclaimer, SettingsControl.SimplifiedPrivacy)
        interactive.forEach { assertEquals(SettingsControlInteraction.Navigation, it.interaction) }
        assertSame(AppDestination.MessageCenter, AppDestination.fromRoute("settings/messages"))
        assertFalse(SettingsControl.entries.any { it.title in setOf("检查更新", "版本与更新", "应用内更新") })
    }

    @Test fun passiveDeferredAndInteractiveRows_haveExplicitStage1Behavior() {
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.DownloadLocation.interaction)
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.Language.interaction)
        val sound = settingsContentFor(SettingsUiState(), SettingsCategory.SoundEffects)
            as SettingsPanelContent.Deferred
        assertEquals("当前版本暂不支持", sound.message)
        SettingsCategory.entries.filterNot { it == SettingsCategory.SoundEffects }.forEach { category ->
            val rows = (settingsContentFor(SettingsUiState(), category) as SettingsPanelContent.Rows).rows
            rows.filter { it.interaction != SettingsControlInteraction.Passive }.forEach {
                assertTrue(it.interaction in setOf(
                    SettingsControlInteraction.Toggle,
                    SettingsControlInteraction.Choice,
                    SettingsControlInteraction.Action,
                    SettingsControlInteraction.Navigation,
                ))
            }
        }
    }

    @Test fun productionUiDoesNotExposeDeveloperFakeOrMockWording() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/settings").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }.joinToString("\n") { it.readText() }
        val quotedStrings = Regex("\\\"([^\\\"]*)\\\"").findAll(source).map { it.groupValues[1] }.toList()
        assertFalse(quotedStrings.any { "Fake" in it || "Mock" in it || "Stage1 Fake State" in it })
        assertFalse(source.contains("CanonicalMiniPlayer"))
    }

    private fun titles(state: SettingsUiState, category: SettingsCategory): List<String> =
        rows(state, category).map { it.title }

    private fun rows(state: SettingsUiState, category: SettingsCategory): List<SettingsRowUiModel> =
        (settingsContentFor(state, category) as SettingsPanelContent.Rows).rows
}
