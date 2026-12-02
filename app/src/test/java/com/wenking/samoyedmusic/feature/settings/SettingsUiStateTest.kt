package com.wenking.samoyedmusic.feature.settings

import androidx.compose.runtime.saveable.SaverScope
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.player.PageLyricsPresentationPreferenceStore
import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.feature.player.PlayerAppearanceAvailability
import com.wenking.samoyedmusic.playback.GlobalPlaybackQualityPreference
import com.wenking.samoyedmusic.playback.PlaybackAudioPreference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUiStateTest {
    @Test fun categories_matchFrozenArtworkOrder() {
        assertEquals(listOf("播放", "音效", "下载与存储", "音乐服务", "个性化", "歌词与系统", "账户与隐私", "关于"),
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
        assertEquals(listOf("与其它应用同时播放", "在线播放音质", "定时关闭"), titles(state, SettingsCategory.Playback))
        assertEquals(listOf("下载音质", "下载位置", "清除缓存"), titles(state, SettingsCategory.DownloadsAndStorage))
        assertEquals(listOf("默认音乐服务"), titles(state, SettingsCategory.MusicService))
        assertEquals(listOf("主题风格", "显示个人背景图", "播放器外观", "语言"), titles(state, SettingsCategory.Personalization))
        assertEquals(listOf("使用 App 通知栏样式", "车载蓝牙歌词", "桌面歌词", "锁屏歌词", "状态栏歌词",
            "页面歌词字体", "页面歌词字号", "桌面歌词字体", "桌面歌词字号"),
            titles(state, SettingsCategory.LyricsAndSystem))
        assertEquals(listOf("账号和绑定设置", "消息中心"),
            titles(state, SettingsCategory.AccountAndPrivacy))
        assertEquals(listOf("版本信息", "检查更新", "更新日志", "项目源码（GitHub）", "隐私政策", "免责声明"),
            titles(state, SettingsCategory.About))
    }

    @Test fun playbackAudioToggleIsDurableOwnerEditRatherThanDetachedLocalMutation() {
        val initial = SettingsUiState(playWithOtherApps = true)
        val action = SettingsAction.Toggle(SettingsControl.PlayWithOtherApps)

        assertEquals(initial, updateSettingsState(initial, action))
        assertEquals(
            PlaybackAudioPreference(playWithOtherApps = false),
            action.playbackAudioPreferenceEditOrNull(PlaybackAudioPreference(playWithOtherApps = true)),
        )
        assertEquals(
            PlaybackAudioPreference(playWithOtherApps = true),
            action.playbackAudioPreferenceEditOrNull(PlaybackAudioPreference(playWithOtherApps = false)),
        )
        val projected = initial.projectPlaybackAudioPreference(PlaybackAudioPreference(playWithOtherApps = false))
        assertFalse(projected.playWithOtherApps)
        val row = rows(projected, SettingsCategory.Playback).single { it.control == SettingsControl.PlayWithOtherApps }
        assertTrue(row.supportingText?.contains("音频焦点") == true)

        val ignored = updateSettingsState(projected, SettingsAction.SelectChoice(SettingsControl.SleepTimer, "ThirtyMinutes"))
        assertEquals(projected, ignored)
        val sleepRow = rows(projected, SettingsCategory.Playback).single { it.control == SettingsControl.SleepTimer }
        assertEquals(SettingsControlInteraction.Passive, sleepRow.interaction)
        assertEquals("当前版本暂不支持", sleepRow.value)
    }

    @Test fun downloadQuality_isTruthfulPassiveAndCannotMutateDetachedState() {
        val initial = SettingsUiState(
            selectedCategory = SettingsCategory.DownloadsAndStorage,
            playWithOtherApps = false,
            downloadQuality = DownloadQualityPreference.High,
            pageLyricsFont = LyricFontChoice.SystemSerif,
            pageLyricsSize = LyricSizeLevel.VeryLarge,
        ).projectPlaybackQualityPreference(GlobalPlaybackQualityPreference.SQ)
        val row = rows(initial, SettingsCategory.DownloadsAndStorage)
            .single { it.control == SettingsControl.DownloadQuality }

        assertEquals(SettingsControlInteraction.Passive, row.interaction)
        assertEquals("当前版本暂不支持", row.value)
        assertTrue(row.supportingText?.contains("下载时") == true)
        assertTrue(row.supportingText?.contains("可用音质") == true)
        assertTrue(choiceOptionsFor(SettingsControl.DownloadQuality).isEmpty())
        assertEquals(null, selectedChoiceId(initial, SettingsControl.DownloadQuality))

        assertEquals(
            initial,
            updateSettingsState(
                initial,
                SettingsAction.SelectChoice(
                    SettingsControl.DownloadQuality,
                    DownloadQualityPreference.Standard.name,
                ),
            ),
        )
        val standardCompatibilityState = initial.copy(downloadQuality = DownloadQualityPreference.Standard)
        assertEquals(
            standardCompatibilityState,
            updateSettingsState(
                standardCompatibilityState,
                SettingsAction.SelectChoice(
                    SettingsControl.DownloadQuality,
                    DownloadQualityPreference.High.name,
                ),
            ),
        )
        assertEquals(
            initial,
            updateSettingsState(
                initial,
                SettingsAction.SelectChoice(SettingsControl.DownloadQuality, "SuperQuality"),
            ),
        )
    }

    @Test fun onlinePlaybackQuality_projectsOwnerStateAndRoutesEditsWithoutBecomingLocalAuthority() {
        val initial = SettingsUiState(downloadQuality = DownloadQualityPreference.High)
        val projected = initial.projectPlaybackQualityPreference(GlobalPlaybackQualityPreference.SQ)
        val row = rows(projected, SettingsCategory.Playback)
            .single { it.control == SettingsControl.OnlinePlaybackQuality }

        assertEquals(SettingsControlInteraction.Choice, SettingsControl.OnlinePlaybackQuality.interaction)
        assertEquals("无损 / SQ", row.value)
        assertEquals(GlobalPlaybackQualityPreference.SQ.name, selectedChoiceId(projected, SettingsControl.OnlinePlaybackQuality))
        assertEquals(GlobalPlaybackQualityPreference.entries.map { it.name }, choiceOptionsFor(SettingsControl.OnlinePlaybackQuality).map { it.id })
        assertTrue(choiceOptionsFor(SettingsControl.OnlinePlaybackQuality).all { it.available })
        assertEquals(DownloadQualityPreference.High, projected.downloadQuality)

        val edit = SettingsAction.SelectChoice(
            SettingsControl.OnlinePlaybackQuality,
            GlobalPlaybackQualityPreference.HiRes.name,
        )
        assertEquals(GlobalPlaybackQualityPreference.HiRes, edit.globalPlaybackQualityPreferenceEditOrNull())
        assertEquals(projected, updateSettingsState(projected, edit))
    }

    @Test fun settingsRootObservesDurableOwnerRatherThanSavingPlaybackQualityLocally() {
        val navSource = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        assertTrue(navSource.contains("GlobalPlaybackQualityPreferenceOwner.production"))
        assertTrue(navSource.contains("playbackQualityPreferenceOwner.preference.collectAsState()"))
        assertTrue(navSource.contains("projectPlaybackQualityPreference(globalPlaybackQualityPreference)"))
        assertTrue(navSource.contains("globalPlaybackQualityPreferenceEditOrNull()"))
    }

    @Test fun cacheClear_isPassiveUnavailableWithoutSeededFakeState() {
        val row = rows(SettingsUiState(), SettingsCategory.DownloadsAndStorage)
            .single { it.control == SettingsControl.ClearCache }
        assertEquals(SettingsControlInteraction.Passive, row.interaction)
        assertEquals("当前版本暂不支持", row.value)
    }

    @Test fun themeAndLanguage_areTruthfulPassivePresentation() {
        val initial = SettingsUiState()
        assertEquals(initial, updateSettingsState(initial,
            SettingsAction.SelectChoice(SettingsControl.ThemeStyle, "Dark")))
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.ThemeStyle.interaction)
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.Language.interaction)
        val rows = rows(initial, SettingsCategory.Personalization)
        assertEquals("浅色", rows.single { it.control == SettingsControl.ThemeStyle }.value)
        assertEquals("简体中文", rows.single { it.control == SettingsControl.Language }.value)
    }

    @Test fun playerAppearanceIsOwnerProjectedAndAppleCannotBeChosenBeforeRendererIsReady() {
        val state = SettingsUiState()
        val row = rows(state, SettingsCategory.Personalization)
            .single { it.control == SettingsControl.PlayerAppearance }
        assertEquals(SettingsControlInteraction.Choice, row.interaction)
        assertEquals("Samoyed Native", row.value)
        val choices = choiceOptionsFor(SettingsControl.PlayerAppearance)
        assertEquals(listOf(PlayerAppearance.Native.name, PlayerAppearance.AppleMusic.name), choices.map { it.id })
        assertTrue(choices[0].available)
        assertFalse(choices[1].available)
        assertTrue(
            choiceOptionsFor(SettingsControl.PlayerAppearance, PlayerAppearanceAvailability(applePadRendererReady = true))
                .last().available,
        )
        val appleAction = SettingsAction.SelectChoice(SettingsControl.PlayerAppearance, PlayerAppearance.AppleMusic.name)
        assertEquals(null, appleAction.playerAppearanceEditOrNull())
        assertEquals(
            PlayerAppearance.AppleMusic,
            appleAction.playerAppearanceEditOrNull(PlayerAppearanceAvailability(applePadRendererReady = true)),
        )
        assertEquals(state, updateSettingsState(state, appleAction))
        val projected = state.projectPlayerAppearance(PlayerAppearance.AppleMusic)
        assertEquals(PlayerAppearance.AppleMusic.name, selectedChoiceId(projected, SettingsControl.PlayerAppearance))
        assertEquals(
            PlayerAppearance.AppleMusic.label,
            rows(projected, SettingsCategory.Personalization)
                .single { it.control == SettingsControl.PlayerAppearance }.value,
        )
        val ready = state.projectPlayerAppearance(
            PlayerAppearance.AppleMusic,
            PlayerAppearanceAvailability(applePadRendererReady = true),
        )
        assertTrue(ready.applePadRendererReady)
        assertEquals(PlayerAppearance.AppleMusic, ready.playerAppearance)
    }

    @Test fun pageLyricsEditsAreDurableStoreEditsRatherThanDetachedLocalMutation() {
        assertEquals(7, LyricSizeLevel.entries.size)
        val initial = SettingsUiState()
        val fontAction = SettingsAction.SelectChoice(SettingsControl.PageLyricsFont, LyricFontChoice.SystemSans.name)
        assertEquals(LyricFontChoice.SystemSans, fontAction.pageLyricsFontEditOrNull())
        assertEquals(initial, updateSettingsState(initial, fontAction))
        val fontProjected = initial.projectPageLyricsTypography(
            PageLyricsTypographyPreference(LyricFontChoice.SystemSans, LyricSizeLevel.Standard),
        )
        assertEquals(LyricFontChoice.SystemSans, fontProjected.pageLyricsFont)
        val desktopFontIgnored = updateSettingsState(fontProjected,
            SettingsAction.SelectChoice(SettingsControl.DesktopLyricsFont, LyricFontChoice.SystemSerif.name))
        assertEquals(fontProjected, desktopFontIgnored)

        val sizeAction = SettingsAction.SelectChoice(SettingsControl.PageLyricsSize, LyricSizeLevel.Huge.name)
        assertEquals(LyricSizeLevel.Huge, sizeAction.pageLyricsSizeEditOrNull())
        assertEquals(desktopFontIgnored, updateSettingsState(desktopFontIgnored, sizeAction))
        val sizeProjected = desktopFontIgnored.projectPageLyricsTypography(
            PageLyricsTypographyPreference(LyricFontChoice.SystemSans, LyricSizeLevel.Huge),
        )
        val desktopSizeIgnored = updateSettingsState(sizeProjected,
            SettingsAction.SelectChoice(SettingsControl.DesktopLyricsSize, LyricSizeLevel.VeryLarge.name))
        assertEquals(sizeProjected, desktopSizeIgnored)
        assertEquals(
            PageLyricsTypographyPreference(LyricFontChoice.SystemSans, LyricSizeLevel.Huge),
            desktopSizeIgnored.pageLyricsTypography,
        )
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.DesktopLyricsFont.interaction)
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.DesktopLyricsSize.interaction)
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

    @Test fun unsupportedLyricsAndNotificationControls_doNotMutateState() {
        val initial = SettingsUiState()
        val controls = listOf(
            SettingsControl.AppNotificationStyle,
            SettingsControl.DesktopLyrics,
        )
        val changed = controls.fold(initial) { state, control ->
            updateSettingsState(state, SettingsAction.Toggle(control))
        }

        assertEquals(initial, changed)

        val rows = rows(SettingsUiState(), SettingsCategory.LyricsAndSystem)
        controls.forEach { control ->
            val row = rows.single { it.control == control }
            assertEquals(SettingsControlInteraction.Passive, row.interaction)
            assertEquals("当前版本暂不支持", row.value)
        }
    }

    @Test fun carBluetoothAndLockScreenLyrics_areDurableDefaultFalseToggles() {
        val initial = SettingsUiState()
        val rows = rows(initial, SettingsCategory.LyricsAndSystem)
        val carRow = rows.single { it.control == SettingsControl.CarBluetoothLyrics }
        val lockRow = rows.single { it.control == SettingsControl.LockScreenLyrics }
        assertEquals(SettingsControlInteraction.Toggle, carRow.interaction)
        assertEquals(SettingsControlInteraction.Toggle, lockRow.interaction)
        assertEquals(false, carRow.toggleValue)
        assertEquals(false, lockRow.toggleValue)

        val currentPref = com.wenking.samoyedmusic.playback.SystemLyricsPreference()
        val toggledCar = SettingsAction.Toggle(SettingsControl.CarBluetoothLyrics)
            .systemLyricsPreferenceEditOrNull(currentPref)
        val toggledLock = SettingsAction.Toggle(SettingsControl.LockScreenLyrics)
            .systemLyricsPreferenceEditOrNull(currentPref)
        assertEquals(true, toggledCar?.carBluetoothLyrics)
        assertEquals(false, toggledCar?.lockScreenLyrics)
        assertEquals(false, toggledLock?.carBluetoothLyrics)
        assertEquals(true, toggledLock?.lockScreenLyrics)
        assertEquals(
            true,
            initial.projectSystemLyricsPreference(requireNotNull(toggledCar)).carBluetoothLyrics,
        )
        assertEquals(
            true,
            initial.projectSystemLyricsPreference(requireNotNull(toggledLock)).lockScreenLyrics,
        )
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

    @Test fun settingsSaverPersistsOnlyTransientSelectedCategory() {
        val original = SettingsUiState(
            selectedCategory = SettingsCategory.LyricsAndSystem,
            playWithOtherApps = false,
            downloadQuality = DownloadQualityPreference.High,
            pageLyricsFont = LyricFontChoice.SystemSans,
            pageLyricsSize = LyricSizeLevel.VerySmall,
        ).projectPlaybackQualityPreference(GlobalPlaybackQualityPreference.HiRes)
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saved = with(SettingsUiStateSaver) { with(scope) { save(original) } }

        assertEquals(listOf("v2", SettingsCategory.LyricsAndSystem.name), saved)
        assertEquals(
            SettingsUiState(selectedCategory = SettingsCategory.LyricsAndSystem),
            SettingsUiStateSaver.restore(requireNotNull(saved)),
        )
    }

    @Test fun legacySavedPreferenceValuesCannotOverrideDurableProductionStores() {
        val legacySavedState = listOf<Any>(
            SettingsCategory.DownloadsAndStorage.ordinal,
            false,
            DownloadQualityPreference.High.ordinal,
            LyricFontChoice.SystemMonospace.ordinal,
            LyricSizeLevel.Huge.ordinal,
        )

        assertEquals(
            SettingsUiState(
                selectedCategory = SettingsCategory.Playback,
            ),
            SettingsUiStateSaver.restore(legacySavedState),
        )
    }

    @Test fun durableSettingsProjectionWinsAfterSaverReconstruction() {
        val restored = requireNotNull(SettingsUiStateSaver.restore(listOf(SettingsCategory.LyricsAndSystem.ordinal)))
        val projected = restored
            .projectPlaybackAudioPreference(PlaybackAudioPreference(playWithOtherApps = false))
            .projectPageLyricsTypography(
                PageLyricsTypographyPreference(LyricFontChoice.SystemSerif, LyricSizeLevel.VeryLarge),
            )
            .projectPlaybackQualityPreference(GlobalPlaybackQualityPreference.HiRes)

        assertFalse(projected.playWithOtherApps)
        assertEquals(LyricFontChoice.SystemSerif, projected.pageLyricsFont)
        assertEquals(LyricSizeLevel.VeryLarge, projected.pageLyricsSize)
        assertEquals(GlobalPlaybackQualityPreference.HiRes, projected.playbackQualityPreference)
    }

    @Test fun settingsRootLoadsAndPersistsExistingPageLyricsStoreAndProjectsItToPlayers() {
        val navSource = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()

        assertTrue(navSource.contains("PageLyricsPresentationPreferenceStore(context.applicationContext)"))
        assertTrue(navSource.contains("pageLyricsPresentationPreferenceStore.read()"))
        assertTrue(navSource.contains("pageLyricsPresentationPreferenceStore.setFont"))
        assertTrue(navSource.contains("pageLyricsPresentationPreferenceStore.setSize"))
        assertTrue(navSource.contains("projectPageLyricsTypography(pageLyricsTypography)"))
        assertTrue(navSource.contains("lyricTypography = projectedSettingsUiState.pageLyricsTypography"))
        assertFalse(navSource.contains("lyricTypography = settingsUiState.pageLyricsTypography"))
        assertTrue(PageLyricsPresentationPreferenceStore::class.java.name.isNotBlank())
    }

    @Test fun downloadLocationReportsPublishedMediaStorePathAndGlobalDownloadQualityStaysPassive() {
        val rows = rows(SettingsUiState(), SettingsCategory.DownloadsAndStorage)
        val location = rows.single { it.control == SettingsControl.DownloadLocation }
        val quality = rows.single { it.control == SettingsControl.DownloadQuality }

        assertEquals("Music/Samoyed Music/Downloads", location.value)
        assertTrue(location.supportingText?.contains("系统媒体库") == true)
        assertTrue(location.supportingText?.contains("临时") == true)
        assertTrue(location.supportingText?.contains("不可更改") == true)
        assertEquals(SettingsControlInteraction.Passive, quality.interaction)
        assertTrue(choiceOptionsFor(SettingsControl.DownloadQuality).isEmpty())
    }

    @Test fun downloadQualityPassiveSettingsPath_hasNoDownloadRuntimeOrRootDependency() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/settings").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        listOf(
            "KugouDownloadSourceRepository",
            "ProductionDownloadRootViewModel",
            "ProductionDownloadRootController",
            "ManagedDownloadCoordinator",
            "KcpNavHost",
            "PlaybackService",
        ).forEach { forbiddenDependency ->
            assertFalse(source.contains(forbiddenDependency))
        }
    }

    @Test fun versionAndMessagesArePassiveWhileGithubAndUpdateCheckAreInteractive() {
        val interactive = setOf(SettingsControl.AccountBinding, SettingsControl.CheckForUpdates,
            SettingsControl.Changelog, SettingsControl.Disclaimer, SettingsControl.ProjectSource,
            SettingsControl.PrivacyPolicy)
        interactive.forEach { assertEquals(SettingsControlInteraction.Navigation, it.interaction) }
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.MessageCenter.interaction)
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.VersionInformation.interaction)
        assertEquals("1.0.0", (settingsContentFor(SettingsUiState(), SettingsCategory.About) as SettingsPanelContent.Rows)
            .rows.single { it.control == SettingsControl.VersionInformation }.value)
        assertFalse(SettingsControl.entries.any { it.title in setOf("版本与更新", "应用内更新") })
    }

    @Test fun passiveAndInteractiveRows_haveExplicitBehavior() {
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.DownloadLocation.interaction)
        assertEquals(SettingsControlInteraction.Passive, SettingsControl.Language.interaction)
        SettingsCategory.entries.forEach { category ->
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

    @Test fun defaultMusicService_projectsDurableOwnerAndUsesProductLabels() {
        val standard = SettingsUiState().projectDefaultMusicService(KugouBackend.STANDARD)
        val lite = SettingsUiState().projectDefaultMusicService(KugouBackend.LITE)
        val standardRow = rows(standard, SettingsCategory.MusicService).single()
        val liteRow = rows(lite, SettingsCategory.MusicService).single()

        assertEquals(SettingsControl.DefaultMusicService, standardRow.control)
        assertEquals("酷狗音乐", standardRow.value)
        assertEquals("酷狗概念版", liteRow.value)
        assertEquals(
            listOf("酷狗音乐", "酷狗概念版"),
            choiceOptionsFor(SettingsControl.DefaultMusicService).map { it.label },
        )
        assertEquals(
            KugouBackend.LITE,
            SettingsAction.SelectChoice(
                SettingsControl.DefaultMusicService,
                KugouBackend.LITE.name,
            ).defaultMusicServiceBackendEditOrNull(),
        )
    }

    @Test fun legacySettingsCategoryOrdinalsRestoreAgainstFrozenPrePre5rOrder() {
        val expected = listOf(
            SettingsCategory.Playback,
            SettingsCategory.SoundEffects,
            SettingsCategory.DownloadsAndStorage,
            SettingsCategory.Personalization,
            SettingsCategory.LyricsAndSystem,
            SettingsCategory.AccountAndPrivacy,
            SettingsCategory.About,
        )
        expected.forEachIndexed { legacyOrdinal, category ->
            assertEquals(category, SettingsUiStateSaver.restore(listOf(legacyOrdinal))?.selectedCategory)
        }
        SettingsCategory.entries.forEach { category ->
            assertEquals(
                category,
                SettingsUiStateSaver.restore(listOf("v2", category.name))?.selectedCategory,
            )
        }
    }

    @Test fun malformedSettingsSaverShapesFailClosedToPlayback() {
        val malformed = listOf(
            listOf<Any>(3, "invalid"),
            listOf<Any>(3, 4),
            listOf<Any>("v2"),
            listOf<Any>("v2", "UnknownCategory"),
            listOf<Any>("v3", SettingsCategory.Personalization.name),
            listOf<Any>("v2", SettingsCategory.Personalization.name, "extra"),
            emptyList(),
        )

        malformed.forEach { payload ->
            assertEquals(
                SettingsCategory.Playback,
                SettingsUiStateSaver.restore(payload)?.selectedCategory,
            )
        }
    }

    private fun titles(state: SettingsUiState, category: SettingsCategory): List<String> =
        rows(state, category).map { it.title }

    private fun rows(state: SettingsUiState, category: SettingsCategory): List<SettingsRowUiModel> =
        (settingsContentFor(state, category) as SettingsPanelContent.Rows).rows
}
