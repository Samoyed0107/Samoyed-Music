package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.navigation.asAccountPlaylistPlaybackEntries
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankParser
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsSearchRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsDownloadRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.toPlaybackQueueEntryOrNull
import com.wenking.samoyedmusic.feature.download.providerNativeDownloadCandidate
import com.wenking.samoyedmusic.feature.player.lyricsLookupEvidence
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.remote.KugouRemoteLyricsRepository
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.test.runTest
import java.util.Base64

/** Independent normative proofs: retain RED assertions and leave production untouched. */
class ComprehensiveR2RankIdentityReviewTest {
    private val hash = "0123456789ABCDEF0123456789ABCDEF"

    private fun parsedRow(identityFields: String): com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankSong {
        val result = KugouLitePublicRankParser().parseRankAudio(
            """{"status":1,"data":{"total":1,"songlist":[{$identityFields,"songname":"Review","singername":"Artist","deprecated":{"hash":"$hash"}}]}}""",
            rankId = "11", requestedRankCid = "2", page = 1, pageSize = 30,
        ) as RemoteDataResult.Success
        return result.value.songs.single()
    }

    private fun qualifiedEntry(): PlaybackQueueEntry = requireNotNull(
        parsedRow("\"album_audio_id\":101,\"audio_id\":201,\"album_id\":301")
            .toPlaybackQueueEntryOrNull("11", "2", 1),
    )

    @Test
    fun rankWithOnlyMixSongIdMustNotFabricateAlbumAudioId() {
        val row = parsedRow("\"mixsongid\":901,\"audio_id\":201,\"album_id\":301")
        assertNull("MixSongID is not evidence of album_audio_id; native playback must fail closed",
            row.toPlaybackQueueEntryOrNull("11", "2", 1))
    }

    @Test
    fun rankPlayNextDispatchPreservesTheActualProviderNativeEntry() {
        val original = qualifiedEntry()
        var queued: PlaybackQueueEntry? = null
        val request = request(original)
        dispatchProviderNativeSongAction(
            providerNativeSongActionsFor(request).single { it.id == SongActionId.PlayNext },
            request, handlers(onPlayNext = { queued = it }),
        )
        assertSame(original, queued)
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, queued!!.source)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), queued!!.remoteBinding!!.provenance)
        assertEquals(original.sourceContext, queued!!.sourceContext)
    }

    @Test
    fun rankDownloadDispatchUsesTheSameTypedEntryAndNativeCandidate() {
        val original = qualifiedEntry()
        var downloaded: PlaybackQueueEntry? = null
        val request = request(original)
        dispatchProviderNativeSongAction(
            providerNativeSongActionsFor(request).single { it.id == SongActionId.Download },
            request, handlers(onDownload = { downloaded = it }),
        )
        assertSame(original, downloaded)
        val candidate = requireNotNull(providerNativeDownloadCandidate(downloaded!!))
        assertEquals(101L, candidate.identity.albumAudioId)
        assertEquals(201L, candidate.identity.audioId)
        assertEquals(301L, candidate.identity.albumId)
        assertEquals(hash, candidate.candidateHash)
    }

    @Test
    fun rankOccurrenceSuppliesLiteLyricsWithoutCanonicalSong() {
        val original = qualifiedEntry()
        assertNull(original.song)
        val evidence = requireNotNull(original.lyricsLookupEvidence())
        assertEquals(KugouBackend.LITE, evidence.backend)
        assertEquals("101", evidence.providerAlbumAudioId)
        assertEquals(hash, evidence.hash)
    }

    @Test
    fun albumAndRankUseIdenticalCandidateSemanticsForTheSameNativeSource() {
        val rank = qualifiedEntry()
        val source = rank.sourceContext as PlaybackSourceContext.KugouProviderNativeResolution
        val album = rank.copy(sourceContext = source.copy(rankIdentityKey = "album:301:101"), rankIdentityKey = null)
        assertEquals(providerNativeDownloadCandidate(album), providerNativeDownloadCandidate(rank))
        assertEquals(album.lyricsLookupEvidence(), rank.lyricsLookupEvidence())
    }

    @Test
    fun keywordOnlyLyricsLookupMaterializesWithoutFabricatingOccurrenceIdentity() = runTest {
        val song = Song(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "103").canonicalId(),
            hash = null, title = "Ambiguous title", artist = "Same artist", album = null,
            artworkUrl = null, durationMs = null, quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        val entry = listOf(song).asAccountPlaylistPlaybackEntries(KugouBackend.LITE).single()
        val evidence = requireNotNull(entry.lyricsLookupEvidence())
        assertNull(evidence.hash)
        assertNull(evidence.providerAlbumAudioId)
        assertNotNull(evidence.canonicalSongRef)
        val context = KugouAnonymousContext()
        val payload = Base64.getEncoder().encodeToString("[00:01.00]Keyword matched lyrics".toByteArray())
        val repository = KugouRemoteLyricsRepository(
            KugouLyricsSearchRequestFactory(context), KugouLyricsDownloadRequestFactory(context),
            executeRequest = { request ->
                val body = if (request.url.encodedPath == "/v1/search") {
                    assertEquals("0", request.url.queryParameter("album_audio_id"))
                    assertEquals("", request.url.queryParameter("hash"))
                    assertEquals("Same artist - Ambiguous title", request.url.queryParameter("keyword"))
                    """{"status":200,"errcode":200,"candidates":[{"id":"keyword-candidate","accesskey":"key"}]}"""
                } else {
                    """{"status":200,"error_code":0,"fmt":"lrc","content":"$payload"}"""
                }
                RemoteDataResult.Success(KugouHttpResponse(200, body))
            },
        )
        val result = repository.load(evidence) as RemoteDataResult.Success
        val timed = result.value as LyricsContent.Timed
        assertEquals("Keyword matched lyrics", timed.lines.single().text)
    }

    private fun request(entry: PlaybackQueueEntry) = ProviderNativeSongActionRequest(
        title = entry.presentation.title,
        context = SongActionContext.RemoteCatalog,
        capabilities = SongActionCapabilities(canPlayNext = true, canDownload = true,
            downloadState = SongDownloadState.Available, canShare = true, canShowInformation = true),
        information = SongInformation(SongMediaOrigin.Remote, emptyList()), playbackEntry = entry,
    )

    private fun handlers(
        onPlayNext: (PlaybackQueueEntry) -> Unit = {},
        onDownload: (PlaybackQueueEntry) -> Unit = {},
    ) = ProviderNativeSongActionHandlers(onPlayNext, onDownload, {}, {}, { _, confirmed -> confirmed() })
}
