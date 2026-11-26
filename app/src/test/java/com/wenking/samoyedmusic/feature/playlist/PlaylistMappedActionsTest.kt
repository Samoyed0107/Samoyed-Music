package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.feature.download.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h1600dp")
class PlaylistMappedActionsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun completed486RowsPlay485MappedSongsAndOpenDownload() {
        val detail = detail(485, 486, true)
        val played = mutableListOf<Song>()
        show(detail, played)
        compose.onNodeWithText("播放全部").performScrollTo()
        compose.onNodeWithContentDescription("播放全部歌曲").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(detail.tracks, played); assertEquals(485, played.size) }
        compose.onNodeWithContentDescription("下载").performScrollTo().performClick()
        compose.onNodeWithText("正在恢复下载状态，请稍候").assertExists()
        assertFalse(detail.tracksComplete)
        assertFalse(detail.hasCompletePlayableCoverage)
        assertEquals("485首可用 · 来源共486条", detail.songCountLabel)
    }

    @Test fun incompletePaginationDoesNotEnableWholeActions() {
        val detail = detail(29, 486, false)
        val played = mutableListOf<Song>()
        show(detail, played)
        compose.onNodeWithText("播放全部").performScrollTo()
        compose.onNodeWithContentDescription("播放全部歌曲").assertDoesNotExist()
        compose.onNodeWithContentDescription("下载").performScrollTo().performClick()
        compose.onNodeWithText("歌曲仍在加载，完整后可下载全部").assertExists()
        compose.runOnIdle { assertTrue(played.isEmpty()) }
        assertEquals("已加载29首 · 共486条", detail.songCountLabel)
    }

    @Test fun complete120SongsRemainPlayableWithoutRedundantSearchCount() {
        val detail = detail(120, 120, true).copy(searchReportedSongCount = 120)
        val played = mutableListOf<Song>()
        show(detail, played)
        compose.onNodeWithText("播放全部").performScrollTo()
        compose.onNodeWithContentDescription("播放全部歌曲").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(detail.tracks, played) }
        assertEquals("120首歌曲", detail.songCountLabel)
    }

    @Test fun wholeDownloadUsesOnlyRecognizedSongsWithDownloadIdentity() {
        val original = detail(3, 4, true)
        val detail = original.copy(tracks = original.tracks.mapIndexed { index, song ->
            if (index == 1) song.copy(hash = null) else song
        })
        val downloaded = mutableListOf<Song>()
        show(detail, mutableListOf(), downloaded)
        compose.onNodeWithContentDescription("下载").performScrollTo().performClick()
        compose.onNodeWithText("为当前歌单已识别的 2 首歌曲选择统一音质").assertExists()
        compose.onNode(hasText("下载这些歌曲") and hasClickAction()).assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitUntil(5_000) { downloaded.size == 2 }
        compose.runOnIdle { assertEquals(listOf(detail.tracks[0], detail.tracks[2]), downloaded) }
    }

    private fun show(detail: PlaylistDetail, played: MutableList<Song>, downloaded: MutableList<Song>? = null) {
        val playerState = FakePlayerController(queue = emptyList()).state
        val repository = DownloadQualityCapabilityRepository { query ->
            DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(
                AudioQuality.Standard, query.providerContentHash, DownloadAccess.Free)))
        }
        compose.setContent {
            KugouConceptTheme {
                PlaylistDetailScreen(detail, playerState, {},
                    { songs, index -> assertEquals(0, index); played.addAll(songs) },
                    {}, {}, {}, {}, downloadQualityPolicy = PlaylistDownloadQualityPolicy.LiteSingleTruthful,
                    isDownloadRootReady = downloaded != null,
                    downloadQualityCapabilityRepository = repository,
                    onDownloadsAdmitted = { songs, _ ->
                        downloaded?.addAll(songs)
                        ManagedDownloadBatchResult(songs.size, songs.size, 0, 0, 0, 0)
                    })
            }
        }
    }

    private fun detail(mapped: Int, total: Int, complete: Boolean): PlaylistDetail {
        val template = FakePlaylistDetailData.allDetails.first()
        val songs = List(mapped) { template.tracks.first().copy(id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "${it + 1}").canonicalId(), hash = "0123456789abcdef0123456789abcdef", durationMs = 180000) }
        return template.copy(tracks = songs, sourceTrackCount = mapped,
            downloadCapabilities = songs.map(::playlistTrackDownloadCapabilityFor),
            tracksComplete = complete && mapped == total, providerPagesComplete = complete,
            providerReportedSongCount = total, providerRawRowsLoaded = if (complete) total else mapped + 1)
    }
}

