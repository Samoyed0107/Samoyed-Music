package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.resolvePlayerMoreDownload
import com.wenking.samoyedmusic.resolvePlayerMoreRequest
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.entitydetail.liteAlbumPlaybackQueue
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.playback.*
import org.junit.Assert.*
import org.junit.Test

/** Independent R2 normative assertions; no transport, Android storage, or production edits. */
class AgentD1ActionsComprehensiveR2CounterexampleTest {
    private val base = "1".repeat(32)
    private val high = "2".repeat(32)
    private val lite = KugouBackendProvenance.Known(KugouBackend.LITE)

    private fun assertNativeMoreOffersDownload(entry: PlaybackQueueEntry) {
        assertNotNull("The actual native occurrence must be downloadable through the typed adapter",
            providerNativeDownloadCandidate(entry))
        val projection = object : DownloadLibraryProjection {
            override val downloadedTracks = emptyList<DownloadedKugouTrack>()
            override fun resolve(request: SongActionRequest) = request.copy(
                capabilities = request.capabilities.copy(downloadState = SongDownloadState.Available))
        }
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(entry), 0)
        val opened = requireNotNull(resolvePlayerMoreRequest(player.state, projection, emptyList(),
            SongOverflowAnchor(0, 0, 1, 1)))
        val request = resolvePlayerMoreDownload(opened, projection::resolve)
        assertTrue("Qualified Lite native Player More must offer Download; actual=" +
            playerMoreActionsFor(request).map(SongAction::id),
            playerMoreActionsFor(request).any { it.id == SongActionId.Download })
    }

    @Test fun nativeAlbumPlaybackMoreMustOfferDownload() {
        val id = LiteAlbumId.of(960399)
        fun fixture(name: String) = javaClass.classLoader!!
            .getResource("lite-album-real/$name")!!.readText()
        val detail = (KugouLiteAlbumRealResponse.detail(id, 200, fixture("detail.json"))
            as LiteAlbumParsed.Success).value
        val songs = (KugouLiteAlbumRealResponse.songs(id, 1, 30, 200, fixture("songlist.json"))
            as LiteAlbumParsed.Success).value
        assertNativeMoreOffersDownload(liteAlbumPlaybackQueue(detail, songs.members).first())
    }

    @Test fun nativePublicRankPlaybackMoreMustOfferDownload() {
        val song = KugouLitePublicRankSong("11", "12", "13", base, false,
            "Native Rank", "Artist", "Album", null, 120000)
        assertNativeMoreOffersDownload(requireNotNull(song.toPlaybackQueueEntryOrNull("8888", "9", 1)))
    }

    @Test fun exactLiteStandardStateMustWinWhenAnotherRenditionExists() {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123")
        val song = Song(ref.canonicalId(), base, "Track", "Artist", "Album", null,
            120000, AudioQuality.Standard, PlaybackAccess.Free)
        // These carry the canonical base exactly as prepareSong persists it in production.
        val standard = DownloadRequestIdentity(ref, AudioQuality.Standard, base,
            backendProvenance = lite, canonicalBaseContentKey = base)
        val hq = DownloadRequestIdentity(ref, AudioQuality.HighQuality, high,
            backendProvenance = lite, canonicalBaseContentKey = base)
        val metadata = ManagedDownloadPresentationMetadata("Track", "Artist", "Album", null, 120000)
        fun attempt(request: DownloadRequestIdentity) = ManagedDownloadAttempt(
            request.stableId, request, metadata, "never-opened.part", ManagedDownloadAttemptPhase.Paused,
            updatedAtEpochMillis = 1)
        val root = ProductionDownloadRootState(
            initialized = true,
            durableState = ManagedDownloadPersistentState(activeAttemptsById = mapOf(
                standard.stableId to attempt(standard), hq.stableId to attempt(hq))),
            qualifiedStates = mapOf(standard.stableId to ProductionDownloadState.Paused(0.25),
                hq.stableId to ProductionDownloadState.Paused(0.5)))
        val structural = requireNotNull(downloadRequestFor(song, AudioQuality.Standard, lite))
        assertEquals("Exact structural request uses the persisted stable ID", standard.stableId, structural.stableId)
        val resolved = resolveSongDownloadState(song, root, AudioQuality.Standard, lite) { projected, _ ->
            SongDownloadState.Paused((projected as ProductionDownloadState.Paused).progressFraction) {}
        }
        assertTrue("Exact Standard paused state must beat the unrelated HQ candidate; actual=$resolved",
            resolved is SongDownloadState.Paused)
        assertEquals(0.25, (resolved as SongDownloadState.Paused).progressFraction!!, 0.0)
    }

    @Test fun conflictingKnownCanonicalBaseAnchorsMustNotMatchManagedProjection() {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123")
        val persisted = DownloadRequestIdentity(
            ref, AudioQuality.HighQuality, high,
            backendProvenance = lite, canonicalBaseContentKey = base,
        )
        val conflicting = DownloadRequestIdentity(
            ref, AudioQuality.HighQuality, high,
            backendProvenance = lite, canonicalBaseContentKey = "3".repeat(32),
        )
        val unknownAnchor = DownloadRequestIdentity(
            ref, AudioQuality.HighQuality, high,
            backendProvenance = lite,
        )

        assertFalse(persisted.matchesManagedProjection(conflicting))
        assertTrue(persisted.matchesManagedProjection(unknownAnchor))
    }
}
