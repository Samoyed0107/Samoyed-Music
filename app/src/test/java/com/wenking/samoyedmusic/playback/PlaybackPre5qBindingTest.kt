package com.wenking.samoyedmusic.playback

import android.os.Bundle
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
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackPre5qBindingTest {
    @Test
    fun queueOccurrenceAndSeedPreserveQualifiedBindingAcrossNewOccurrence() {
        val entry = catalogEntry("source", KugouBackend.STANDARD)
        val replacement = entry.asNewOccurrence()
        val seed = PlaybackQueueSeed.from(entry)
        val seeded = seed.newOccurrence()

        assertEquals(standardBinding("shared"), entry.remoteBinding)
        assertEquals(entry.remoteBinding, replacement.remoteBinding)
        assertEquals(entry.remoteBinding, seed.remoteBinding)
        assertEquals(entry.remoteBinding, seeded.remoteBinding)
        assertNotEquals(entry.occurrenceId, replacement.occurrenceId)
        assertNotEquals(entry.occurrenceId, seeded.occurrenceId)
    }

    @Test
    fun v6PlayQueueAndEnqueueNextRoundTripQualifiedBinding() {
        val standard = PlaybackQueueSeed.from(catalogEntry("standard", KugouBackend.STANDARD))
        val lite = PlaybackQueueSeed.from(catalogEntry("lite", KugouBackend.LITE))

        val play = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            PlaybackSessionBundleCodec.encodePlayQueue(listOf(standard, lite), 1),
        ) as PlaybackDomainCommandPayload.PlayQueue
        val enqueue = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.ENQUEUE_NEXT,
            PlaybackSessionBundleCodec.encodeEnqueueNext(listOf(lite)),
        ) as PlaybackDomainCommandPayload.EnqueueNext

        assertEquals(6, PlaybackSessionContract.SCHEMA_VERSION)
        assertEquals(listOf(standard.remoteBinding, lite.remoteBinding), play.entries.map(PlaybackQueueSeed::remoteBinding))
        assertEquals(1, play.startIndex)
        assertEquals(lite.remoteBinding, enqueue.entries.single().remoteBinding)
    }

    @Test
    fun snapshotRoundTripKeepsSameCanonicalIdDifferentBackendsAndOccurrencesDistinct() {
        val standard = catalogEntry("standard-occurrence", KugouBackend.STANDARD)
        val lite = catalogEntry("lite-occurrence", KugouBackend.LITE)
        val snapshot = PlaybackEngineSnapshot(
            queueEntries = listOf(standard, lite),
            currentQueueIndex = 1,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
        )

        val restored = requireNotNull(
            PlaybackSessionBundleCodec.decodeSnapshot(PlaybackSessionBundleCodec.encodeSnapshot(snapshot)),
        )

        assertEquals(standard.song!!.id, lite.song!!.id)
        assertEquals(listOf(standard.occurrenceId, lite.occurrenceId), restored.queueEntries.map(PlaybackQueueEntry::occurrenceId))
        assertEquals(listOf(standard.remoteBinding, lite.remoteBinding), restored.queueEntries.map(PlaybackQueueEntry::remoteBinding))
        assertEquals(lite.occurrenceId, restored.currentOccurrenceId)
    }

    @Test
    fun v5AndV4RemotePayloadsRestoreAsLegacyUnknownWithoutFabricatingStandard() {
        listOf(5, 4).forEach { legacyVersion ->
            val bundle = legacyRemotePlayQueueFixture(legacyVersion)
            val decoded = PlaybackSessionBundleCodec.decodeCommand(
                PlaybackSessionContract.PLAY_QUEUE,
                bundle,
            ) as? PlaybackDomainCommandPayload.PlayQueue

            assertNotNull(decoded)
            assertEquals(
                KugouBackendProvenance.UnknownLegacy,
                decoded!!.entries.single().remoteBinding!!.provenance,
            )
            assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, decoded.entries.single().remoteBinding!!.nativeIdentity.role)
            assertEquals("shared", decoded.entries.single().remoteBinding!!.nativeIdentity.value)
        }
    }

    @Test
    fun malformedV6BindingFailsClosedAndFutureSchemaIsRejected() {
        fun valid() = PlaybackSessionBundleCodec.encodePlayQueue(
            listOf(PlaybackQueueSeed.from(catalogEntry("valid", KugouBackend.STANDARD))),
            0,
        )
        val badBackend = valid().also {
            it.firstEntry().putString("kugou_binding_backend", "future")
        }
        val badRole = valid().also {
            it.firstEntry().putString("kugou_binding_native_role", "future_role")
        }
        val blankNative = valid().also {
            it.firstEntry().putString("kugou_binding_native_value", " ")
        }
        val missingBackend = valid().also {
            it.firstEntry().remove("kugou_binding_backend")
        }
        val futureSchema = valid().also { it.putInt("schema_version", 99) }

        listOf(badBackend, badRole, blankNative, missingBackend, futureSchema).forEach { malformed ->
            assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, malformed))
        }
    }

    @Test
    fun knownStandardUsesCurrentResolverWhileLiteAndLocalNeverCallIt() = runBlocking {
        val calls = mutableListOf<RemotePlaybackSourceRequest>()
        val repository = RemotePlaybackSourceRepository { request ->
            calls += request
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val owner = RemotePlaybackSourceStateMachine(scope, repository)
        try {
            val standard = catalogEntry("standard", KugouBackend.STANDARD)
            owner.reconcile(listOf(standard), standard.occurrenceId)
            yield()
            assertEquals(1, calls.size)
            assertTrue(owner.stateFor(standard.occurrenceId) is RemotePlaybackSourceState.Failed)

            val lite = catalogEntry("lite", KugouBackend.LITE)
            owner.reconcile(listOf(lite), lite.occurrenceId)
            yield()
            assertEquals(1, calls.size)
            assertTrue(owner.stateFor(lite.occurrenceId) is RemotePlaybackSourceState.Failed)

            val local = localEntry("local")
            owner.reconcile(listOf(local), local.occurrenceId)
            yield()
            assertEquals(1, calls.size)
            assertNull(owner.stateFor(local.occurrenceId))
        } finally {
            owner.release()
            scope.cancel()
        }
    }

    @Test
    fun providerNativeBindingKeepsNativeRoleIndependentFromCanonicalSongIdentity() {
        val context = PlaybackSourceContext.KugouProviderNativeResolution(
            providerAlbumAudioId = "222",
            providerAudioId = "333",
            providerAlbumId = "444",
            providerHash = "0123456789abcdef0123456789abcdef",
            rankIdentityKey = "rank:1:kugou-album-audio:222",
        )
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("rank"),
            song = null,
            source = PlaybackQueueSource.ProviderNativeRemote,
            sourceContext = context,
            remoteBinding = KugouRemoteBinding(
                provenance = KugouBackendProvenance.UnknownLegacy,
                nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "222"),
            ),
            presentation = PlaybackPresentation(
                title = "Provider Only",
                artist = "Artist",
                playbackAccess = PlaybackAccess.Unresolved,
            ),
            rankIdentityKey = context.rankIdentityKey,
        )

        assertNull(entry.song)
        assertEquals(KugouNativeIdentityRole.ALBUM_AUDIO_ID, entry.remoteBinding!!.nativeIdentity.role)
        assertEquals("222", entry.remoteBinding!!.nativeIdentity.value)
    }

    @Test
    fun mixedQueueV6RoundTripPreservesPerOccurrenceAuthorityWithoutQueueGlobalBackend() {
        val standard = catalogEntry("mixed-standard", KugouBackend.STANDARD)
        val lite = catalogEntry("mixed-lite", KugouBackend.LITE)
        val legacy = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("mixed-legacy"),
            song = remoteSong(),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val rankContext = PlaybackSourceContext.KugouProviderNativeResolution(
            providerAlbumAudioId = "222",
            providerAudioId = "333",
            providerAlbumId = "444",
            providerHash = "0123456789abcdef0123456789abcdef",
            rankIdentityKey = "rank:1:kugou-album-audio:222",
        )
        val rank = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("mixed-rank"),
            song = null,
            source = PlaybackQueueSource.ProviderNativeRemote,
            sourceContext = rankContext,
            presentation = PlaybackPresentation(
                title = "Rank",
                artist = "Artist",
                playbackAccess = PlaybackAccess.Unresolved,
            ),
            rankIdentityKey = rankContext.rankIdentityKey,
        )
        val cloud = cloudTestEntry().copy(occurrenceId = PlaybackQueueEntryId("mixed-cloud"))
        val local = localEntry("mixed-local")
        val managed = localEntry("mixed-managed").copy(
            source = PlaybackQueueSource.ManagedDownload,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("file:///managed/mixed-managed.mp3"),
        )
        val queue = listOf(standard, lite, legacy, rank, cloud, local, managed)

        val restored = requireNotNull(
            PlaybackSessionBundleCodec.decodeSnapshot(
                PlaybackSessionBundleCodec.encodeSnapshot(
                    PlaybackEngineSnapshot(
                        queueEntries = queue,
                        currentQueueIndex = 0,
                        playbackMode = PlaybackMode.Sequential,
                        phase = PlaybackPhase.Ready,
                    ),
                ),
            ),
        ).queueEntries

        assertEquals(queue.map(PlaybackQueueEntry::occurrenceId), restored.map(PlaybackQueueEntry::occurrenceId))
        assertEquals(queue.map(PlaybackQueueEntry::source), restored.map(PlaybackQueueEntry::source))
        assertEquals(queue.map(PlaybackQueueEntry::sourceContext), restored.map(PlaybackQueueEntry::sourceContext))
        assertEquals(queue.map(PlaybackQueueEntry::remoteBinding), restored.map(PlaybackQueueEntry::remoteBinding))
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), restored[0].remoteBinding!!.provenance)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), restored[1].remoteBinding!!.provenance)
        assertEquals(KugouBackendProvenance.UnknownLegacy, restored[2].remoteBinding!!.provenance)
        assertEquals(KugouBackendProvenance.UnknownLegacy, restored[3].remoteBinding!!.provenance)
        assertNull(restored[4].remoteBinding)
        assertNull(restored[5].remoteBinding)
        assertNull(restored[6].remoteBinding)
    }

    private fun catalogEntry(occurrence: String, backend: KugouBackend): PlaybackQueueEntry =
        PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrence),
            song = remoteSong(),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = binding(backend, "shared"),
        )

    private fun standardBinding(nativeId: String) = binding(KugouBackend.STANDARD, nativeId)

    private fun binding(backend: KugouBackend, nativeId: String) = KugouRemoteBinding(
        provenance = KugouBackendProvenance.Known(backend),
        nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, nativeId),
    )

    private fun remoteSong(): Song {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "shared")
        return Song(
            id = ref.canonicalId(),
            hash = "HASH-SHARED",
            title = "Shared",
            artist = "Samoyed",
            album = null,
            artworkUrl = null,
            durationMs = 120_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )
    }

    private fun localEntry(id: String) = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(id),
        song = Song(
            id = "local-$id",
            hash = null,
            title = id,
            artist = "Local",
            album = null,
            artworkUrl = null,
            durationMs = 120_000L,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Free,
        ),
        source = PlaybackQueueSource.LocalLibrary,
        sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/$id"),
    )

    private fun legacyRemotePlayQueueFixture(version: Int): Bundle {
        val entry = Bundle().apply {
            putString("song_id", remoteSong().id)
            putString("hash", "HASH-SHARED")
            putString("title", "Shared")
            putString("artist", "Samoyed")
            putLong("duration_ms", 120_000L)
            putString("quality", AudioQuality.Standard.name)
            putString("access_type", "unresolved")
            putString("source", PlaybackQueueSource.RemoteCatalog.name)
            putString("context_type", "remote")
            putBundle("presentation", Bundle().apply {
                putString("title", "Shared")
                putString("artist", "Samoyed")
                putLong("duration", 120_000L)
                putString("access", "unresolved")
                putString("artwork_seed", "Shared")
            })
        }
        return Bundle().apply {
            putInt("schema_version", version)
            putParcelableArrayList("entries", arrayListOf(entry))
            putInt("start_index", 0)
        }
    }

    private fun Bundle.firstEntry(): Bundle =
        requireNotNull(getParcelableArrayList("entries", Bundle::class.java)?.single())
}
