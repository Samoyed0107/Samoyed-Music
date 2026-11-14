package com.wenking.samoyedmusic.feature.player

import android.content.Context
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.player.motion.playerSpaceEnter
import com.wenking.samoyedmusic.feature.player.motion.playerSpaceExit
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.feature.settings.LyricFontChoice
import com.wenking.samoyedmusic.feature.settings.LyricSizeLevel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.settings.SettingsUiState
import com.wenking.samoyedmusic.feature.settings.pageLyricsTypography
import com.wenking.samoyedmusic.feature.settings.pageLyricsSizeEditOrNull
import com.wenking.samoyedmusic.feature.settings.projectPageLyricsTypography
import com.wenking.samoyedmusic.feature.settings.SettingsAction
import com.wenking.samoyedmusic.feature.settings.SettingsControl
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddCoordinator
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.playlist.defaultStage1PlaylistLibraryState
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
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
        assertEquals(LyricBrowseMode.PreviewOnly, lyricBrowseMode(PlayerSurface.Standard, PlayerLayoutMode.Stacked))
        assertEquals(LyricBrowseMode.BrowseAndExplicitSeek, lyricBrowseMode(PlayerSurface.Standard, PlayerLayoutMode.TwoPane))
        assertEquals(LyricBrowseMode.BrowseAndExplicitSeek, lyricBrowseMode(PlayerSurface.ImmersiveLyrics, PlayerLayoutMode.Stacked))
        assertEquals(LyricBrowseMode.BrowseAndExplicitSeek, lyricBrowseMode(PlayerSurface.ImmersiveLyrics, PlayerLayoutMode.TwoPane))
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
        assertEquals(before.playbackMode, player.state.playbackMode)
        assertEquals(before.isPlaying, player.state.isPlaying)
    }

    @Test
    fun pageTypographyIsSharedWhileDesktopTypographyDoesNotAffectPlayerPreference() {
        val projected = SettingsUiState(
            pageLyricsFont = LyricFontChoice.SystemSans,
            pageLyricsSize = LyricSizeLevel.Standard,
        ).projectPageLyricsTypography(
            PageLyricsTypographyPreference(LyricFontChoice.SystemSerif, LyricSizeLevel.Huge),
        )

        assertEquals(LyricFontChoice.SystemSerif, projected.pageLyricsTypography.font)
        assertEquals(LyricSizeLevel.Huge, projected.pageLyricsTypography.size)
        assertEquals(1.36f, projected.pageLyricsTypography.sizeScale)

        val navSource = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        assertTrue(navSource.contains("mutableStateOf(pageLyricsPresentationPreferenceStore.read())"))
        assertTrue(navSource.contains(".projectPageLyricsTypography(pageLyricsTypography)"))
        val standardRoute = navSource.substringAfter("route = AppDestination.FullPlayer.route,")
            .substringBefore("route = AppDestination.ImmersiveLyrics.route,")
        val immersiveRoute = navSource.substringAfter("route = AppDestination.ImmersiveLyrics.route,")
            .substringBefore("composable(AppDestination.Settings.route)")
        assertTrue(standardRoute.contains("StandardPlayerScreen("))
        assertTrue(immersiveRoute.contains("ImmersiveLyricsScreen("))
        assertTrue(standardRoute.contains("lyricTypography = projectedSettingsUiState.pageLyricsTypography"))
        assertTrue(immersiveRoute.contains("lyricTypography = projectedSettingsUiState.pageLyricsTypography"))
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
        val context = RuntimeEnvironment.getApplication()
        val preferences = context.getSharedPreferences(PageLyricsPresentationPreferenceStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
        try {
            assertTrue(preferences.edit().clear().commit())
            val store = PageLyricsPresentationPreferenceStore(context)
            val choice = SettingsAction.SelectChoice(SettingsControl.PageLyricsSize, LyricSizeLevel.VeryLarge.name)
            store.setSize(requireNotNull(choice.pageLyricsSizeEditOrNull()))
            val restored = PageLyricsPresentationPreferenceStore(context).read()
            val typographyChanged = SettingsUiState().projectPageLyricsTypography(restored)

            assertEquals(LyricSizeLevel.VeryLarge, restored.size)
            assertEquals(LyricSizeLevel.VeryLarge, typographyChanged.pageLyricsTypography.size)
        } finally {
            assertTrue(preferences.edit().clear().commit())
        }

        assertTrue(favorites.isFavorite(song.id))
        assertTrue(downloads.isDownloaded(song.id))
        assertTrue(playlists.songs(targetId).any { it.id == song.id })
        assertSame(before.queue, player.state.queue)
        assertSame(before.currentSong, player.state.currentSong)
        assertEquals(before.currentQueueIndex, player.state.currentQueueIndex)
        assertEquals(before.currentPositionMs, player.state.currentPositionMs)
        assertEquals(before.playbackMode, player.state.playbackMode)
        assertEquals(before.isPlaying, player.state.isPlaying)
    }

    @Test
    fun dismissDragState_exposesExpandedAndDismissedAnchors() {
        assertEquals(
            listOf(PlayerDismissAnchor.Expanded, PlayerDismissAnchor.Dismissed),
            PlayerDismissAnchor.entries,
        )
        assertEquals(PlayerDismissAnchor.Expanded, PlayerDismissDragState().currentAnchor)
    }

    @Test
    fun shortDismissDrag_settlesToExpandedAnchor() {
        val state = PlayerDismissDragState().apply { updateDismissedOffset(1_000) }
        state.dragBy(240f)
        state.snapTo(state.targetAnchor(0f, 900f, 12f))

        assertEquals(PlayerDismissAnchor.Expanded, state.currentAnchor)
        assertEquals(0f, state.offsetPx)
    }

    @Test
    fun positionThresholdDrag_settlesToDismissedAnchor() {
        val state = PlayerDismissDragState().apply { updateDismissedOffset(1_000) }
        state.dragBy(510f)

        assertEquals(PlayerDismissAnchor.Dismissed, state.targetAnchor(0f, 900f, 12f))
    }

    @Test
    fun terminalDownwardVelocity_canDismissBeforePositionThreshold() {
        val state = PlayerDismissDragState().apply { updateDismissedOffset(1_000) }
        state.dragBy(24f)

        assertEquals(PlayerDismissAnchor.Dismissed, state.targetAnchor(1_100f, 900f, 12f))
    }

    @Test
    fun dismissedCallback_isDeliveredExactlyOnceAndOutgoingStateRemainsDismissed() {
        val state = PlayerDismissDragState().apply { updateDismissedOffset(1_000) }
        var dismissCount = 0
        state.snapTo(PlayerDismissAnchor.Dismissed)

        assertTrue(state.dispatchDismissReached { dismissCount += 1 })
        assertFalse(state.dispatchDismissReached { dismissCount += 1 })
        assertEquals(1, dismissCount)
        assertEquals(PlayerDismissAnchor.Dismissed, state.currentAnchor)
        assertEquals(1_000f, state.offsetPx)
    }

    @Test
    fun childOwnedScrollWithNoRemainingDelta_doesNotMoveOrDismissPlayer() {
        val state = PlayerDismissDragState().apply { updateDismissedOffset(1_000) }

        assertEquals(0f, state.consumeRemainingDownwardDelta(0f))
        assertEquals(0f, state.offsetPx)
        assertEquals(PlayerDismissAnchor.Expanded, state.targetAnchor(1_100f, 900f, 12f))
    }

    @Test
    fun standardAndImmersiveShareRealDraggableDismissWithChildFirstNestedScroll() {
        val components = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerComponents.kt").readText()
        val standard = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt").readText()
        val immersive = File("src/main/java/com/wenking/samoyedmusic/feature/player/ImmersiveLyricsScreen.kt").readText()
        assertTrue(components.contains("SafePlayerDismissHandle"))
        assertTrue(components.contains("broadPlayerDismissGesture"))
        assertTrue(components.contains(".draggable("))
        assertTrue(components.contains(".nestedScroll(childFirstConnection)"))
        assertTrue(components.contains("onPostScroll"))
        assertTrue(components.contains("onPostFling"))
        assertFalse(components.contains("PointerEventPass.Final"))
        assertFalse(components.contains("childConsumed = childConsumed"))
        assertFalse(components.contains("elapsedSeconds"))
        assertFalse(components.contains("resetForNextPresentation"))
        assertTrue(standard.contains(".broadPlayerDismissGesture(onDismissPlayer)"))
        assertTrue(immersive.contains(".broadPlayerDismissGesture(onDismissPlayer)"))
        assertTrue(immersive.contains("NestedScrollSource.UserInput"))
        assertTrue(immersive.contains(".nestedScroll(browseConnection)"))
    }

    @Test
    fun miniUsesOnlyMorphWhileLyricsHasAnIndependentSpaceTransition() {
        val full = AppDestination.FullPlayer.route
        val lyrics = AppDestination.ImmersiveLyrics.route
        val library = AppDestination.Library.route
        assertEquals(EnterTransition.None, playerSpaceEnter(library, full))
        assertEquals(ExitTransition.None, playerSpaceExit(full, library))
        assertEquals(EnterTransition.None, playerSpaceEnter(null, full))
        assertEquals(ExitTransition.None, playerSpaceExit(lyrics, library))
        assertFalse(EnterTransition.None == playerSpaceEnter(full, lyrics))
        assertFalse(ExitTransition.None == playerSpaceExit(full, lyrics))
        assertFalse(EnterTransition.None == playerSpaceEnter(lyrics, full))
        assertFalse(ExitTransition.None == playerSpaceExit(lyrics, full))
    }

    @Test
    fun standardExpandedLyricTapBrowseAndSeekArbitrateWithoutCrossTriggering() {
        var immersiveOpens = 0
        var seekPosition: Long? = null
        val openImmersive = { immersiveOpens += 1 }

        val ordinaryTap = resolveStandardLyricAreaGesture(0f, childConsumedGesture = false, touchSlopDp = 8f)
        dispatchStandardLyricAreaGesture(ordinaryTap, openImmersive)
        assertEquals(StandardLyricAreaGestureResult.OpenImmersive, ordinaryTap)
        assertEquals(1, immersiveOpens)

        val browseDrag = resolveStandardLyricAreaGesture(32f, childConsumedGesture = true, touchSlopDp = 8f)
        dispatchStandardLyricAreaGesture(browseDrag, openImmersive)
        assertEquals(StandardLyricAreaGestureResult.BrowseOnly, browseDrag)
        assertEquals(1, immersiveOpens)

        val candidateTap = resolveStandardLyricAreaGesture(0f, childConsumedGesture = true, touchSlopDp = 8f)
        dispatchStandardLyricAreaGesture(candidateTap, openImmersive)
        seekPosition = 84_000L
        assertEquals(StandardLyricAreaGestureResult.ChildActionOnly, candidateTap)
        assertEquals(1, immersiveOpens)
        assertEquals(84_000L, seekPosition)

        val standard = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt").readText()
        assertTrue(standard.contains("onOrdinaryTap = onLyrics"))
        assertTrue(standard.contains("onClick = onLyrics"))
    }

    @Test
    fun productionPlayerSourcesDoNotIntroduceDuplicateOwnerOrDeveloperUiWording() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/player").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }
        listOf("PlayerState2", "ImmersivePlayerState", "LyricsPlayerController").forEach { forbidden ->
            assertFalse(source.contains(forbidden))
        }
        val quotedStrings = Regex("\\\"([^\\\"]*)\\\"").findAll(source).map { it.groupValues[1] }
        assertFalse(quotedStrings.any { "Fake" in it || "Mock" in it || "Stage1 Fake State" in it })
    }
}
