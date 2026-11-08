package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.playFromLyric
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LyricBrowseInteractionContractTest {
    @Test fun lyricPlayResumesPausedControllerAtSelectedLineWithoutChangingQueue() {
        val player = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 1,
            initialPositionMs = 10_000,
            initiallyPlaying = false,
        )
        val before = player.state
        assertFalse(before.isPlaying)

        player.playFromLyric(84_000L)
        assertTrue(player.state.isPlaying)
        assertEquals(84_000L, player.state.currentPositionMs)
        assertSame(before.currentSong, player.state.currentSong)
        assertSame(before.queue, player.state.queue)
    }

    @Test fun lyricPlayDoesNotToggleOffAlreadyPlayingController() {
        val player = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 1,
            initialPositionMs = 10_000L,
            initiallyPlaying = true,
        )
        player.playFromLyric(72_000L)
        assertTrue(player.state.isPlaying)
        assertEquals(72_000L, player.state.currentPositionMs)
    }

    @Test fun progressSeekAndReturnToRealtimeDoNotAutoResumePause() {
        val player = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 1,
            initialPositionMs = 30_000L,
            initiallyPlaying = false,
        )
        player.seekTo(65_000L)
        assertFalse(player.state.isPlaying)
        assertEquals(65_000L, player.state.currentPositionMs)
        val lyrics = PlayerLyricsCatalog.forSong("song-001") as LyricsContent.Timed
        val returned = LyricsBrowseSession()
            .browse(4, lyrics.lines.size)
            .returnToRealtime()
        assertFalse(returned.isBrowsing)
        assertEquals(null, returned.activateCandidate(lyrics))
        assertFalse(player.state.isPlaying)
        assertEquals(65_000L, player.state.currentPositionMs)
    }

    @Test fun physicalCenterWorksWithVariableHeightLyrics() {
        assertEquals(0, lyricFollowDistancePx(50, 100, 0, 200))
        assertEquals(60, lyricFollowDistancePx(130, 60, 0, 200))
        assertEquals(-60, lyricFollowDistancePx(20, 40, 0, 200))
        assertEquals(0, lyricFollowDistancePx(-10, 100, -80, 160))
    }

    @Test fun nativeAndAppleOnlyUseOverlayControlsAndExplicitPlayCallback() {
        val base = "src/main/java/com/wenking/samoyedmusic/"
        val native = File(base + "feature/player/ImmersiveLyricsScreen.kt").readText()
        val apple = File(base + "feature/player/apple/ApplePadLyrics.kt").readText()
        val nav = File(base + "core/navigation/KcpNavHost.kt").readText()
        val shared = File(base + "feature/player/LyricBrowsePresentation.kt").readText()
        assertTrue(native.contains("AnchoredLyricRow("))
        assertTrue(apple.contains("AnchoredLyricRow("))
        assertFalse(native.contains("waveform-pulse"))
        assertTrue(shared.contains("Modifier.matchParentSize()"))
        assertTrue(shared.contains("followLyricLine("))
        assertTrue(native.contains("listState.followLyricLine("))
        assertTrue(apple.contains("listState.followLyricLine("))
        assertTrue(apple.contains("focusedLyricIndex(listState.layoutInfo)"))
        assertTrue(native.contains("focusedLyricIndex(listState.layoutInfo)"))
        assertTrue(nav.contains("onLyricPlay = onPlayerLyricPlay"))
    }
}
