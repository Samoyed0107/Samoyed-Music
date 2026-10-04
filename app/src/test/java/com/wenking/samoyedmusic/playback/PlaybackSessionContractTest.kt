package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackSessionContractTest {
    @Test
    fun playQueueDiagnosticSourceAbsentDefaultsToNone() {
        val encoded = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("absent")), startIndex = 0)
        encoded.remove("diagnostic_source")

        val decoded = PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, encoded)
            as? PlaybackDomainCommandPayload.PlayQueue

        assertNotNull(decoded)
        assertEquals(PlaybackQueueDiagnosticSource.NONE, decoded?.diagnosticSource)
    }

    @Test
    fun playQueueRecognizedDiagnosticSourcesRemainExact() {
        val rank = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            PlaybackSessionBundleCodec.encodePlayQueue(
                listOf(remoteSeed("rank")),
                startIndex = 0,
                diagnosticSource = PlaybackQueueDiagnosticSource.RANK,
            ),
        ) as? PlaybackDomainCommandPayload.PlayQueue
        val none = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            PlaybackSessionBundleCodec.encodePlayQueue(
                listOf(remoteSeed("none")),
                startIndex = 0,
                diagnosticSource = PlaybackQueueDiagnosticSource.NONE,
            ),
        ) as? PlaybackDomainCommandPayload.PlayQueue

        assertEquals(PlaybackQueueDiagnosticSource.RANK, rank?.diagnosticSource)
        assertEquals(PlaybackQueueDiagnosticSource.NONE, none?.diagnosticSource)
    }

    @Test
    fun playQueueUnknownNullAndMalformedDiagnosticMetadataFallsBackToNone() {
        val unknown = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("unknown")), startIndex = 0).apply {
            putString("diagnostic_source", "FUTURE_DIAGNOSTIC_SOURCE")
        }
        val explicitNull = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("null")), startIndex = 0).apply {
            putString("diagnostic_source", null)
        }
        val malformed = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("malformed")), startIndex = 0).apply {
            putInt("diagnostic_source", 7)
        }

        listOf(unknown, explicitNull, malformed).forEach { bundle ->
            val decoded = PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, bundle)
                as? PlaybackDomainCommandPayload.PlayQueue
            assertNotNull(decoded)
            assertEquals(PlaybackQueueDiagnosticSource.NONE, decoded?.diagnosticSource)
        }
    }

    @Test
    fun playQueueBusinessPayloadValidationRemainsStrictWhenDiagnosticMetadataIsOptional() {
        val invalidStartIndex = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("bad-index")), startIndex = 0).apply {
            putString("diagnostic_source", "FUTURE_DIAGNOSTIC_SOURCE")
            putInt("start_index", 3)
        }
        val missingEntries = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("missing-entries")), startIndex = 0).apply {
            putString("diagnostic_source", "FUTURE_DIAGNOSTIC_SOURCE")
            remove("entries")
        }

        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, invalidStartIndex))
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, missingEntries))
    }

    @Test
    fun artistlessValidRemoteSongDoesNotPoisonWholePlayQueueCommand() {
        val selected = remoteSong(
            nativeId = "28153282",
            hash = "0842BA31937F0662CC6B4212ABD923E5",
            title = "小さなてのひら",
            artist = "riya",
        )
        val artistless = remoteSong(
            nativeId = "221877836",
            hash = "6E184E4ACB866979644B0C1F36F7CA35",
            title = "演奏曲 - ［钢琴］ ［Yizzy］潮鳴 (CLANNAD)",
            artist = "",
        )
        val seeds = listOf(selected, artistless).map { song ->
            PlaybackQueueSeed(
                song = song,
                source = PlaybackQueueSource.RemoteCatalog,
                sourceContext = PlaybackSourceContext.RemoteResolution,
            )
        }

        val encoded = PlaybackSessionBundleCodec.encodePlayQueue(seeds, startIndex = 0)
        val decoded = PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, encoded)
            as? PlaybackDomainCommandPayload.PlayQueue

        assertNotNull(decoded)
        assertEquals(0, decoded?.startIndex)
        assertEquals(2, decoded?.entries?.size)
        assertEquals("", decoded?.entries?.get(1)?.song?.artist)
        assertEquals("6E184E4ACB866979644B0C1F36F7CA35", decoded?.entries?.get(1)?.song?.hash)
        assertEquals(PlaybackAccess.Unresolved, decoded?.entries?.get(1)?.song?.playbackAccess)
    }

    @Test
    fun unknownQualityRoundTripsByStableEnumNameInSessionBundle() {
        val localSong = Song(
            id = "local_mediastore_v1_external_primary_7",
            hash = null,
            title = "Local file",
            artist = "Local artist",
            album = null,
            artworkUrl = null,
            durationMs = 120_000L,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Free,
        )
        val encoded = PlaybackSessionBundleCodec.encodePlayQueue(
            listOf(
                PlaybackQueueSeed(
                    song = localSong,
                    source = PlaybackQueueSource.LocalLibrary,
                    sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external_primary/audio/media/7"),
                ),
            ),
            startIndex = 0,
        )

        val decoded = PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, encoded)
            as PlaybackDomainCommandPayload.PlayQueue

        assertEquals(AudioQuality.Unknown, decoded.entries.single().song!!.quality)
    }

    @Test
    fun providerPlaybackMetadataRoundTripsWithoutCollapsingCanonicalIdentity() {
        val song = remoteSong(
            nativeId = "mix-identity",
            hash = "Exact-Playback-Hash",
            title = "Provider metadata",
            artist = "Samoyed",
            providerAlbumAudioId = "album-audio-identity",
            providerAlbumId = "album-identity",
        )
        val seed = PlaybackQueueSeed(song, PlaybackQueueSource.RemoteCatalog, PlaybackSourceContext.RemoteResolution)

        val decodedQueue = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            PlaybackSessionBundleCodec.encodePlayQueue(listOf(seed), 0),
        ) as PlaybackDomainCommandPayload.PlayQueue
        val queueSong = decodedQueue.entries.single().song
        assertEquals(5, PlaybackSessionContract.SCHEMA_VERSION)
        assertEquals("mix-identity", RemoteCatalogRef.parseCanonicalId(queueSong!!.id)?.nativeId)
        assertEquals("Exact-Playback-Hash", queueSong!!.hash)
        assertEquals("album-audio-identity", queueSong!!.providerAlbumAudioId)
        assertEquals("album-identity", queueSong!!.providerAlbumId)

        val entry = seed.newOccurrence()
        val snapshot = PlaybackEngineSnapshot(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
        )
        val snapshotSong = requireNotNull(
            PlaybackSessionBundleCodec.decodeSnapshot(PlaybackSessionBundleCodec.encodeSnapshot(snapshot)),
        ).queueEntries.single().song
        assertEquals("Exact-Playback-Hash", snapshotSong!!.hash)
        assertEquals("album-audio-identity", snapshotSong!!.providerAlbumAudioId)
        assertEquals("album-identity", snapshotSong!!.providerAlbumId)
    }

    @Test
    fun providerNativeRankIdentityRoundTripsWithoutFabricatingCanonicalSongAndV4StillDecodes() {
        val context = PlaybackSourceContext.KugouProviderNativeResolution(
            providerAlbumAudioId = "222",
            providerAudioId = "333",
            providerAlbumId = "444",
            providerHash = "0123456789abcdef0123456789abcdef",
            rankIdentityKey = "rank:2:kugou-album-audio:222",
        )
        val seed = PlaybackQueueSeed(
            song = null,
            source = PlaybackQueueSource.ProviderNativeRemote,
            sourceContext = context,
            presentation = PlaybackPresentation(
                title = "Provider Only",
                artist = "Artist",
                album = "Album",
                durationMs = 245_000L,
                playbackAccess = PlaybackAccess.Unresolved,
                artworkSeed = context.rankIdentityKey,
            ),
        )

        val decoded = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            PlaybackSessionBundleCodec.encodePlayQueue(listOf(seed), 0, PlaybackQueueDiagnosticSource.RANK),
        ) as PlaybackDomainCommandPayload.PlayQueue
        val roundTrip = decoded.entries.single()
        val roundTripContext = roundTrip.sourceContext as PlaybackSourceContext.KugouProviderNativeResolution
        assertNull(roundTrip.song)
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, roundTrip.source)
        assertEquals(context, roundTripContext)
        assertEquals("Provider Only", roundTrip.presentation.title)
        assertEquals(245_000L, roundTrip.presentation.durationMs)
        assertEquals(PlaybackQueueDiagnosticSource.RANK, decoded.diagnosticSource)

        val legacyV4 = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("legacy-v4")), 0).apply {
            putInt("schema_version", PlaybackSessionContract.LEGACY_SCHEMA_VERSION)
        }
        assertNotNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, legacyV4))
    }

    @Test
    fun resolvedPlaybackQualityRoundTripsAsStructuralRuntimeTruthAndNullableUnknownStaysNull() {
        val song = remoteSong(
            nativeId = "runtime-quality",
            hash = "RUNTIME-HASH",
            title = "Runtime quality",
            artist = "Samoyed",
        ).copy(quality = AudioQuality.HiRes)
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("runtime-quality-occurrence"),
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val snapshot = PlaybackEngineSnapshot(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            resolvedPlaybackQuality = AudioQuality.Standard,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
        )

        val resolved = PlaybackSessionBundleCodec.decodeSnapshot(PlaybackSessionBundleCodec.encodeSnapshot(snapshot))
        val unknown = PlaybackSessionBundleCodec.decodeSnapshot(
            PlaybackSessionBundleCodec.encodeSnapshot(snapshot.copy(resolvedPlaybackQuality = null)),
        )

        assertEquals(entry.occurrenceId, resolved?.currentOccurrenceId)
        assertEquals(AudioQuality.Standard, resolved?.resolvedPlaybackQuality)
        assertNull(unknown?.resolvedPlaybackQuality)
    }

    @Test
    fun playbackQualityRequestRoundTripsOccurrenceAndRequestTierAndRejectsUnknownOrMalformedPayloads() {
        val occurrenceId = PlaybackQueueEntryId("quality-request-occurrence")
        val encoded = PlaybackSessionBundleCodec.encodePlaybackQualityRequest(
            occurrenceId = occurrenceId,
            requestedQuality = AudioQuality.HiRes,
        )

        val decoded = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.REQUEST_PLAYBACK_QUALITY,
            encoded,
        ) as? PlaybackDomainCommandPayload.PlaybackQualityRequest

        assertEquals(occurrenceId, decoded?.occurrenceId)
        assertEquals(AudioQuality.HiRes, decoded?.requestedQuality)

        encoded.putString("requested_quality", AudioQuality.Unknown.name)
        assertNull(
            PlaybackSessionBundleCodec.decodeCommand(
                PlaybackSessionContract.REQUEST_PLAYBACK_QUALITY,
                encoded,
            ),
        )
        encoded.putString("requested_quality", "NOT_A_QUALITY")
        assertNull(
            PlaybackSessionBundleCodec.decodeCommand(
                PlaybackSessionContract.REQUEST_PLAYBACK_QUALITY,
                encoded,
            ),
        )
        encoded.putString("requested_quality", AudioQuality.Standard.name)
        encoded.putString("occurrence_id", "")
        assertNull(
            PlaybackSessionBundleCodec.decodeCommand(
                PlaybackSessionContract.REQUEST_PLAYBACK_QUALITY,
                encoded,
            ),
        )
    }

    @Test
    fun qualitySwitchAvailabilityRoundTripsSeparatelyFromResolvedQualityTruth() {
        val song = remoteSong("quality-switch", "QUALITY-HASH", "Quality switch", "Samoyed")
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("quality-switch-occurrence"),
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val snapshot = PlaybackEngineSnapshot(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            resolvedPlaybackQuality = AudioQuality.Standard,
            qualitySwitchAvailable = true,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
        )

        val decoded = PlaybackSessionBundleCodec.decodeSnapshot(
            PlaybackSessionBundleCodec.encodeSnapshot(snapshot),
        )

        assertEquals(AudioQuality.Standard, decoded?.resolvedPlaybackQuality)
        assertEquals(true, decoded?.qualitySwitchAvailable)
    }

    @Test
    fun recentIdentityAndExplicitCollectionContextRoundTripThroughQueueSessionCodec() {
        val playlistRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "playlist-context")
        val albumRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "album-context")
        val collection = AudioPlaybackCollectionContext(
            playlist = AudioPlaybackPlaylistContext(playlistRef, "Playlist", "Creator", 9, "https://art/playlist"),
            album = AudioPlaybackAlbumContext(albumRef, "Album", "Artist", 8, "https://art/album"),
        )
        val localKey = MediaStoreAssetKey("external_primary", 91L)
        val seed = PlaybackQueueSeed(
            song = remoteSong("session-context", "HASH", "Song", "Artist"),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            recentContext = PlaybackRecentContext(
                localMediaStoreAssetKey = localKey,
                collection = collection,
            ),
        )

        val decoded = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            PlaybackSessionBundleCodec.encodePlayQueue(listOf(seed), 0),
        ) as PlaybackDomainCommandPayload.PlayQueue
        val recent = decoded.entries.single().recentContext

        assertEquals(localKey, recent?.localMediaStoreAssetKey)
        assertEquals(playlistRef, recent?.collection?.playlist?.playlistRef)
        assertEquals("Playlist", recent?.collection?.playlist?.title)
        assertEquals(albumRef, recent?.collection?.album?.albumRef)
        assertEquals("Album", recent?.collection?.album?.title)
    }

    @Test
    fun explicitCollectionContextRejectsWrongEntityKinds() {
        val wrongPlaylistRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Album,
            "not-a-playlist",
        )
        val wrongAlbumRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Playlist,
            "not-an-album",
        )

        val playlistRejected = runCatching {
            AudioPlaybackPlaylistContext(wrongPlaylistRef, "Wrong playlist")
        }.exceptionOrNull() is IllegalArgumentException
        val albumRejected = runCatching {
            AudioPlaybackAlbumContext(wrongAlbumRef, "Wrong album")
        }.exceptionOrNull() is IllegalArgumentException

        assertTrue(playlistRejected)
        assertTrue(albumRejected)
    }

    private fun remoteSong(
        nativeId: String,
        hash: String,
        title: String,
        artist: String,
        providerAlbumAudioId: String? = null,
        providerAlbumId: String? = null,
    ): Song = Song(
        id = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = nativeId,
        ).canonicalId(),
        hash = hash,
        title = title,
        artist = artist,
        album = null,
        artworkUrl = null,
        durationMs = 227_030L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
        providerAlbumAudioId = providerAlbumAudioId,
        providerAlbumId = providerAlbumId,
    )

    private fun remoteSeed(nativeId: String): PlaybackQueueSeed = PlaybackQueueSeed(
        song = remoteSong(nativeId, "SESSION-HASH-$nativeId", "Session $nativeId", "Samoyed"),
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
    )
}
