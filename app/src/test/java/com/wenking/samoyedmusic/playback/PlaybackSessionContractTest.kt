package com.wenking.samoyedmusic.playback

import android.os.Bundle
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
    @Config(sdk = [29, 32, 33, 35])
    fun historicalQueueAndSnapshotAreReadableAndRejectWrongElementTypes() {
        for (version in listOf(PlaybackSessionContract.LEGACY_SCHEMA_VERSION, PlaybackSessionContract.PREVIOUS_SCHEMA_VERSION)) {
            val queue = explicitCanonicalV4Fixture().apply { putInt("schema_version", version) }
            assertNotNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, queue))
            val snapshot = Bundle().apply {
                putInt("schema_version", version)
                putParcelableArrayList("entries", arrayListOf<Bundle>())
                putInt("current_index", -1)
                putString("mode", PlaybackMode.Sequential.name)
                putString("phase", PlaybackPhase.Idle.name)
            }
            assertNotNull(PlaybackSessionBundleCodec.decodeSnapshot(snapshot))
            val malformed = arrayListOf<android.os.Parcelable>(android.net.Uri.parse("content://test.fixture/item"))
            queue.putParcelableArrayList("entries", malformed)
            snapshot.putParcelableArrayList("entries", malformed)
            assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, queue))
            assertNull(PlaybackSessionBundleCodec.decodeSnapshot(snapshot))
        }
    }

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
    fun playQueueUnknownAndNullDiagnosticMetadataFallsBackButWrongRuntimeTypeIsRejected() {
        val unknown = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("unknown")), startIndex = 0).apply {
            putString("diagnostic_source", "FUTURE_DIAGNOSTIC_SOURCE")
        }
        val explicitNull = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("null")), startIndex = 0).apply {
            putString("diagnostic_source", null)
        }
        val malformed = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("malformed")), startIndex = 0).apply {
            putInt("diagnostic_source", 7)
        }

        listOf(unknown, explicitNull).forEach { bundle ->
            val decoded = PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, bundle)
                as? PlaybackDomainCommandPayload.PlayQueue
            assertNotNull(decoded)
            assertEquals(PlaybackQueueDiagnosticSource.NONE, decoded?.diagnosticSource)
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, malformed))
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
        assertEquals(6, PlaybackSessionContract.SCHEMA_VERSION)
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
    fun providerNativeRankIdentityRoundTripsWithoutFabricatingCanonicalSong() {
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
            rankIdentityKey = context.rankIdentityKey,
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
        assertEquals(context.rankIdentityKey, roundTrip.rankIdentityKey)
        assertEquals(PlaybackQueueDiagnosticSource.RANK, decoded.diagnosticSource)
    }

    @Test
    fun v4RejectsProviderNativePayloadRelabeledFromV5() {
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

        val relabeled = PlaybackSessionBundleCodec.encodePlayQueue(listOf(seed), 0).apply {
            putInt("schema_version", PlaybackSessionContract.LEGACY_SCHEMA_VERSION)
        }

        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, relabeled))
    }

    @Test
    fun v4RejectsProviderNativeSourceContextAndV5OnlyFields() {
        val providerSource = explicitCanonicalV4Fixture().apply {
            firstEntry().putString("source", PlaybackQueueSource.ProviderNativeRemote.name)
        }
        val providerContext = explicitCanonicalV4Fixture().apply {
            firstEntry().putString("context_type", "kugou_provider_native")
        }
        val v5OnlyField = explicitCanonicalV4Fixture().apply {
            firstEntry().putString("provider_native_album_audio_id", "222")
        }
        val malformedMixed = explicitCanonicalV4Fixture().apply {
            firstEntry().apply {
                putString("provider_native_hash", "0123456789abcdef0123456789abcdef")
                putString("provider_native_rank_identity", "rank:1:kugou-album-audio:222")
            }
        }
        val rankOccurrenceIdentity = explicitCanonicalV4Fixture().apply {
            firstEntry().putString("rank_identity", "rank:1:canonical:legacy")
        }

        listOf(providerSource, providerContext, v5OnlyField, malformedMixed, rankOccurrenceIdentity).forEach { fixture ->
            assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, fixture))
        }
    }

    @Test
    fun explicitHistoricalCloudV4RejectsProviderNativeSourceIndependently() {
        assertHistoricalCloudV4RejectsSingleField("source", "ProviderNativeRemote")
    }

    @Test
    fun explicitHistoricalCloudV4RejectsProviderNativeContextIndependently() {
        assertHistoricalCloudV4RejectsSingleField("context_type", "kugou_provider_native")
    }

    @Test
    fun explicitHistoricalCloudV4RejectsProviderNativeAlbumAudioIdIndependently() {
        assertHistoricalCloudV4RejectsSingleField("provider_native_album_audio_id", "222")
    }

    @Test
    fun explicitHistoricalCloudV4RejectsProviderNativeAudioIdIndependently() {
        assertHistoricalCloudV4RejectsSingleField("provider_native_audio_id", "333")
    }

    @Test
    fun explicitHistoricalCloudV4RejectsProviderNativeAlbumIdIndependently() {
        assertHistoricalCloudV4RejectsSingleField("provider_native_album_id", "444")
    }

    @Test
    fun explicitHistoricalCloudV4RejectsProviderNativeHashIndependently() {
        assertHistoricalCloudV4RejectsSingleField("provider_native_hash", "0123456789abcdef0123456789abcdef")
    }

    @Test
    fun explicitHistoricalCloudV4RejectsProviderNativeRankIdentityIndependently() {
        assertHistoricalCloudV4RejectsSingleField("provider_native_rank_identity", "rank:1:kugou-album-audio:222")
    }

    @Test
    fun explicitHistoricalCloudV4RejectsRankIdentityIndependently() {
        assertHistoricalCloudV4RejectsSingleField("rank_identity", "rank:1:kugou-album-audio:222")
    }

    @Test
    fun canonicalRankOccurrenceIdentityRoundTripsWithoutChangingSongIdentity() {
        val song = remoteSong(
            nativeId = "duplicate",
            hash = "0123456789abcdef0123456789abcdef",
            title = "Duplicate",
            artist = "Artist",
        )
        val first = PlaybackQueueSeed(
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            rankIdentityKey = "rank:1:canonical:${song.id}",
        )
        val second = first.copy(rankIdentityKey = "rank:2:canonical:${song.id}")

        val decoded = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            PlaybackSessionBundleCodec.encodePlayQueue(
                listOf(first, second),
                1,
                PlaybackQueueDiagnosticSource.RANK,
            ),
        ) as PlaybackDomainCommandPayload.PlayQueue

        assertEquals(listOf(song.id, song.id), decoded.entries.map { it.song?.id })
        assertEquals(listOf(first.rankIdentityKey, second.rankIdentityKey), decoded.entries.map { it.rankIdentityKey })
    }

    @Test
    fun explicitCanonicalRemoteCatalogV4FixtureStillDecodes() {
        val decoded = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            explicitCanonicalV4Fixture(),
        ) as? PlaybackDomainCommandPayload.PlayQueue

        assertNotNull(decoded)
        assertEquals(PlaybackQueueSource.RemoteCatalog, decoded?.entries?.single()?.source)
        assertEquals("Legacy canonical", decoded?.entries?.single()?.song?.title)
    }

    @Test
    fun explicitHistoricalCloudV4FixtureStillDecodes() {
        val decoded = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            explicitCloudV4Fixture(),
        ) as? PlaybackDomainCommandPayload.PlayQueue

        val entry = decoded?.entries?.single()
        assertNotNull(decoded)
        assertNull(entry?.song)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, entry?.source)
        assertEquals("Legacy Cloud", entry?.presentation?.title)
        assertTrue(entry?.sourceContext is PlaybackSourceContext.PrivateMusicCloudResolution)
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
            hasResolvedRemoteSourceAuthority = true,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
        )

        val resolved = PlaybackSessionBundleCodec.decodeSnapshot(PlaybackSessionBundleCodec.encodeSnapshot(snapshot))
        val unknown = PlaybackSessionBundleCodec.decodeSnapshot(
            PlaybackSessionBundleCodec.encodeSnapshot(snapshot.copy(resolvedPlaybackQuality = null)),
        )

        assertEquals(entry.occurrenceId, resolved?.currentOccurrenceId)
        assertEquals(AudioQuality.Standard, resolved?.resolvedPlaybackQuality)
        assertEquals(true, resolved?.hasResolvedRemoteSourceAuthority)
        assertNull(unknown?.resolvedPlaybackQuality)
        assertEquals(true, unknown?.hasResolvedRemoteSourceAuthority)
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
    fun malformedV6RuntimeTypesFailClosedAcrossNumericBooleanBindingAndOccurrenceFields() {
        fun freshPlayQueue() = PlaybackSessionBundleCodec.encodePlayQueue(listOf(remoteSeed("strict-v6")), 0)

        val duration = freshPlayQueue().apply {
            firstEntry().putString("duration_ms", "227030")
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, duration))

        val presentationDuration = freshPlayQueue().apply {
            firstEntry().getBundle("presentation")!!.putString("duration", "227030")
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, presentationDuration))

        val queueIndex = freshPlayQueue().apply {
            putLong("start_index", 0L)
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, queueIndex))

        val backend = freshPlayQueue().apply {
            firstEntry().putLong("kugou_binding_backend", 1L)
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, backend))

        val nativeRole = freshPlayQueue().apply {
            firstEntry().putLong("kugou_binding_native_role", 1L)
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, nativeRole))

        val nativeValue = freshPlayQueue().apply {
            firstEntry().putLong("kugou_binding_native_value", 1L)
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, nativeValue))

        val occurrence = PlaybackSessionBundleCodec.encodeOccurrence(PlaybackQueueEntryId("strict-occurrence")).apply {
            putLong("occurrence_id", 1L)
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_OCCURRENCE, occurrence))

        val snapshotEntry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("strict-snapshot"),
            song = remoteSong("strict-snapshot", "STRICT-HASH", "Strict", "Artist"),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val snapshot = PlaybackSessionBundleCodec.encodeSnapshot(
            PlaybackEngineSnapshot(
                queueEntries = listOf(snapshotEntry),
                currentQueueIndex = 0,
                qualitySwitchAvailable = true,
            ),
        ).apply {
            putString("quality_switch_available", "true")
        }
        assertNull(PlaybackSessionBundleCodec.decodeSnapshot(snapshot))
    }

    @Test
    fun malformedV6LocalAssetIdentityAndDuplicateOccurrenceIdsAreRejected() {
        val localRecentSeed = remoteSeed("strict-local-id").copy(
            recentContext = PlaybackRecentContext(
                localMediaStoreAssetKey = MediaStoreAssetKey("external_primary", 91L),
            ),
        )
        val malformedLocalId = PlaybackSessionBundleCodec.encodePlayQueue(listOf(localRecentSeed), 0).apply {
            firstEntry().putString("recent_local_id", "91")
        }
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, malformedLocalId))

        val duplicateId = PlaybackQueueEntryId("duplicate-occurrence")
        val first = PlaybackQueueEntry(
            occurrenceId = duplicateId,
            song = remoteSong("dup-a", "DUP-A", "A", "Artist"),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val second = PlaybackQueueEntry(
            occurrenceId = duplicateId,
            song = remoteSong("dup-b", "DUP-B", "B", "Artist"),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val duplicateSnapshot = PlaybackSessionBundleCodec.encodeSnapshot(
            PlaybackEngineSnapshot(
                queueEntries = listOf(first, second),
                currentQueueIndex = 0,
            ),
        )

        assertNull(PlaybackSessionBundleCodec.decodeSnapshot(duplicateSnapshot))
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

    private fun explicitCanonicalV4Fixture(): Bundle {
        val entry = Bundle().apply {
            putString(
                "song_id",
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "legacy-canonical-v4").canonicalId(),
            )
            putString("hash", "0123456789abcdef0123456789abcdef")
            putString("title", "Legacy canonical")
            putString("artist", "Legacy Artist")
            putLong("duration_ms", 180_000L)
            putString("quality", AudioQuality.Standard.name)
            putString("access_type", "unresolved")
            putString("source", PlaybackQueueSource.RemoteCatalog.name)
            putString("context_type", "remote")
            putBundle("presentation", legacyPresentation("Legacy canonical", "Legacy Artist", 180_000L))
        }
        return playQueueV4Fixture(entry)
    }

    private fun assertHistoricalCloudV4RejectsSingleField(key: String, value: String) {
        // Start from the same literal historical fixture, never a relabeled v5 payload.
        val clean = explicitCloudV4Fixture()
        assertNotNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, clean))
        val contaminated = explicitCloudV4Fixture()
        contaminated.firstEntry().putString(key, value)
        assertEquals(clean.keySet(), contaminated.keySet())
        assertEquals(clean.firstEntry().keySet() + key, contaminated.firstEntry().keySet())
        clean.firstEntry().keySet().filter { it != key && it != "presentation" }.forEach { legacyKey ->
            assertEquals(
                "Unchanged historical field: $legacyKey",
                clean.firstEntry().getString(legacyKey),
                contaminated.firstEntry().getString(legacyKey),
            )
        }
        assertNull(
            "v4 Cloud must reject $key alone",
            PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, contaminated),
        )
    }

    private fun explicitCloudV4Fixture(): Bundle {
        val entry = Bundle().apply {
            putString("source", PlaybackQueueSource.PrivateMusicCloud.name)
            putString("context_type", "private_cloud")
            putString("cloud_account_provider", "KUGOU")
            putString("cloud_account_id", "legacy-user")
            putString("cloud_membership_id", "legacy-kv")
            putString("cloud_hash", "0123456789abcdef0123456789abcdef")
            putString("cloud_audio_id", "legacy-audio")
            putString("cloud_album_audio_id", "legacy-album-audio")
            putString("cloud_file_name", "legacy-cloud.mp3")
            putBundle("presentation", legacyPresentation("Legacy Cloud", "Legacy Cloud Artist", 200_000L))
        }
        return playQueueV4Fixture(entry)
    }

    private fun playQueueV4Fixture(entry: Bundle): Bundle = Bundle().apply {
        putInt("schema_version", PlaybackSessionContract.LEGACY_SCHEMA_VERSION)
        putParcelableArrayList("entries", arrayListOf(entry))
        putInt("start_index", 0)
    }

    private fun Bundle.firstEntry(): Bundle =
        requireNotNull(getParcelableArrayList("entries", Bundle::class.java)?.single())

    private fun legacyPresentation(title: String, artist: String, durationMs: Long): Bundle = Bundle().apply {
        putString("title", title)
        putString("artist", artist)
        putLong("duration", durationMs)
        putString("access", "unresolved")
        putString("artwork_seed", title)
    }
}
