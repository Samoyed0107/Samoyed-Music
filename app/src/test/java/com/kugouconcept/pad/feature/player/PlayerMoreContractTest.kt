package com.kugouconcept.pad.feature.player

import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.feature.localmusic.Stage1DownloadLibraryState
import com.kugouconcept.pad.feature.localmusic.isStage1DownloadCapable
import com.kugouconcept.pad.feature.songaction.SongAction
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionId
import com.kugouconcept.pad.feature.songaction.remoteSongActionRequest
import com.kugouconcept.pad.feature.songaction.playerMoreActionsFor
import com.kugouconcept.pad.playback.FakePlayerController
import com.kugouconcept.pad.playback.PlaybackQualityAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlayerMoreContractTest {
    private val song = FakeMusicData.songs.first()

    @Test
    fun playerMoreUsesExactFrozenEntriesAndNeverDuplicatesFavorite() {
        val downloads = Stage1DownloadLibraryState(emptyList())
        val request = downloads.resolve(
            remoteSongActionRequest(
                song = song,
                context = SongActionContext.RemoteCatalog,
                canDownload = isStage1DownloadCapable(song),
            ),
        )

        assertEquals(
            listOf(
                SongActionId.Download,
                SongActionId.AddToPlaylist,
                SongActionId.Share,
                SongActionId.SongInfo,
                SongActionId.Quality,
            ),
            playerMoreActionsFor(request).map(SongAction::id),
        )
        assertFalse(playerMoreActionsFor(request).any { it.id == SongActionId.Favorite })
    }

    @Test
    fun managedDownloadChangesOnlyFirstEntryToDeleteDownload() {
        val downloads = Stage1DownloadLibraryState(emptyList())
        downloads.completeDownload(song)
        val request = downloads.resolve(
            remoteSongActionRequest(song, SongActionContext.RemoteCatalog, canDownload = true),
        )

        val actions = playerMoreActionsFor(request)
        assertEquals(SongActionId.DeleteDownload, actions.first().id)
        assertEquals("删除下载", actions.first().label)
        assertFalse(actions.any { it.id == SongActionId.Download })
    }

    @Test
    fun qualityIsRootCapabilityInformationAndCannotPretendToSwitchSource() {
        val player = FakePlayerController(listOf(song), initialPositionMs = 42_000L, initiallyPlaying = true)
        val before = player.state
        val quality = requireNotNull(player.state.qualityInfo)

        assertEquals(song.quality, quality.currentQuality)
        assertFalse(quality.manualSwitchSupported)
        assertEquals(
            PlaybackQualityAvailability.Current,
            quality.capabilities.single { it.quality == song.quality }.availability,
        )
        assertTrue(
            quality.capabilities.filterNot { it.quality == song.quality }
                .all { it.availability == PlaybackQualityAvailability.Unknown },
        )
        assertEquals(before, player.state)
        assertSame(before.currentSong, player.state.currentSong)
    }

    @Test
    fun queueDoesNotAdvertiseUnavailableDragReorder() {
        val source = File("src/main/java/com/kugouconcept/pad/feature/player/queue/PlaybackQueueDrawer.kt").readText()
        assertFalse(source.contains("ReorderHint"))
        assertFalse(source.contains("detectDragGestures"))
        assertTrue(source.contains("从队列移除"))
        assertTrue(source.contains("清空队列"))
        assertTrue(source.contains("currentQueueIndex"))
        assertTrue(source.contains("onCycleRepeatMode"))
    }

    @Test
    fun bothPlayerSurfacesCaptureTriggerLocalAnchorAndUseAdaptiveSharedSurface() {
        val standard = File("src/main/java/com/kugouconcept/pad/feature/player/StandardPlayerScreen.kt").readText()
        val immersive = File("src/main/java/com/kugouconcept/pad/feature/player/ImmersiveLyricsScreen.kt").readText()
        val sharedSurface = File("src/main/java/com/kugouconcept/pad/feature/songaction/SongActionSurfaces.kt").readText()

        listOf(standard, immersive).forEach { source ->
            assertTrue(source.contains("boundsInWindow()"))
            assertTrue(source.contains("SongOverflowAnchor("))
        }
        assertTrue(sharedSurface.contains("PopupProperties(focusable = true"))
        assertTrue(sharedSurface.contains("dismissOnBackPress = true"))
        assertTrue(sharedSurface.contains("dismissOnClickOutside = true"))
        assertTrue(sharedSurface.contains("windowWidthPx.toDp() < 600.dp"))
    }
}
