package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.playback.isEligibleForCurrentStandardResolver
import com.wenking.samoyedmusic.playback.isEligibleForCurrentRemoteQualitySwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PlaybackHistoryPre5hTest {
    @Test
    fun v1RemoteMigratesToV2UnknownLegacyWithoutInventingNativeEvidence() {
        val canonical = remoteRef("legacy").canonicalId()
        val payload = """
            {
              "schemaVersion":1,
              "lastAssignedSequence":9,
              "songsByKey":{
                "$canonical":{
                  "key":"$canonical",
                  "identityKind":"REMOTE_CATALOG",
                  "localVolumeName":null,
                  "localMediaStoreId":null,
                  "hash":"HASH",
                  "title":"Legacy",
                  "artist":"Artist",
                  "album":"Album",
                  "artworkUrl":null,
                  "durationMs":180000,
                  "quality":"Standard",
                  "artistRefId":null,
                  "artistRefName":null,
                  "lastPlayedSequence":9
                }
              },
              "playlistsByKey":{},
              "albumsByKey":{},
              "videosByKey":{}
            }
        """.trimIndent()

        val migrated = PlaybackHistoryDiskCodec().decode(payload)
        val row = migrated.songsByKey.getValue(canonical)

        assertEquals(PLAYBACK_HISTORY_SCHEMA_VERSION, migrated.schemaVersion)
        assertEquals(canonical, row.key)
        assertEquals(canonical, row.canonicalSongId)
        assertEquals(KugouBackendProvenance.UnknownLegacy, row.remoteAuthority?.provenance)
        assertNull(row.remoteAuthority?.nativeIdentity)
        assertTrue(canonical in row.legacyKeyAliases)
        assertNull(row.metadataEvidence)
        assertEquals(9L, row.lastPlayedSequence)

        val replay = PlaybackHistorySnapshot(migrated)
            .toProductionRecentPlaybackProjection()
            .songs
            .single()
            .toPlaybackQueueEntryOrNull { null }
        assertEquals(KugouBackendProvenance.UnknownLegacy, replay?.remoteBinding?.provenance)
        assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, replay?.remoteBinding?.nativeIdentity?.role)
        assertEquals("legacy", replay?.remoteBinding?.nativeIdentity?.value)
    }

    @Test
    fun v2KnownStandardAndLiteWithSameCanonicalAliasRoundTripAsDistinctRows() {
        val canonical = remoteRef("same").canonicalId()
        val standard = binding(KugouBackend.STANDARD, "same")
        val lite = binding(KugouBackend.LITE, "same")
        val standardRow = remoteHistorySong(canonical, standard)
        val liteRow = remoteHistorySong(canonical, lite)
        val state = PlaybackHistoryPersistentState(
            lastAssignedSequence = 2,
            songsByKey = linkedMapOf(
                standardRow.key to standardRow.copy(lastPlayedSequence = 1),
                liteRow.key to liteRow.copy(lastPlayedSequence = 2),
            ),
        )

        val encoded = PlaybackHistoryDiskCodec().encode(state)
        val decoded = PlaybackHistoryDiskCodec().decode(encoded)

        assertTrue(encoded.contains("\"schemaVersion\":2"))
        assertEquals(2, decoded.songsByKey.size)
        assertEquals(
            setOf(KugouBackend.STANDARD, KugouBackend.LITE),
            decoded.songsByKey.values.mapNotNull { it.remoteAuthority?.provenance?.backendOrNull }.toSet(),
        )
        assertEquals(setOf(canonical), decoded.songsByKey.values.map { it.canonicalSongId }.toSet())
    }

    @Test
    fun v2NativeRoleValueAndMetadataEnvelopeRoundTripExactly() {
        val canonical = remoteRef("native").canonicalId()
        val row = remoteHistorySong(canonical, binding(KugouBackend.STANDARD, "native")).copy(
            metadataEvidence = PlaybackHistoryMetadataEvidenceEnvelope(
                revision = PLAYBACK_HISTORY_METADATA_EVIDENCE_REVISION,
                albumAudioId = "AAI-7",
                audioId = "AUDIO-9",
            ),
            lastPlayedSequence = 1,
        )
        val state = PlaybackHistoryPersistentState(lastAssignedSequence = 1, songsByKey = mapOf(row.key to row))

        val reopened = PlaybackHistoryDiskCodec().decode(PlaybackHistoryDiskCodec().encode(state))
            .songsByKey.getValue(row.key)

        assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, reopened.remoteAuthority?.nativeIdentity?.role)
        assertEquals("native", reopened.remoteAuthority?.nativeIdentity?.value)
        assertEquals(row.metadataEvidence, reopened.metadataEvidence)
    }

    @Test
    fun corruptDurableStateBlocksMutationAndPreservesOriginalBytes() {
        val file = MemoryStateFile("not-json")
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val before = file.committed

        val result = repository.recordAudio(
            PlaybackHistoryAudioCommand.SongOnly(
                remoteHistorySong(remoteRef("new").canonicalId(), binding(KugouBackend.STANDARD, "new")),
            ),
        )

        assertTrue(result is PlaybackHistoryWriteResult.StorageFailure)
        assertTrue((result as PlaybackHistoryWriteResult.StorageFailure).condition is PlaybackHistoryStorageCondition.ReadFailure)
        assertEquals(before, file.committed)
    }

    @Test
    fun projectionKeepsQualifiedHistoryIdentityOutOfCanonicalSongIdAndReplayRestoresBinding() {
        val canonical = remoteRef("projection").canonicalId()
        val known = binding(KugouBackend.STANDARD, "projection")
        val row = remoteHistorySong(canonical, known).copy(lastPlayedSequence = 1)
        val projection = PlaybackHistorySnapshot(
            PlaybackHistoryPersistentState(lastAssignedSequence = 1, songsByKey = mapOf(row.key to row)),
        ).toProductionRecentPlaybackProjection()
        val recent = projection.songs.single()

        assertEquals(row.key, recent.historyEntryId)
        assertEquals(canonical, recent.song.id)
        assertEquals(known, recent.remoteBinding)
        val replay = recent.toPlaybackQueueEntryOrNull { null }
        assertEquals(PlaybackQueueSource.RemoteCatalog, replay?.source)
        assertEquals(known, replay?.remoteBinding)
    }

    @Test
    fun recorderPersistsExactPre5qKnownBindingInsteadOfCanonicalKeyOnly() {
        val canonical = remoteRef("recorder").canonicalId()
        val known = binding(KugouBackend.STANDARD, "recorder")
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("pre5h-recorder"),
            song = Song(
                id = canonical,
                hash = "HASH",
                title = "Recorder",
                artist = "Artist",
                album = null,
                artworkUrl = null,
                durationMs = 123_000,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Unresolved,
            ),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = known,
        )

        val command = entry.toPlaybackHistoryCommandOrNull() as PlaybackHistoryAudioCommand.SongOnly

        assertEquals(canonical, command.song.canonicalSongId)
        assertEquals(known, command.song.remoteAuthority?.toRemoteBindingOrNull())
        assertTrue(command.song.key != canonical)
    }

    @Test
    fun realisticV1FixtureMigratesAllCategoriesAndPreservesSequenceLocalAndPresentationTruth() {
        val remoteCanonical = remoteRef("fixture-remote").canonicalId()
        val localAsset = MediaStoreAssetKey("external_primary", 77L)
        val localCanonical = canonicalLocalSongId(localAsset)
        val playlistKey = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Playlist,
            "fixture-playlist",
        ).canonicalId()
        val albumKey = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Album,
            "fixture-album",
        ).canonicalId()
        val videoKey = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            "fixture-video",
        ).canonicalId()
        val payload = """
            {
              "schemaVersion":1,
              "lastAssignedSequence":9,
              "songsByKey":{
                "$remoteCanonical":{
                  "key":"$remoteCanonical",
                  "identityKind":"REMOTE_CATALOG",
                  "localVolumeName":null,
                  "localMediaStoreId":null,
                  "hash":"REMOTE-HASH",
                  "title":"Remote title",
                  "artist":"Remote artist",
                  "album":"Remote album",
                  "artworkUrl":"https://example.test/remote.jpg",
                  "durationMs":181000,
                  "quality":"Standard",
                  "artistRefId":"artist-1",
                  "artistRefName":"Remote artist",
                  "lastPlayedSequence":4
                },
                "$localCanonical":{
                  "key":"$localCanonical",
                  "identityKind":"LOCAL_MEDIASTORE",
                  "localVolumeName":"external_primary",
                  "localMediaStoreId":77,
                  "hash":null,
                  "title":"Local title",
                  "artist":"Local artist",
                  "album":"Local album",
                  "artworkUrl":null,
                  "durationMs":182000,
                  "quality":"Unknown",
                  "artistRefId":null,
                  "artistRefName":null,
                  "lastPlayedSequence":9
                }
              },
              "playlistsByKey":{
                "$playlistKey":{
                  "key":"$playlistKey",
                  "title":"Playlist",
                  "creator":"Creator",
                  "songCount":12,
                  "artworkUrl":"https://example.test/playlist.jpg",
                  "lastPlayedSequence":3
                }
              },
              "albumsByKey":{
                "$albumKey":{
                  "key":"$albumKey",
                  "routeKind":"REMOTE_CATALOG",
                  "title":"Album",
                  "artist":"Album artist",
                  "songCount":10,
                  "artworkUrl":"https://example.test/album.jpg",
                  "lastPlayedSequence":5
                }
              },
              "videosByKey":{
                "$videoKey":{
                  "key":"$videoKey",
                  "relationSongKey":"$remoteCanonical",
                  "title":"Video",
                  "artistDisplayName":"Video artist",
                  "artworkUrl":"https://example.test/video.jpg",
                  "durationMs":183000,
                  "lastPlayedSequence":6
                }
              }
            }
        """.trimIndent()

        val migrated = PlaybackHistoryDiskCodec().decode(payload)
        val remote = migrated.songsByKey.getValue(remoteCanonical)
        val local = migrated.songsByKey.getValue(localCanonical)

        assertEquals(PLAYBACK_HISTORY_SCHEMA_VERSION, migrated.schemaVersion)
        assertEquals(9L, migrated.lastAssignedSequence)
        assertEquals("Remote title", remote.title)
        assertEquals("REMOTE-HASH", remote.hash)
        assertEquals("https://example.test/remote.jpg", remote.artworkUrl)
        assertEquals(remoteCanonical, remote.canonicalSongId)
        assertEquals(KugouBackendProvenance.UnknownLegacy, remote.remoteAuthority?.provenance)
        assertNull(remote.remoteAuthority?.nativeIdentity)
        assertTrue(remoteCanonical in remote.legacyKeyAliases)
        assertEquals(localAsset.volumeName, local.localVolumeName)
        assertEquals(localAsset.mediaStoreId, local.localMediaStoreId)
        assertNull(local.canonicalSongId)
        assertNull(local.remoteAuthority)
        assertEquals(9L, local.lastPlayedSequence)
        assertEquals(3L, migrated.playlistsByKey.getValue(playlistKey).lastPlayedSequence)
        assertEquals(5L, migrated.albumsByKey.getValue(albumKey).lastPlayedSequence)
        assertEquals(6L, migrated.videosByKey.getValue(videoKey).lastPlayedSequence)
        assertTrue(local.lastPlayedSequence > remote.lastPlayedSequence)
    }

    @Test
    fun qualifiedStandardAndLiteSameCanonicalCoexistAndDeleteIndependently() {
        val canonical = remoteRef("delete-shared").canonicalId()
        val standard = remoteHistorySong(canonical, binding(KugouBackend.STANDARD, "delete-shared"))
        val lite = remoteHistorySong(canonical, binding(KugouBackend.LITE, "delete-shared"))
        val repository = AtomicFilePlaybackHistoryRepository(MemoryStateFile())

        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(standard)) is PlaybackHistoryWriteResult.Applied)
        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(lite)) is PlaybackHistoryWriteResult.Applied)
        assertEquals(setOf(standard.key, lite.key), repository.snapshot().state.songsByKey.keys)

        val removedStandard = repository.removeSongs(listOf(standard.key)) as PlaybackHistoryWriteResult.Applied
        assertEquals(1, removedStandard.removedCount)
        assertEquals(setOf(lite.key), repository.snapshot().state.songsByKey.keys)
        assertEquals(KugouBackend.LITE, repository.snapshot().state.songsByKey.getValue(lite.key).remoteAuthority?.provenance?.backendOrNull)
    }

    @Test
    fun migratedLegacyAndNewKnownSameCanonicalCoexistWithoutGuessedUpgrade() {
        val canonical = remoteRef("legacy-known").canonicalId()
        val original = v1RemotePayload(canonical, sequence = 4)
        val file = MemoryStateFile(original)
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val migrated = repository.snapshot().state.songsByKey.getValue(canonical)

        assertEquals(KugouBackendProvenance.UnknownLegacy, migrated.remoteAuthority?.provenance)
        assertNull(migrated.remoteAuthority?.nativeIdentity)

        val known = remoteHistorySong(canonical, binding(KugouBackend.STANDARD, "legacy-known"))
        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(known)) is PlaybackHistoryWriteResult.Applied)
        assertEquals(setOf(canonical, known.key), repository.snapshot().state.songsByKey.keys)

        assertEquals(1, (repository.removeSongs(listOf(known.key)) as PlaybackHistoryWriteResult.Applied).removedCount)
        assertEquals(setOf(canonical), repository.snapshot().state.songsByKey.keys)
        assertEquals(1, (repository.removeSongs(listOf(canonical)) as PlaybackHistoryWriteResult.Applied).removedCount)
        assertTrue(repository.snapshot().state.songsByKey.isEmpty())
    }

    @Test
    fun unsupportedAndMalformedDurableStatesBlockMutationWithoutOverwritingBytes() {
        val canonical = remoteRef("storage-guard").canonicalId()
        val validRow = remoteHistorySong(canonical, binding(KugouBackend.STANDARD, "storage-guard")).copy(
            metadataEvidence = PlaybackHistoryMetadataEvidenceEnvelope(
                albumAudioId = "AAI-STORAGE",
            ),
            lastPlayedSequence = 1,
        )
        val validV2 = PlaybackHistoryDiskCodec().encode(
            PlaybackHistoryPersistentState(
                lastAssignedSequence = 1,
                songsByKey = mapOf(validRow.key to validRow),
            ),
        )
        val futureSchema = validV2.replace("\"schemaVersion\":2", "\"schemaVersion\":99")
        val malformedV2 = validV2.replace("\"backend\":\"STANDARD\"", "\"backend\":\"FUTURE\"")
        val unsupportedMetadata = validV2.replace("\"revision\":1", "\"revision\":99")
        val malformedV1 = v1RemotePayload(canonical, sequence = 1)
            .replace("\"identityKind\":\"REMOTE_CATALOG\"", "\"identityKind\":\"FUTURE\"")

        listOf(futureSchema, malformedV2, unsupportedMetadata, malformedV1).forEach { payload ->
            val file = MemoryStateFile(payload)
            val repository = AtomicFilePlaybackHistoryRepository(file)
            assertTrue(repository.snapshot().storageCondition is PlaybackHistoryStorageCondition.ReadFailure)

            val result = repository.recordAudio(
                PlaybackHistoryAudioCommand.SongOnly(
                    remoteHistorySong(remoteRef("new-storage").canonicalId(), binding(KugouBackend.STANDARD, "new-storage")),
                ),
            )

            assertTrue(result is PlaybackHistoryWriteResult.StorageFailure)
            assertTrue((result as PlaybackHistoryWriteResult.StorageFailure).condition is PlaybackHistoryStorageCondition.ReadFailure)
            assertEquals(payload, file.committed)
        }
    }

    @Test
    fun v1MigrationUsesDeferredFirstMutationWriteAndFailureLeavesOriginalV1Recoverable() {
        val legacyCanonical = remoteRef("deferred-v1").canonicalId()
        val original = v1RemotePayload(legacyCanonical, sequence = 3)
        val file = MemoryStateFile(original)
        val repository = AtomicFilePlaybackHistoryRepository(file)

        val migrated = repository.snapshot()
        assertNull(migrated.storageCondition)
        assertEquals(PLAYBACK_HISTORY_SCHEMA_VERSION, migrated.state.schemaVersion)
        assertTrue(requireNotNull(file.committed).contains("\"schemaVersion\":1"))

        file.failWrites = true
        val fresh = remoteHistorySong(
            remoteRef("deferred-new").canonicalId(),
            binding(KugouBackend.STANDARD, "deferred-new"),
        )
        val failed = repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(fresh))
        assertTrue(failed is PlaybackHistoryWriteResult.StorageFailure)
        assertTrue((failed as PlaybackHistoryWriteResult.StorageFailure).condition is PlaybackHistoryStorageCondition.WriteFailure)
        assertEquals(original, file.committed)

        file.failWrites = false
        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(fresh)) is PlaybackHistoryWriteResult.Applied)
        assertTrue(requireNotNull(file.committed).contains("\"schemaVersion\":2"))
        val reopened = AtomicFilePlaybackHistoryRepository(file).snapshot()
        assertNull(reopened.storageCondition)
        assertEquals(setOf(legacyCanonical, fresh.key), reopened.state.songsByKey.keys)
    }

    @Test
    fun syntheticKnownLiteReplayPreservesLiteAndRemainsIneligibleForCurrentStandardResolver() {
        val canonical = remoteRef("synthetic-lite-replay").canonicalId()
        val lite = binding(KugouBackend.LITE, "synthetic-lite-replay")
        val row = remoteHistorySong(canonical, lite).copy(lastPlayedSequence = 1)
        val recent = PlaybackHistorySnapshot(
            PlaybackHistoryPersistentState(
                lastAssignedSequence = 1,
                songsByKey = mapOf(row.key to row),
            ),
        ).toProductionRecentPlaybackProjection().songs.single()

        val replay = requireNotNull(recent.toPlaybackQueueEntryOrNull { null })
        assertEquals(canonical, replay.song?.id)
        assertEquals(lite, replay.remoteBinding)
        assertFalse(replay.isEligibleForCurrentStandardResolver())
        assertTrue(replay.isEligibleForCurrentRemoteQualitySwitch())
    }

    @Test
    fun qualifiedHistoryKeyIncludesNativeRoleAsWellAsBackendAndValue() {
        val provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD)
        val mix = KugouRemoteBinding(
            provenance = provenance,
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "same-value"),
        )
        val albumAudio = KugouRemoteBinding(
            provenance = provenance,
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "same-value"),
        )

        assertTrue(playbackHistoryQualifiedRemoteKey(mix) != playbackHistoryQualifiedRemoteKey(albumAudio))
    }

    private fun remoteHistorySong(canonical: String, binding: KugouRemoteBinding): PlaybackHistorySong =
        PlaybackHistorySong(
            key = playbackHistoryQualifiedRemoteKey(binding),
            identityKind = PlaybackHistorySongIdentityKind.REMOTE_CATALOG,
            canonicalSongId = canonical,
            remoteAuthority = PlaybackHistoryRemoteAuthority.from(binding),
            hash = "HASH",
            title = "Song",
            artist = "Artist",
            quality = AudioQuality.Standard,
            lastPlayedSequence = 0,
        )

    private fun binding(backend: KugouBackend, nativeId: String) = KugouRemoteBinding(
        provenance = KugouBackendProvenance.Known(backend),
        nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, nativeId),
    )

    private fun remoteRef(nativeId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)

    private fun v1RemotePayload(canonical: String, sequence: Long): String = """
        {
          "schemaVersion":1,
          "lastAssignedSequence":$sequence,
          "songsByKey":{
            "$canonical":{
              "key":"$canonical",
              "identityKind":"REMOTE_CATALOG",
              "localVolumeName":null,
              "localMediaStoreId":null,
              "hash":"HASH",
              "title":"Legacy",
              "artist":"Artist",
              "album":"Album",
              "artworkUrl":null,
              "durationMs":180000,
              "quality":"Standard",
              "artistRefId":null,
              "artistRefName":null,
              "lastPlayedSequence":$sequence
            }
          },
          "playlistsByKey":{},
          "albumsByKey":{},
          "videosByKey":{}
        }
    """.trimIndent()

    private class MemoryStateFile(initial: String? = null) : PlaybackHistoryStateFile {
        var committed: String? = initial
        var failWrites: Boolean = false
        override fun read(): String? = committed
        override fun write(payload: String) {
            if (failWrites) throw IOException("synthetic write failure")
            committed = payload
        }
    }
}
