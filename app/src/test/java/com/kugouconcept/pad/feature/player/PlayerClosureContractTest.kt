package com.kugouconcept.pad.feature.player

import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.feature.settings.LyricFontChoice
import com.kugouconcept.pad.feature.settings.LyricSizeLevel
import com.kugouconcept.pad.feature.settings.SettingsUiState
import com.kugouconcept.pad.feature.settings.pageLyricsTypography
import com.kugouconcept.pad.feature.settings.SettingsAction
import com.kugouconcept.pad.feature.settings.SettingsControl
import com.kugouconcept.pad.feature.settings.updateSettingsState
import com.kugouconcept.pad.feature.localmusic.Stage1DownloadLibraryState
import com.kugouconcept.pad.feature.playlist.PlaylistAddCoordinator
import com.kugouconcept.pad.feature.playlist.PlaylistAddRequest
import com.kugouconcept.pad.feature.playlist.defaultStage1PlaylistLibraryState
import com.kugouconcept.pad.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlayerClosureContractTest {
    @Test
    fun responsivePolicies_closeNarrowStandardAndImmersiveLineCounts() {
        assertEquals(PlayerLayoutMode.Stacked, playerLayoutMode(768f))
        assertEquals(PlayerLayoutMode.TwoPane, playerLayoutMode(1_280f))
        assertEquals(3, standardLyricPreviewLineCount(PlayerLayoutMode.Stacked, 640f))
        assertEquals(5, standardLyricPreviewLineCount(PlayerLayoutMode.Stacked, 1_024f))
        assertEquals(5, standardLyricPreviewLineCount(PlayerLayoutMode.TwoPane, 720f))
        assertEquals(5, immersiveVisibleLyricLineCount(PlayerLayoutMode.Stacked, 1_024f))
        assertEquals(7, immersiveVisibleLyricLineCount(PlayerLayoutMode.TwoPane, 900f))
    }

    @Test
    fun controlsStayInExactFrozenOrderWithPlayPauseAtVisualCenter() {
        assertEquals(
            listOf(
                PlayerControl.Repeat,
                PlayerControl.Previous,
                PlayerControl.PlayPause,
                PlayerControl.Next,
                PlayerControl.Favorite,
                PlayerControl.Queue,
            ),
            frozenPlayerControlOrder,
        )
        assertEquals(2, frozenPlayerControlOrder.indexOf(PlayerControl.PlayPause))
    }

    @Test
    fun standardAndImmersiveNavigationDoesNotMutateRootPlayback() {
        val player = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 2,
            initialPositionMs = 81_000L,
            initiallyPlaying = true,
        )
        val before = player.state

        assertEquals(PlayerNavigationTarget.PreviousAppRoute, playerBackTarget(PlayerSurface.Standard))
        assertEquals(PlayerNavigationTarget.StandardPlayer, playerBackTarget(PlayerSurface.ImmersiveLyrics))
        assertEquals(PlayerNavigationTarget.PreviousAppRoute, playerDownSwipeTarget(PlayerSurface.Standard))
        assertEquals(PlayerNavigationTarget.PreviousAppRoute, playerDownSwipeTarget(PlayerSurface.ImmersiveLyrics))
        assertEquals(before, player.state)
        assertSame(before.queue[before.currentQueueIndex], player.state.currentSong)
    }

    @Test
    fun rootSeekChangesOnlyPositionAndKeepsQueueSongModeAndPlayPause() {
        val player = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 1,
            initialPositionMs = 58_000L,
            initiallyPlaying = true,
        )
        val before = player.state

        player.seekTo(84_000L)

        assertEquals(84_000L, player.state.currentPositionMs)
        assertSame(before.queue, player.state.queue)
        assertSame(before.currentSong, player.state.currentSong)
        assertEquals(before.currentQueueIndex, player.state.currentQueueIndex)
        assertEquals(before.repeatMode, player.state.repeatMode)
        assertEquals(before.isPlaying, player.state.isPlaying)
    }

    @Test
    fun pageTypographyIsSharedWhileDesktopTypographyDoesNotAffectPlayerPreference() {
        val state = SettingsUiState(
            pageLyricsFont = LyricFontChoice.SystemSerif,
            pageLyricsSize = LyricSizeLevel.Huge,
            desktopLyricsFont = LyricFontChoice.SystemMonospace,
            desktopLyricsSize = LyricSizeLevel.Tiny,
        )

        assertEquals(LyricFontChoice.SystemSerif, state.pageLyricsTypography.font)
        assertEquals(LyricSizeLevel.Huge, state.pageLyricsTypography.size)
        assertEquals(1.36f, state.pageLyricsTypography.sizeScale)

        val navSource = File("src/main/java/com/kugouconcept/pad/core/navigation/KcpNavHost.kt").readText()
        assertEquals(2, Regex("lyricTypography = settingsUiState.pageLyricsTypography").findAll(navSource).count())
        assertFalse(navSource.contains("desktopLyricsTypography"))
    }

    @Test
    fun typographyAndRootMembershipMutationsDoNotReplacePlaybackQueueOrPosition() {
        val song = FakeMusicData.songs.first()
        val player = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 0,
            initialPositionMs = 92_000L,
            initiallyPlaying = true,
        )
        val before = player.state
        val favorites = FakeFavoriteUiState()
        val downloads = Stage1DownloadLibraryState(emptyList())
        val playlists = defaultStage1PlaylistLibraryState()
        val addCoordinator = PlaylistAddCoordinator(playlists)

        favorites.toggle(song)
        downloads.completeDownload(song)
        addCoordinator.open(PlaylistAddRequest.single(song))
        val targetId = addCoordinator.targets.first { it.existingMembership.name != "All" }.playlist.id
        addCoordinator.toggleTarget(targetId)
        addCoordinator.submit()
        val typographyChanged = updateSettingsState(
            SettingsUiState(),
            SettingsAction.SelectChoice(SettingsControl.PageLyricsSize, LyricSizeLevel.VeryLarge.name),
        )

        assertTrue(favorites.isFavorite(song.id))
        assertTrue(downloads.isDownloaded(song.id))
        assertTrue(playlists.songs(targetId).any { it.id == song.id })
        assertEquals(LyricSizeLevel.VeryLarge, typographyChanged.pageLyricsTypography.size)
        assertSame(before.queue, player.state.queue)
        assertSame(before.currentSong, player.state.currentSong)
        assertEquals(before.currentPositionMs, player.state.currentPositionMs)
        assertEquals(before.isPlaying, player.state.isPlaying)
    }

    @Test
    fun dismissGestureAcceptsOnlyDeliberateDownwardSafeRegionMotion() {
        assertTrue(isSafePlayerDismissDrag(horizontalDp = 12f, verticalDp = 90f))
        assertFalse(isSafePlayerDismissDrag(horizontalDp = 70f, verticalDp = 80f))
        assertFalse(isSafePlayerDismissDrag(horizontalDp = 0f, verticalDp = -90f))

        val components = File("src/main/java/com/kugouconcept/pad/feature/player/StandardPlayerComponents.kt").readText()
        val immersive = File("src/main/java/com/kugouconcept/pad/feature/player/ImmersiveLyricsScreen.kt").readText()
        assertTrue(components.contains("SafePlayerDismissHandle"))
        assertTrue(immersive.contains("NestedScrollSource.UserInput"))
        assertTrue(immersive.contains(".nestedScroll(browseConnection)"))
    }

    @Test
    fun productionPlayerSourcesDoNotIntroduceDuplicateOwnerOrDeveloperUiWording() {
        val source = File("src/main/java/com/kugouconcept/pad/feature/player").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }
        listOf("PlayerState2", "ImmersivePlayerState", "LyricsPlayerController").forEach { forbidden ->
            assertFalse(source.contains(forbidden))
        }
        val quotedStrings = Regex("\\\"([^\\\"]*)\\\"").findAll(source).map { it.groupValues[1] }
        assertFalse(quotedStrings.any { "Fake" in it || "Mock" in it || "Stage1 Fake State" in it })
    }
}
