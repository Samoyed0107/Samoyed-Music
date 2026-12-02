package com.wenking.samoyedmusic.feature.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsProductionizationContractTest {
    private val passiveControls = setOf(
        SettingsControl.SleepTimer,
        SettingsControl.ClearCache,
        SettingsControl.ThemeStyle,
        SettingsControl.Language,
        SettingsControl.AppNotificationStyle,
        SettingsControl.DesktopLyrics,
        SettingsControl.StatusBarLyrics,
        SettingsControl.DesktopLyricsFont,
        SettingsControl.DesktopLyricsSize,
        SettingsControl.MessageCenter,
        SettingsControl.VersionInformation,
    )

    @Test
    fun everyVisibleRowHasFrozenSemanticsAndUnsupportedRowsArePassive() {
        val visibleRows = SettingsCategory.entries.flatMap { category ->
            when (val content = settingsContentFor(SettingsUiState(), category)) {
                is SettingsPanelContent.Rows -> content.rows
                is SettingsPanelContent.Deferred -> emptyList()
            }
        }
        assertEquals(
            SettingsControl.entries.toSet() - setOf(
                SettingsControl.PrivacySettings,
                SettingsControl.PermissionExplanation,
                SettingsControl.PersonalInformationCollection,
                SettingsControl.ThirdPartySdkSharing,
                SettingsControl.SimplifiedPrivacy,
            ),
            visibleRows.map { it.control }.toSet(),
        )

        passiveControls.forEach { control ->
            val row = visibleRows.single { it.control == control }
            assertEquals(SettingsControlInteraction.Passive, row.interaction)
            assertNull(row.toggleValue)
        }
    }

    @Test
    fun unsupportedActionsCannotMutateSettingsUiState() {
        val initial = SettingsUiState()
        passiveControls.forEach { control ->
            assertEquals(initial, updateSettingsState(initial, SettingsAction.Toggle(control)))
            assertEquals(initial, updateSettingsState(initial, SettingsAction.SelectChoice(control, "anything")))
        }
    }

    @Test
    fun passiveRowsDoNotRenderSwitchChoiceActionOrNavigationAffordances() {
        passiveControls.forEach { control ->
            assertEquals(SettingsControlInteraction.Passive, control.interaction)
        }
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/settings/SettingsModels.kt").readText()
        val renderer = File("src/main/java/com/wenking/samoyedmusic/feature/settings/SettingsComponents.kt").readText()
        assertFalse(source.contains("128L * 1024L * 1024L"))
        assertFalse(source.contains("CacheClearState"))
        assertFalse(source.contains("SleepTimerOption"))
        assertTrue(renderer.contains("SettingsControlInteraction.Passive -> Modifier"))
        assertTrue(renderer.contains("SettingsControlInteraction.Passive -> Unit"))
    }

    @Test
    fun currentUnavailableRowsTellTheTruth() {
        val playback = rows(SettingsCategory.Playback)
        assertEquals("当前版本暂不支持", playback.single { it.control == SettingsControl.SleepTimer }.value)

        val storage = rows(SettingsCategory.DownloadsAndStorage)
        assertEquals("当前版本暂不支持", storage.single { it.control == SettingsControl.ClearCache }.value)

        val personalization = rows(SettingsCategory.Personalization)
        assertEquals("浅色", personalization.single { it.control == SettingsControl.ThemeStyle }.value)

        val lyrics = rows(SettingsCategory.LyricsAndSystem)
        listOf(
            SettingsControl.AppNotificationStyle,
            SettingsControl.DesktopLyrics,
            SettingsControl.StatusBarLyrics,
            SettingsControl.DesktopLyricsFont,
            SettingsControl.DesktopLyricsSize,
        ).forEach { control ->
            assertEquals("当前版本暂不支持", lyrics.single { it.control == control }.value)
        }
        listOf(
            SettingsControl.CarBluetoothLyrics,
            SettingsControl.LockScreenLyrics,
        ).forEach { control ->
            val row = lyrics.single { it.control == control }
            assertEquals(SettingsControlInteraction.Toggle, row.interaction)
            assertEquals(false, row.toggleValue)
        }
    }

    @Test
    fun projectSourcePresentationOnlyEnablesExplicitApprovedPublicGithubUrl() {
        listOf(null, "", "   ", "not a url", "http://github.com/example/repo", "https://example.com/repo")
            .forEach { candidate ->
                val presentation = projectSourcePresentation(candidate)
                assertFalse(presentation.actionEnabled)
                assertNull(presentation.publicUrl)
                assertEquals("未配置公开项目地址", presentation.value)
            }

        val enabled = projectSourcePresentation(" https://github.com/example/samoyed-music ")
        assertTrue(enabled.actionEnabled)
        assertEquals("https://github.com/example/samoyed-music", enabled.publicUrl)
        assertEquals("GitHub", enabled.value)
    }

    @Test
    fun settingsNeverInferProjectUrlFromDeveloperGitMetadata() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/settings").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        assertFalse(source.contains(".git/config"))
        assertFalse(source.contains("git remote"))
        assertFalse(source.contains("ProcessBuilder"))
    }

    @Test
    fun cachePresentationHasNoDeletionAuthorityReferences() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/settings").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        listOf(
            "ProductionDownloadRootViewModel",
            "PlaybackHistoryRepository",
            "ProductionAuthRootViewModel",
            "LocalImportMembershipRepository",
            "deleteRecursively(",
            "Files.delete(",
            ".delete()",
        ).forEach { forbidden -> assertFalse("forbidden cache/delete authority: $forbidden", source.contains(forbidden)) }
    }

    private fun rows(category: SettingsCategory): List<SettingsRowUiModel> =
        (settingsContentFor(SettingsUiState(), category) as SettingsPanelContent.Rows).rows
}
