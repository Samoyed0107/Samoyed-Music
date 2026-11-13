package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.playlist.*
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult
import com.wenking.samoyedmusic.playback.FakePlayerController
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

/** Offline tests against the actual selected-Detail repository and StateOwner paths. */
class LitePlaylistSearchCompositionTest {
    @Test fun membershipAttemptCorrelatesRetryAndRepositoryOutcome() = runBlocking {
        val events = mutableListOf<String>()
        val sink = LiteMembershipDiagnosticSink(true, events::add)
        val selected = selection(6409645)
        var calls = 0
        val repo = KugouLitePlaylistDetailRepository(
            currentContext = { error("must not access metadata") },
            membershipSource = LitePlaylistMembershipSource {
                calls++
                if (calls == 1) RemoteDataResult.Failure(RemoteDataError.Network)
                else RemoteDataResult.Success(LitePlaylistMembership(it.specialId, 1, listOf(song(42))))
            },
            membershipDiagnostics = sink,
        )
        assertTrue((repo.loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success)
            .value.songListUnavailable)
        assertFalse((repo.loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success)
            .value.songListUnavailable)
        val starts = events.filter { it.contains("stage=SELECTED_START") }
        assertEquals(2, starts.size)
        assertNotEquals(starts[0].substringBefore(" page="), starts[1].substringBefore(" page="))
        assertEquals(1, events.count { it.contains("stage=SELECTED_UNAVAILABLE") })
        assertEquals(1, events.count { it.contains("stage=SELECTED_ACCEPTED") })
    }

    @Test fun repositoryValidationIsDistinctFromSourceFailureAndSinkCannotAffectResult() = runBlocking {
        val selected = selection(6409645)
        val events = mutableListOf<String>()
        val repo = KugouLitePlaylistDetailRepository(
            currentContext = { error("metadata route must remain unused") },
            membershipSource = LitePlaylistMembershipSource {
                RemoteDataResult.Success(LitePlaylistMembership(it.specialId, 2, listOf(song(7), song(7))))
            },
            membershipDiagnostics = LiteMembershipDiagnosticSink(true, events::add),
        )
        assertTrue((repo.loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success)
            .value.songListUnavailable)
        assertTrue(events.any { it.contains("stage=REPOSITORY_VALIDATION") })
        assertTrue(events.any { it.contains("stage=SELECTED_UNAVAILABLE") })
        val throwing = KugouLitePlaylistDetailRepository(
            currentContext = { error("metadata route must remain unused") },
            membershipSource = LitePlaylistMembershipSource {
                RemoteDataResult.Success(LitePlaylistMembership(it.specialId, 0, emptyList()))
            },
            membershipDiagnostics = LiteMembershipDiagnosticSink(true) { throw IllegalStateException("sink") },
        )
        assertFalse((throwing.loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success)
            .value.songListUnavailable)
    }

    private fun result(specialId: Int, title: String = "真实搜索歌单"): SearchPlaylistResult =
        SearchPlaylistResult(
            playlist = PlaylistSummary(
                id = "lite-public-search-specialid:$specialId", title = title,
                songCount = 27, description = "Search4 简介",
                origin = PlaylistOrigin.RemoteCatalog, writeOwnership = PlaylistWriteOwnership.ReadOnly,
            ),
            creator = "搜索作者", creatorId = "39", playCount = 1234,
            sourceGlobalId = "collection_3_39_400_0",
            artworkUrl = "https://example.org/cover.png",
        )

    private fun selection(specialId: Int): LitePlaylistSearchSnapshot =
        LitePlaylistSearchSnapshot.fromQualifiedClick(result(specialId), "qualified:$specialId", "secret base")!!

