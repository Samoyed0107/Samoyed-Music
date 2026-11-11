package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_PLAYLIST_PAGE_SIZE
import com.wenking.samoyedmusic.feature.playlist.playlistCollectionCapabilities
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetail
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouRemotePlaylistRepositoryTest {
    @Test
    fun onePage_buildsAtomicRemoteContentAndPreservesDetailVsTrackCounts() = runBlocking {
        val repository = repository(
            detailCount = 9,
            pages = mapOf(0 to page(0, total = 2, raw = 2, songs = listOf(song("A"), song("B")))),
        )

        val result = repository.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success
        val detail = result.value

        assertEquals(9, detail.playlist.songCount)
        assertEquals(2, detail.sourceTrackCount)
        assertEquals(listOf("A", "B"), detail.tracks.map(Song::title))
        assertEquals(PlaylistOrigin.RemoteCatalog, detail.playlist.origin)
        assertEquals(PlaylistWriteOwnership.ReadOnly, detail.playlist.writeOwnership)
        assertNull(detail.artworkUrl)
        assertFalse(playlistCollectionCapabilities(detail.playlist).canRemoveFromSource)
        assertEquals(detail.tracks, detail.playAllSelection.queue)
        assertEquals(1, detail.playbackSelectionForIndex(1)?.startIndex)
        assertEquals(
            listOf(setOf(AudioQuality.Standard), setOf(AudioQuality.Standard)),
            detail.downloadCapabilities.map { it.availableQualities },
        )
        assertTrue(detail.downloadCapabilities.none { it.requiresPrivilege })
    }

    @Test
    fun multiplePages_areSequentialAndPreserveProviderOrder() = runBlocking {
        val begins = mutableListOf<Int>()
        val firstSongs = (0 until 30).map { song("S$it") }
        val secondSongs = listOf(song("S30"), song("S31"))
        val repository = repository(
            pages = mapOf(
                0 to page(0, 32, 30, firstSongs),
                30 to page(30, 32, 2, secondSongs),
            ),
            requestedBegins = begins,
        )

        val result = repository.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success

        assertEquals(listOf(0, 30), begins)
        assertEquals((0 until 32).map { "S$it" }, result.value.tracks.map(Song::title))
    }

    @Test
    fun seventyFiveOneFiftyAndThreeHundred_publishEachCompletedProviderPageBeforeFinal() = runBlocking {
        listOf(75, 150, 300).forEach { total ->
            val pages = (0 until total step KUGOU_PLAYLIST_PAGE_SIZE).associateWith { begin ->
                val raw = minOf(KUGOU_PLAYLIST_PAGE_SIZE, total - begin)
                page(
                    begin = begin,
                    total = total,
                    raw = raw,
                    songs = (begin until begin + raw).map { song("S$it") },
                    fingerprint = "page-$begin",
                )
            }
            val publishedSizes = mutableListOf<Int>()
            val completionFlags = mutableListOf<Boolean>()
            val result = repository(detailCount = total, pages = pages).loadPlaylistIncrementally(
                canonicalPlaylistId(),
            ) { partial ->
                publishedSizes += partial.tracks.size
                completionFlags += partial.tracksComplete
                assertEquals(partial.tracks.size, partial.sourceTrackCount)
                assertEquals(total, partial.providerReportedSongCount)
            } as RemoteDataResult.Success

            val expectedSizes = (KUGOU_PLAYLIST_PAGE_SIZE until total step KUGOU_PLAYLIST_PAGE_SIZE)
                .toList() + total
            assertEquals("total=$total", expectedSizes, publishedSizes)
            assertTrue(completionFlags.dropLast(1).none { it })
            assertTrue(completionFlags.last())
            assertEquals(total, result.value.tracks.size)
        }
    }

    @Test
    fun shieldPlaceholder_advancesByRawRowsRatherThanMappedSongCount() = runBlocking {
        val begins = mutableListOf<Int>()
        val firstCanonical = (0 until 29).map { song("S$it") }
        val repository = repository(
            pages = mapOf(
                0 to page(0, 31, raw = 30, songs = firstCanonical, fingerprint = "page-0-with-shield"),
                30 to page(30, 31, raw = 1, songs = listOf(song("S30")), fingerprint = "page-30"),
            ),
            requestedBegins = begins,
        )

        val result = repository.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success

        assertEquals(listOf(0, 30), begins)
        assertEquals(30, result.value.sourceTrackCount)
        assertEquals(31, result.value.providerReportedSongCount)
        assertEquals(31, result.value.providerRawRowsLoaded)
        assertTrue(result.value.providerPagesComplete)
        assertFalse(result.value.tracksComplete)
        assertEquals(30, result.value.tracks.size)
        assertEquals("S30", result.value.tracks.last().title)
    }

    @Test
    fun identitylessOnlyMembership_isContentEvidenceNotFabricatedEmptySource() = runBlocking {
        val repository = repository(
            pages = mapOf(0 to page(0, total = 1, raw = 1, songs = emptyList(), fingerprint = "shield-only")),
        )

        val result = repository.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success

        assertEquals(0, result.value.sourceTrackCount)
        assertEquals(1, result.value.providerReportedSongCount)
        assertEquals(1, result.value.providerRawRowsLoaded)
        assertTrue(result.value.providerPagesComplete)
        assertFalse(result.value.tracksComplete)
        assertTrue(result.value.tracks.isEmpty())
        assertTrue(result.value.songCountLabel.contains("暂无可验证播放身份"))
    }

    @Test
    fun positiveCatalogCountWithZeroSourceRows_failsInsteadOfPublishingFalseEmpty() = runBlocking {
        val sourceEmpty = page(0, total = 0, raw = 0, songs = emptyList())
        val contradictory = repository(detailCount = 111, pages = mapOf(0 to sourceEmpty))
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            contradictory.loadPlaylist(canonicalPlaylistId()),
        )
        val genuinelyEmpty = repository(detailCount = 0, pages = mapOf(0 to sourceEmpty))
        val result = genuinelyEmpty.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success
        assertEquals(0, result.value.sourceTrackCount)
    }

    @Test
    fun laterEmptyPage_failsInsteadOfPublishingPartialContent() = runBlocking {
        val repository = repository(
            pages = mapOf(
                0 to page(0, 31, 30, (0 until 30).map { song("S$it") }),
                30 to page(30, 31, 0, emptyList(), fingerprint = "empty"),
            ),
        )

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository.loadPlaylist(canonicalPlaylistId()),
        )
    }

    @Test
    fun providerTotalGrowthConfirmedByFreshMetadataRecoversWithoutRestart() = runBlocking {
        val growing = repository(
            pages = mapOf(
                0 to page(0, 31, 30, (0 until 30).map { song("S$it") }),
                30 to page(30, 32, 2, listOf(song("X"), song("Y")), fingerprint = "second"),
            ),
        )
        val recovered = growing.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success
        assertEquals(32, recovered.value.providerReportedSongCount)
        assertEquals(32, recovered.value.providerRawRowsLoaded)
        assertTrue(recovered.value.providerPagesComplete)
    }

    @Test
    fun nonAdvancingPageFailsTruthfully() = runBlocking {
        val nonAdvancing = KugouRemotePlaylistRepository(
            detailDataSource = detailSource(),
            tracksDataSource = KugouPlaylistTracksDataSource { _, begin, _ ->
                RemoteDataResult.Success(
                    if (begin == 0) {
                        page(0, 31, 30, (0 until 30).map { song("S$it") })
                    } else {
                        page(0, 31, 1, listOf(song("X")), fingerprint = "wrong-begin")
                    },
                )
            },
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            nonAdvancing.loadPlaylist(canonicalPlaylistId()),
        )
    }

    @Test
    fun resumeRejectsPageFingerprintAlreadyAcceptedByPreviousAttempt() = runBlocking {
        var failSecondPage = true
        var partial: PlaylistDetail? = null
        val repository = KugouRemotePlaylistRepository(
            detailDataSource = detailSource(60),
            tracksDataSource = KugouPlaylistTracksDataSource { _, begin, _ ->
                when (begin) {
                    0 -> RemoteDataResult.Success(
                        page(
                            0,
                            60,
                            30,
                            (0 until 30).map { song("S$it") },
                            fingerprint = "first-page-fingerprint",
                        ),
                    )
                    30 -> if (failSecondPage) {
                        failSecondPage = false
                        RemoteDataResult.Failure(RemoteDataError.Network)
                    } else {
                        RemoteDataResult.Success(
                            page(
                                30,
                                60,
                                30,
                                (30 until 60).map { song("S$it") },
                                fingerprint = "first-page-fingerprint",
                            ),
                        )
                    }
                    else -> error("unexpected begin=$begin")
                }
            },
        )
        val first = repository.loadPlaylistIncrementally(canonicalPlaylistId()) { partial = it }
        assertTrue(first is RemoteDataResult.Failure)
        val seed = requireNotNull(partial)
        assertEquals(30, seed.providerResumeCursor)
        assertTrue("first-page-fingerprint" in seed.providerPageFingerprints)

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository.resumePlaylistIncrementally(canonicalPlaylistId(), seed, null) {},
        )
    }

    @Test
    fun wrongEntityCanonicalId_isRejectedBeforeAnyProviderRequest() = runBlocking {
        var detailRequests = 0
        val repository = KugouRemotePlaylistRepository(
            detailDataSource = KugouPlaylistDetailDataSource {
                detailRequests++
                RemoteDataResult.Success(detail())
            },
            tracksDataSource = KugouPlaylistTracksDataSource { _, _, _ ->
                error("tracks must not be requested")
            },
        )
        val songId = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "native-1",
        ).canonicalId()

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository.loadPlaylist(songId),
        )
        assertEquals(0, detailRequests)
    }

    @Test
    fun canonicalLookingWrongProvider_isRejectedBeforeTransportWithoutFakeFallback() = runBlocking {
        var detailRequests = 0
        var trackRequests = 0
        val repository = KugouRemotePlaylistRepository(
            detailDataSource = KugouPlaylistDetailDataSource {
                detailRequests++
                RemoteDataResult.Success(detail())
            },
            tracksDataSource = KugouPlaylistTracksDataSource { _, _, _ ->
                trackRequests++
                RemoteDataResult.Success(page(0, 0, 0, emptyList()))
            },
        )

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository.loadPlaylist("remote_other_playlist_bmF0aXZlLTE"),
        )
        assertEquals(0, detailRequests)
        assertEquals(0, trackRequests)
    }

    @Test
    fun providerCreatorMetadata_neverMakesRemotePlaylistWritable() = runBlocking {
        val repository = repository(
            pages = mapOf(0 to page(0, 1, 1, listOf(song("A")))),
        )

        val detail = (repository.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success).value

        assertEquals("Provider Owner", detail.creator)
        assertEquals("provider-user-42", detail.creatorId)
        assertEquals("https://imge.kugou.com/stdmusic/400/creator.jpg", detail.creatorArtworkUrl)
        assertFalse(detail.creatorVerified)
        assertEquals(PlaylistWriteOwnership.ReadOnly, detail.playlist.writeOwnership)
    }

    @Test
    fun missingCreatorIdRemainsNullWhileOtherCreatorMetadataStaysReadOnly() = runBlocking {
        val repository = KugouRemotePlaylistRepository(
            detailDataSource = KugouPlaylistDetailDataSource {
                RemoteDataResult.Success(detail().copy(creatorId = null))
            },
            tracksDataSource = KugouPlaylistTracksDataSource { _, _, _ ->
                RemoteDataResult.Success(page(0, 1, 1, listOf(song("A"))))
            },
        )

        val detail = (repository.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success).value

        assertNull(detail.creatorId)
        assertEquals("Provider Owner", detail.creator)
        assertEquals("https://imge.kugou.com/stdmusic/400/creator.jpg", detail.creatorArtworkUrl)
        assertEquals(PlaylistWriteOwnership.ReadOnly, detail.playlist.writeOwnership)
    }

    @Test
    fun providerDetailArtworkIsRetainedWithoutChangingCanonicalPlaylistIdentity() = runBlocking {
        val expectedArtwork = "https://imge.kugou.com/stdmusic/400/list.jpg"
        val repository = KugouRemotePlaylistRepository(
            detailDataSource = KugouPlaylistDetailDataSource {
                RemoteDataResult.Success(detail(detailCount = 1, artworkUrl = expectedArtwork))
            },
            tracksDataSource = KugouPlaylistTracksDataSource { _, _, _ ->
                RemoteDataResult.Success(page(0, total = 1, raw = 1, songs = listOf(song("A"))))
            },
        )

        val loaded = (repository.loadPlaylist(canonicalPlaylistId()) as RemoteDataResult.Success).value

        assertEquals(canonicalPlaylistId(), loaded.id)
        assertEquals(expectedArtwork, loaded.artworkUrl)
        assertEquals(PlaylistOrigin.RemoteCatalog, loaded.playlist.origin)
        assertEquals(PlaylistWriteOwnership.ReadOnly, loaded.playlist.writeOwnership)
    }

    private fun repository(
        detailCount: Int = 32,
        pages: Map<Int, KugouPlaylistTrackPage>,
        requestedBegins: MutableList<Int> = mutableListOf(),
    ): KugouRemotePlaylistRepository = KugouRemotePlaylistRepository(
        detailDataSource = detailSource(detailCount),
        tracksDataSource = KugouPlaylistTracksDataSource { _, begin, pageSize ->
            assertEquals(KUGOU_PLAYLIST_PAGE_SIZE, pageSize)
            requestedBegins += begin
            RemoteDataResult.Success(requireNotNull(pages[begin]))
        },
    )

    private fun detailSource(detailCount: Int = 32): KugouPlaylistDetailDataSource =
        KugouPlaylistDetailDataSource { RemoteDataResult.Success(detail(detailCount)) }

    private fun detail(
        detailCount: Int = 32,
        artworkUrl: String? = null,
    ) = KugouPlaylistDetailEvidence(
        nativeId = NATIVE_ID,
        title = "Remote playlist",
        description = null,
        artworkUrl = artworkUrl,
        detailCount = detailCount,
        creatorName = "Provider Owner",
        creatorId = "provider-user-42",
        creatorArtworkUrl = "https://imge.kugou.com/stdmusic/400/creator.jpg",
        tags = emptyList(),
    )

    private fun page(
        begin: Int,
        total: Int,
        raw: Int,
        songs: List<Song>,
        fingerprint: String = "page-$begin",
    ) = KugouPlaylistTrackPage(
        beginIndex = begin,
        pageSize = KUGOU_PLAYLIST_PAGE_SIZE,
        totalCount = total,
        rawRowCount = raw,
        songs = songs,
        rawPageFingerprint = fingerprint,
    )

    private fun song(title: String) = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "mix-$title",
        ).canonicalId(),
        hash = "hash-$title",
        title = title,
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 1_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    private fun canonicalPlaylistId() = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou,
        RemoteCatalogEntityKind.Playlist,
        NATIVE_ID,
    ).canonicalId()

    private companion object {
        const val NATIVE_ID = "native-1"
    }
}
