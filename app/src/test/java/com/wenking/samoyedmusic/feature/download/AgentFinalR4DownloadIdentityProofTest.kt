package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.resolvePlayerMoreRequest
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankProtocol
import com.wenking.samoyedmusic.feature.listeningrank.listeningRankSongActionRequest
import com.wenking.samoyedmusic.feature.listeningrank.providerListeningRankQueue
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.playback.*
import org.junit.Assert.*
import org.junit.Test

/** Independent normative R4 witnesses. Production is frozen; REDs are intentionally retained. */
class AgentFinalR4DownloadIdentityProofTest {
    private val hash = "0123456789abcdef0123456789abcdef"
    private val lite = KugouBackendProvenance.Known(KugouBackend.LITE)
    private fun native(backend: KugouBackend = KugouBackend.LITE) = ListeningRankEntry(
        ordinal = 1, title = "Native Rank", artist = "Artist", album = "Album",
        durationMs = 120000L, hash = hash, quality = AudioQuality.Unknown, artworkUrl = null,
        providerAlbumAudioId = "222", providerAudioId = "333", providerAlbumId = "444",
        canonicalSong = null, backend = backend,
    )
    private fun library(state: SongDownloadState, expectedNativeKey: String = "lite-album:444:222:333") = object : DownloadLibraryProjection {
        override val downloadedTracks = emptyList<DownloadedKugouTrack>()
        override fun resolve(request: SongActionRequest): SongActionRequest = error("Native entry has no canonical Song")
        override fun resolveProviderNativeDownloadState(target: LiteAlbumDownloadCandidate, isAuthorized: (() -> Boolean)?): SongDownloadState {
            assertEquals(expectedNativeKey, target.identity.stableKey)
            return state
        }
    }
    private fun assertNativeMore(state: SongDownloadState, expected: SongActionId) {
        val queued = providerListeningRankQueue(listOf(native())).single()
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(queued), 0)
        val request = requireNotNull(resolvePlayerMoreRequest(player.state, library(state), emptyList(),
            SongOverflowAnchor(0, 0, 1, 1), currentPlayerState = { player.state }))
        assertNull(request.song)
        assertSame(player.state.currentOccurrence, request.playbackEntry)
        assertSame(state, request.capabilities.downloadState)
        assertNotNull(request.providerNativeRequest)
        assertTrue(requireNotNull(request.playerMoreOccurrence).authorize())
        assertTrue(expected in playerMoreActionsFor(request).map { it.id })
        assertEquals(lite, request.playbackEntry!!.remoteBinding!!.provenance)
    }
    @Test fun liteNativeListeningRankMoreOffersDownload() = assertNativeMore(SongDownloadState.Available, SongActionId.Download)
    @Test fun liteNativeListeningRankMoreOffersPause() = assertNativeMore(SongDownloadState.Transferring(0.25) {}, SongActionId.PauseDownload)
    @Test fun liteNativeListeningRankMoreOffersResume() = assertNativeMore(SongDownloadState.Paused(0.25) {}, SongActionId.ResumeDownload)
    @Test fun liteNativeListeningRankMoreOffersRetry() = assertNativeMore(SongDownloadState.FailedTransfer("offline") {}, SongActionId.RetryDownload)
    @Test fun liteNativeListeningRankMoreOffersDelete() = assertNativeMore(SongDownloadState.CompletedManaged {}, SongActionId.DeleteDownload)

    @Test fun liteNativeListeningRankPlayNextPreservesProviderEvidence() {
        val queued = providerListeningRankQueue(listOf(native())).single()
        val candidate = requireNotNull(providerNativeDownloadCandidate(queued))
        val request = ProviderNativeSongActionRequest(queued.presentation.title, SongActionContext.RemoteCatalog,
            SongActionCapabilities(canPlayNext = true), playbackPresentationInformation(queued.presentation), queued)
        var next: PlaybackQueueEntry? = null
        dispatchProviderNativeSongAction(providerNativeSongActionsFor(request).first { it.id == SongActionId.PlayNext },
            request, ProviderNativeSongActionHandlers(onPlayNext = { next = it }, onDownload = {},
                onShare = {}, onShowInformation = {}, onConfirmationRequired = { _, _ -> }))
        assertSame(queued, next)
        assertEquals(lite, next!!.remoteBinding!!.provenance)
        assertEquals(queued.rankIdentityKey, next!!.rankIdentityKey)
        assertEquals(queued.sourceContext, next!!.sourceContext)
        assertEquals(candidate, providerNativeDownloadCandidate(next!!))
    }

    @Test fun nativeListeningRankMoreRejectsStaleOccurrenceBeforeDelete() {
        val queued = providerListeningRankQueue(listOf(native())).single()
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(queued), 0)
        var deletes = 0
        var confirmation: (() -> Unit)? = null
        val request = requireNotNull(resolvePlayerMoreRequest(player.state,
            library(SongDownloadState.CompletedManaged { deletes++ }), emptyList(), SongOverflowAnchor(0, 0, 1, 1),
            currentPlayerState = { player.state }))
        dispatchSongAction(playerMoreActionsFor(request).first { it.id == SongActionId.DeleteDownload }, request,
            SongActionHandlers(onPlayNext = {}, onToggleFavorite = {}, onAddToPlaylist = {}, onDownload = {},
                onShare = {}, onShowInformation = {}, onConfirmationRequired = { _, callback -> confirmation = callback }))
        assertNotNull(confirmation)
        player.playQueueEntries(listOf(queued), 0)
        confirmation!!.invoke()
        assertEquals(0, deletes)
    }

    @Test fun standardNativeListeningRankMustNeverBecomeLiteDownloadTarget() {
        val queued = providerListeningRankQueue(listOf(native(KugouBackend.STANDARD))).single()
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), queued.remoteBinding!!.provenance)
        val candidate = providerNativeDownloadCandidate(queued)
        assertTrue("Known(STANDARD) occurrence cannot be relabeled Known(LITE): $candidate",
            candidate == null || candidate.identity.provenance == queued.remoteBinding.provenance)
    }

    @Test fun canonicalLiteListeningRankOverflowMustRetainLiteDownloadProvenance() {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "111")
        val song = Song(ref.canonicalId(), hash, "Canonical Rank", "Artist", "Album", null,
            120000L, AudioQuality.Standard, PlaybackAccess.Unresolved, providerAlbumAudioId = "222")
        val row = native().copy(canonicalSong = song)
        val queued = providerListeningRankQueue(listOf(row)).single()
        // Actual canonical overflow adapter called by ListeningRankScreen.
        val request = listeningRankSongActionRequest(requireNotNull(row.canonicalSong), SongOverflowAnchor(0, 0, 1, 1), queued)
        assertEquals("Known(LITE) must reach Download state and chooser routing",
            queued.remoteBinding!!.provenance, requestedDownloadBackendFor(request))
    }

    @Test fun officialMinimalLiteListeningRankShapeMustOfferDownloadAfterParsingAndQueueing() {
        val context = AuthenticatedRequestContext(AccountIdentity(AccountProvider.KUGOU, "42"),
            SessionGeneration(3, KugouSessionNamespace.LITE), AccountProvider.KUGOU,
            AuthenticatedDeviceContext("lite-mid", "lite-uuid", "lite-dfid", "lite"),
            AuthenticatedRequestExecutor { AuthenticatedResponse(200, "") }, sessionNamespace = KugouSessionNamespace.LITE)
        val body = """{"status":1,"error_code":0,"data":{"list_type":0,"listen_total":77,"data_date":20261027,"lists":[{"album_audio_id":222,"hash_128":"$hash","name":"Lite Provider","singername":"Artist"}]}}"""
        val parsed = KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek)
        val row = (parsed as RemoteDataResult.Success).value.entries.single()
        assertNull(row.canonicalSong)
        assertEquals(KugouBackend.LITE, row.backend)
        val queued = providerListeningRankQueue(listOf(row)).single()
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(queued), 0)
        val request = requireNotNull(resolvePlayerMoreRequest(player.state, library(SongDownloadState.Available, "lite-album:-:222:-"),
            emptyList(), SongOverflowAnchor(0, 0, 1, 1), currentPlayerState = { player.state }))
        assertTrue("AAI+hash_128 row must retain Download without fabricated optional IDs; actual=" +
            playerMoreActionsFor(request).map { it.id }, SongActionId.Download in playerMoreActionsFor(request).map { it.id })
    }
}