    private fun song(number: Int) = Song(
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "$number").canonicalId(),
        null, "Song $number", "Artist", null, null, 180000,
        AudioQuality.Unknown, PlaybackAccess.Unresolved,
    )

    private fun repository(source: LitePlaylistMembershipSource?) =
        KugouLitePlaylistDetailRepository(
            currentContext = { error("Detail metadata/credential path MUST NOT be touched") },
            membershipSource = source,
        )

    @Test fun selectionCarriesRealSearchEvidenceAndMissingMetadataStaysMissing() {
        val snapshot = selection(6409645)
        assertEquals(6409645, snapshot.nativeSpecialId)
        assertTrue(snapshot.matches(result(6409645).playlist.id))
        assertEquals("搜索作者", snapshot.summary().creator)
        assertEquals("Search4 简介", snapshot.summary().description)
        assertEquals(27, snapshot.summary().searchReportedSongCount)
        assertEquals(0, snapshot.summary().sourceTrackCount)
        assertNull(snapshot.summary().creatorArtworkUrl)
        assertFalse(snapshot.summary().creatorVerified)
        assertTrue(snapshot.summary().tags.isEmpty())
    }

    @Test fun saveSourceUsesQualifiedGidNeverGuessesCreatorListIdFromSpecialId() {
        val selected = selection(6409645)
        val source = requireNotNull(selected.verifiedSaveSourceOrNull())
        assertEquals("39", source.creatorUserId)
        assertEquals("collection_3_39_400_0", source.sourceGlobalId)
        assertEquals("400", source.sourceListId)
        assertNotEquals(selected.nativeSpecialId.toString(), source.sourceListId)
        assertNull(selected.copy(sourceGlobalId = null).verifiedSaveSourceOrNull())
        assertNull(selected.copy(sourceGlobalId = "collection_3_40_400_0").verifiedSaveSourceOrNull())
        assertNull(selected.copy(sourceGlobalId = "collection_3_39_0_0").verifiedSaveSourceOrNull())
        assertNull(selected.copy(sourceGlobalId = "not-a-provider-gid").verifiedSaveSourceOrNull())
        assertNull(selected.copy(creatorId = null).verifiedSaveSourceOrNull())
        assertNull(selected.copy(sourceBackend = KugouBackend.STANDARD).verifiedSaveSourceOrNull())
    }

    @Test fun distinctSelectionsCannotAttachToDifferentSpecialIdsOrStandardRoutes() {
        val one = selection(6409645)
        val two = selection(6409646)
        assertFalse(one.matches(two.canonicalId))
        assertFalse(two.matches(one.canonicalId))
        assertFalse(one.copy(sourceBackend = KugouBackend.STANDARD).matches(one.canonicalId))
        assertNull(LitePlaylistSearchSnapshot.fromQualifiedClick(
            result(6409645).copy(playlist = result(6409645).playlist.copy(id = "standard:6409645")),
            "qualified", "operation",
        ))
        assertNull(LitePlaylistSearchSnapshot.fromQualifiedClick(result(6409645), "", "operation"))
        assertNull(LitePlaylistSearchSnapshot.fromQualifiedClick(result(6409645), "qualified", ""))
    }

    @Test fun successfulMembershipIsIndependentOfRejectedDetailEndpoint() = runBlocking {
        val selected = selection(6409645)
        val songs = listOf(song(123), song(124))
        var requestedSpecialId = 0
        val repo = repository(LitePlaylistMembershipSource { target ->
            requestedSpecialId = target.specialId
            RemoteDataResult.Success(LitePlaylistMembership(target.specialId, 2, songs))
        })
        val loaded = repo.loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success
        assertEquals(6409645, requestedSpecialId)
        assertEquals(songs.map(Song::id), loaded.value.tracks.map(Song::id))
        assertEquals(2, loaded.value.sourceTrackCount)
        assertEquals(27, loaded.value.searchReportedSongCount)
        assertEquals(1, loaded.value.playbackSelectionForIndex(1)?.startIndex)
        assertEquals(songs, loaded.value.playAllSelection.queue)
        assertFalse(loaded.value.songListUnavailable)
    }

    @Test fun partialMembershipCountAndAllPlaybackSelectionsUseMappedRowsOnly() = runBlocking {
        val selected = selection(6409645)
        val mapped = listOf(song(4), song(7), song(9))
        val repo = repository(LitePlaylistMembershipSource { target ->
            RemoteDataResult.Success(LitePlaylistMembership(target.specialId, 5, mapped))
        })
        val detail = (repo.loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success).value
        assertFalse(detail.songListUnavailable)
        assertEquals(mapped.map(Song::id), detail.tracks.map(Song::id))
        assertEquals(3, detail.sourceTrackCount)
        assertEquals(27, detail.searchReportedSongCount)
        assertEquals(5, detail.providerReportedSongCount)
        assertEquals("3首已验证 · Provider 报告5首", detail.songCountLabel)
        val all = detail.playAllSelection
        assertEquals(mapped, all.queue)
        assertEquals(0, all.startIndex)
        val controller = FakePlayerController(queue = emptyList())
        controller.playQueue(all.queue, all.startIndex)
        assertEquals(mapped, controller.state.queue)
        val row = requireNotNull(detail.playbackSelectionForIndex(1))
        controller.playQueue(row.queue, row.startIndex)
        assertEquals(mapped, controller.state.queue)
        assertEquals(mapped[1], controller.state.currentSong)
        assertNull(detail.playbackSelectionForIndex(3))
        val nextController = FakePlayerController(queue = listOf(song(900), song(901)), initialQueueIndex = 0)
        nextController.enqueueNext(listOf(detail.tracks[0], detail.tracks[2]))
        assertEquals(listOf(song(900), mapped[0], mapped[2], song(901)), nextController.state.queue)
        assertTrue(detail.tracks.all { RemoteCatalogRef.parseCanonicalId(it.id)?.entityKind == RemoteCatalogEntityKind.Song })
    }

    @Test fun membershipFailureKeepsSummaryAndShowsUnavailableRatherThanEmpty() = runBlocking {
        val selected = selection(6409645)
        val repo = repository(LitePlaylistMembershipSource {
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20006, null))
        })
        val loaded = repo.loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success
        assertTrue(loaded.value.songListUnavailable)
        assertEquals("真实搜索歌单", loaded.value.title)
        assertTrue(loaded.value.tracks.isEmpty())
        assertNull(loaded.value.playbackSelectionForIndex(0))
        assertEquals("歌曲列表暂不可用", loaded.value.songCountLabel)
    }

    @Test fun verifiedEmptyIsNotAnErrorOrSearchReportedTotal() = runBlocking {
        val selected = selection(6409645)
        val loaded = repository(LitePlaylistMembershipSource {
            RemoteDataResult.Success(LitePlaylistMembership(it.specialId, 0, emptyList()))
        }).loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success
        assertFalse(loaded.value.songListUnavailable)
        assertTrue(loaded.value.tracks.isEmpty())
        assertEquals(0, loaded.value.sourceTrackCount)
        assertEquals(27, loaded.value.searchReportedSongCount)
    }

    @Test fun missingMismatchedAndDuplicatedMembershipFailClosed() = runBlocking {
        val selected = selection(6409645)
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            repository(null).loadSelectedPlaylist(selected.canonicalId, null),
        )
        assertTrue(repository(null).loadSelectedPlaylist(selection(6409646).canonicalId, selected) is RemoteDataResult.Failure)
        for (membership in listOf(
            LitePlaylistMembership(6409646, 1, listOf(song(123))),
            LitePlaylistMembership(6409645, 1, listOf(song(123), song(123))),
            LitePlaylistMembership(6409645, 2, listOf(song(123), song(123))),
        )) {
            val loaded = repository(LitePlaylistMembershipSource {
                RemoteDataResult.Success(membership)
            }).loadSelectedPlaylist(selected.canonicalId, selected) as RemoteDataResult.Success
            assertTrue(loaded.value.songListUnavailable)
            assertTrue(loaded.value.tracks.isEmpty())
        }
    }

    @Test fun actualStateOwnerRetriesUnavailableMembershipWithoutCallingDetail() = runBlocking {
        val selected = selection(6409645)
        var attempts = 0
        val repo = repository(LitePlaylistMembershipSource {
            attempts++
            if (attempts == 1) RemoteDataResult.Failure(RemoteDataError.Network)
            else RemoteDataResult.Success(LitePlaylistMembership(it.specialId, 1, listOf(song(123))))
        })
        val owner = RemotePlaylistStateOwner(repo, this)
        owner.ensureSelectedPlaylist(selected.canonicalId, selected)
        yield()
        assertTrue((owner.state as RemotePlaylistState.Content).detail.songListUnavailable)
        owner.retry(selected.canonicalId)
        yield()
        assertEquals(2, attempts)
        assertFalse((owner.state as RemotePlaylistState.Content).detail.songListUnavailable)
    }

    @Test fun stateOwnerRejectsMissingRestoredSelectionWithoutDispatch() = runBlocking {
        var calls = 0
        val repo = repository(LitePlaylistMembershipSource {
            calls++
            RemoteDataResult.Success(LitePlaylistMembership(it.specialId, 0, emptyList()))
        })
        val owner = RemotePlaylistStateOwner(repo, this)
        owner.ensureSelectedPlaylist(selection(6409645).canonicalId, null)
        yield()
        assertTrue(owner.state is RemotePlaylistState.Error)
        assertEquals(0, calls)
    }
}
