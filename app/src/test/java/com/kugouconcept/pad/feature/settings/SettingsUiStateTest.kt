package com.kugouconcept.pad.feature.settings

import com.kugouconcept.pad.core.navigation.AppDestination
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUiStateTest {
    @Test
    fun categories_matchFrozenArtworkOrder() {
        assertEquals(
            listOf(
                "播放",
                "音效",
                "下载与存储",
                "个性化",
                "歌词与系统",
                "账户与隐私",
                "关于",
            ),
            SettingsCategory.frozenOrder.map(SettingsCategory::label),
        )
    }

    @Test
    fun everyCategory_hasIntentionalRenderableContent() {
        val state = SettingsUiState()

        SettingsCategory.frozenOrder.forEach { category ->
            when (val content = settingsContentFor(state, category)) {
                is SettingsPanelContent.Rows -> assertTrue(
                    "${category.label} must not render an empty row list",
                    content.rows.isNotEmpty(),
                )

                is SettingsPanelContent.Deferred -> {
                    assertTrue(content.title.isNotBlank())
                    assertTrue(content.message.isNotBlank())
                }
            }
        }
    }

    @Test
    fun categories_exposeOnlyTheFinalContentContract() {
        val state = SettingsUiState()

        assertEquals(
            listOf("与其它应用同时播放", "定时关闭"),
            rowsFor(state, SettingsCategory.Playback).map(SettingsRowUiModel::title),
        )
        assertEquals(
            listOf("下载音质", "下载位置", "清除缓存"),
            rowsFor(state, SettingsCategory.DownloadsAndStorage)
                .map(SettingsRowUiModel::title),
        )
        assertEquals(
            listOf("主题风格"),
            rowsFor(state, SettingsCategory.Personalization).map(SettingsRowUiModel::title),
        )
        assertEquals(
            listOf("使用 App 通知栏样式", "车载蓝牙歌词", "桌面歌词", "锁屏歌词", "状态栏歌词"),
            rowsFor(state, SettingsCategory.LyricsAndSystem).map(SettingsRowUiModel::title),
        )
        assertEquals(
            listOf("账号和绑定设置", "隐私设置", "应用权限说明", "个人信息收集清单", "第三方共享及 SDK 清单"),
            rowsFor(state, SettingsCategory.AccountAndPrivacy).map(SettingsRowUiModel::title),
        )
        assertEquals(
            listOf("关于酷狗概念版", "版本信息", "用户协议", "隐私政策"),
            rowsFor(state, SettingsCategory.About).map(SettingsRowUiModel::title),
        )
        assertFalse(SettingsControl.entries.any { it.title == "播放设置" })
    }

    @Test
    fun soundEffects_isIntentionallyDeferredInsteadOfBlank() {
        val content = settingsContentFor(SettingsUiState(), SettingsCategory.SoundEffects)

        assertTrue(content is SettingsPanelContent.Deferred)
        content as SettingsPanelContent.Deferred
        assertEquals("音效功能将在后续版本提供", content.title)
        assertEquals("当前版本专注基础播放体验", content.message)
    }

    @Test
    fun categorySwitching_preservesRouteAndPreferenceState() {
        val changedPreferences = updateSettingsState(
            updateSettingsState(
                SettingsUiState(),
                SettingsAction.ActivateControl(SettingsControl.PlayWithOtherApps),
            ),
            SettingsAction.ActivateControl(SettingsControl.SleepTimer),
        )
        val switched = updateSettingsState(
            changedPreferences,
            SettingsAction.SelectCategory(SettingsCategory.AccountAndPrivacy),
        )

        assertEquals(SettingsCategory.AccountAndPrivacy, switched.selectedCategory)
        assertFalse(switched.playWithOtherApps)
        assertEquals(FakeSleepTimer.ThirtyMinutes, switched.sleepTimer)
        assertSame(AppDestination.Settings, AppDestination.fromRoute("settings"))
        assertFalse(AppDestination.Settings.isTopLevel)
        SettingsCategory.frozenOrder.forEach { category ->
            assertEquals(
                "Category ${category.name} must not create a deep route",
                null,
                AppDestination.fromRoute("settings/${category.name.lowercase()}"),
            )
        }
    }

    @Test
    fun fakeControls_updateDeterministically() {
        val initial = SettingsUiState()
        val changed = listOf(
            SettingsControl.PlayWithOtherApps,
            SettingsControl.SleepTimer,
            SettingsControl.DownloadQuality,
            SettingsControl.ClearCache,
            SettingsControl.AppNotificationStyle,
            SettingsControl.CarBluetoothLyrics,
            SettingsControl.DesktopLyrics,
            SettingsControl.LockScreenLyrics,
        ).fold(initial) { state, control ->
            updateSettingsState(state, SettingsAction.ActivateControl(control))
        }

        assertFalse(changed.playWithOtherApps)
        assertEquals(FakeSleepTimer.ThirtyMinutes, changed.sleepTimer)
        assertEquals(FakeDownloadQuality.High, changed.downloadQuality)
        assertEquals(0L, changed.cacheBytes)
        assertFalse(changed.useAppNotificationStyle)
        assertTrue(changed.carBluetoothLyrics)
        assertTrue(changed.desktopLyrics)
        assertFalse(changed.lockScreenLyrics)
        assertEquals("0 B", formatFakeCacheSize(changed.cacheBytes))
    }

    @Test
    fun passiveControls_doNotMutateFakeState() {
        val initial = SettingsUiState()
        SettingsControl.entries
            .filter { it.interaction == SettingsControlInteraction.Passive }
            .forEach { control ->
                assertEquals(
                    initial,
                    updateSettingsState(initial, SettingsAction.ActivateControl(control)),
                )
            }
    }

    @Test
    fun settingsFeatureDoesNotOwnAMiniPlayer() {
        val settingsDirectory = File(
            "src/main/java/com/kugouconcept/pad/feature/settings",
        )
        assertTrue(settingsDirectory.isDirectory)
        val settingsSource = settingsDirectory.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }

        assertFalse(settingsSource.contains("CanonicalMiniPlayer"))
        assertFalse(settingsSource.contains("fun MiniPlayer"))
    }

    private fun rowsFor(
        state: SettingsUiState,
        category: SettingsCategory,
    ): List<SettingsRowUiModel> {
        val content = settingsContentFor(state, category)
        assertTrue(content is SettingsPanelContent.Rows)
        return (content as SettingsPanelContent.Rows).rows
    }
}
