package com.wenking.samoyedmusic.playback

import androidx.media3.common.Player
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
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePlaybackSourceStateMachineTest {
    @Test
    fun `manual singleton navigation keeps resolved occurrence without a new provider request`() = runBlocking {
        Harness().use { h ->
            val engine = TestPlaybackEngine()
            val coordinator = ServicePlaybackCoordinator(engine,
                sourceAdapter = Media3PlaybackSourceAdapter(PlaybackSourceResolver {
                    PlaybackSourceResolution.Resolved(ResolvedPlaybackSource.DeterministicDemo("singleton.wav"))
                }), remoteSourceStateMachine = h.owner)
            assertTrue(coordinator.replaceQueue(listOf(remoteEntry("singleton")), 0, false))
            h.repository.calls.single().result.complete(success("singleton"))
            yield()
            val id = coordinator.snapshot.currentOccurrence!!.occurrenceId
            val accepted = h.owner.stateFor(id)
            val mutations = engine.playlistMutationCount
            repeat(3) {
                assertTrue(coordinator.navigateManually(PlaybackTraversalCommand.ExplicitPrevious))
                assertTrue(coordinator.navigateManually(PlaybackTraversalCommand.ExplicitNext))
            }
            assertEquals(1, h.repository.calls.size)
            assertSame(accepted, h.owner.stateFor(id))
            assertEquals(id, coordinator.snapshot.currentOccurrence!!.occurrenceId)
            assertEquals(mutations, engine.playlistMutationCount)
            assertEquals(1, coordinator.snapshot.queueEntries.size)
            coordinator.release()
        }
    }

    @Test
    fun `qualified Lite occurrence carries HiRes preference and exact manual intent through shared source state machine`() = runBlocking {
        Harness(initialRequestedQuality = AudioQuality.HiRes).use { harness ->
            val id = "42"
            val entry = remoteEntry("lite-vip", nativeId = id).copy(
                remoteBinding = KugouRemoteBinding(
                    KugouBackendProvenance.Known(KugouBackend.LITE),
                    KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, id),
                ),
                song = remoteSong(id).copy(hash = "0123456789abcdef0123456789abcdef"),
            )
            var current = true
            fun guarded(uri: String, quality: AudioQuality) = RemotePlaybackSourceResult.Success(
                RemotePlayableSource(uri, quality, guard = object : RemotePlaybackSourceGuard {
                    override val exactUri = uri
                    override fun isCurrent(): Boolean = current
                }),
            )
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            val preference = harness.repository.calls.single()
            assertEquals(AudioQuality.HiRes, preference.request.requestedQuality)
            assertEquals(RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK, preference.request.qualityIntent)
            assertEquals(entry.remoteBinding, preference.request.remoteBinding)
            preference.result.complete(guarded("https://fsandroid.kugou.com/sq.flac", AudioQuality.SuperQuality))
            yield()
            assertEquals(
                AudioQuality.SuperQuality,
                (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Resolved).source.resolvedQuality,
            )

            assertTrue(harness.owner.requestQualitySwitch(entry.occurrenceId, AudioQuality.HiRes))
            val manual = harness.repository.calls.last()
            assertEquals(RemotePlaybackQualityIntent.EXACT_MANUAL, manual.request.qualityIntent)
            manual.result.complete(guarded("https://fsandroid.kugou.com/another-sq.flac", AudioQuality.SuperQuality))
            yield()
            assertNull(harness.owner.pendingQualitySwitchCandidateFor(entry.occurrenceId))
            assertEquals(
                AudioQuality.SuperQuality,
                (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Resolved).source.resolvedQuality,
            )

            assertTrue(harness.owner.requestQualitySwitch(entry.occurrenceId, AudioQuality.HiRes))
            harness.repository.calls.last().result.complete(
                RemotePlaybackSourceResult.Success(RemotePlayableSource("https://fsandroid.kugou.com/unguarded.flac", AudioQuality.HiRes)),
            )
            yield()
            assertNull(harness.owner.pendingQualitySwitchCandidateFor(entry.occurrenceId))

            assertTrue(harness.owner.requestQualitySwitch(entry.occurrenceId, AudioQuality.HiRes))
            harness.repository.calls.last().result.complete(guarded("https://fsandroid.kugou.com/hi.flac", AudioQuality.HiRes))
            yield()
            val candidate = checkNotNull(harness.owner.pendingQualitySwitchCandidateFor(entry.occurrenceId))
            assertTrue(harness.owner.commitQualitySwitch(entry.occurrenceId, candidate.attemptId))
            assertEquals(AudioQuality.HiRes, (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Resolved).source.resolvedQuality)
            current = false
            harness.owner.expireInvalidSources()
            assertEquals(RemotePlaybackSourceFailure.AccessDenied, (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Failed).failure)
            assertTrue(entry.occurrenceId in harness.owner.takeRetiredSourceOccurrences())
        }
    }

    @Test
    fun `current remote occurrence starts exactly one request with backward compatible standard quality`() = runBlocking {
        Harness().use { harness ->
            val entry = remoteEntry("a", nativeId = "mix-a", access = PlaybackAccess.Unresolved)

            harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)

            assertEquals(1, harness.repository.calls.size)
            val request = harness.repository.calls.single().request
            val identity = request.identity as RemotePlaybackSourceIdentity.CanonicalCatalog
            assertEquals(RemoteCatalogRef.parseCanonicalId(entry.song!!.id), identity.catalogRef)
            assertEquals(entry.song!!.hash, request.fileHash)
            assertEquals(entry.song!!.playbackAccess, request.playbackAccess)
            assertEquals(entry.song!!.providerAlbumAudioId, request.albumAudioId)
            assertEquals(entry.song!!.providerAlbumId, request.albumId)
            assertEquals(AudioQuality.Standard, request.requestedQuality)
            assertEquals(RemotePlaybackSourceState.Resolving(1L), harness.owner.stateFor(entry.occurrenceId))
        }
    }

    @Test
    fun `authoritative remote source request samples global playback preference`() = runBlocking {
        Harness(initialRequestedQuality = AudioQuality.HiRes).use { harness ->
            val entry = remoteEntry("requested-hires")

            harness.owner.reconcile(listOf(entry), entry.occurrenceId)

            assertEquals(AudioQuality.HiRes, harness.repository.calls.single().request.requestedQuality)
        }
    }

    @Test
    fun `non current remote occurrences do not resolve`() = runBlocking {
        Harness().use { harness ->
            val first = remoteEntry("a")
            val second = remoteEntry("b")

            harness.owner.reconcile(listOf(first, second), first.occurrenceId)

            assertEquals(1, harness.repository.calls.size)
            val identity = harness.repository.calls.single().request.identity as RemotePlaybackSourceIdentity.CanonicalCatalog
            assertEquals(first.song!!.id, identity.catalogRef.canonicalId())
            assertNull(harness.owner.stateFor(second.occurrenceId))
        }
    }

    @Test
    fun `provider native rank occurrence emits typed request without canonical catalog identity`() = runBlocking {
        Harness().use { harness ->
            val entry = providerNativeRankEntry("rank-provider")

            harness.owner.reconcile(listOf(entry), entry.occurrenceId)

            val request = harness.repository.calls.single().request
            val identity = request.identity as RemotePlaybackSourceIdentity.KugouProviderNative
            assertEquals("222", identity.albumAudioId)
            assertEquals("444", identity.albumId)
            assertEquals("0123456789abcdef0123456789abcdef", request.fileHash)
            assertEquals(PlaybackAccess.Unresolved, request.playbackAccess)
            assertNull(entry.song)
        }
    }

    @Test
    fun `current change cancels abandoned resolving attempt and resets it to unresolved`() = runBlocking {
        Harness().use { harness ->
            val remote = remoteEntry("remote")
            val local = localEntry("local")

            harness.owner.reconcile(listOf(remote, local), remote.occurrenceId)
            harness.owner.reconcile(listOf(remote, local), local.occurrenceId)
            yield()

            assertEquals(RemotePlaybackSourceState.Unresolved, harness.owner.stateFor(remote.occurrenceId))
            assertEquals(1L, harness.owner.attemptIdFor(remote.occurrenceId))
            assertEquals(1, harness.repository.cancelledRequests)
        }
    }

    @Test
    fun `old completion after current change is discarded`() = runBlocking {
        Harness(ControlledRemoteRepository(ignoreCancellation = true)).use { harness ->
            val remote = remoteEntry("remote")
            val local = localEntry("local")

            harness.owner.reconcile(listOf(remote, local), remote.occurrenceId)
            val oldCall = harness.repository.calls.single()
            harness.owner.reconcile(listOf(remote, local), local.occurrenceId)
            oldCall.result.complete(success("stale"))
            yield()

            assertEquals(RemotePlaybackSourceState.Unresolved, harness.owner.stateFor(remote.occurrenceId))
        }
    }

    @Test
    fun `accepted success remains resolved after current changes`() = runBlocking {
        Harness().use { harness ->
            val remote = remoteEntry("remote")
            val local = localEntry("local")

            harness.owner.reconcile(listOf(remote, local), remote.occurrenceId)
            harness.repository.calls.single().result.complete(success("accepted"))
            yield()
            val accepted = harness.owner.stateFor(remote.occurrenceId)
            assertTrue(accepted is RemotePlaybackSourceState.Resolved)

            harness.owner.reconcile(listOf(remote, local), local.occurrenceId)

            assertEquals(accepted, harness.owner.stateFor(remote.occurrenceId))
        }
    }

    @Test
    fun `retry increments attempt and old attempt cannot overwrite newer result`() = runBlocking {
        Harness(ControlledRemoteRepository(ignoreCancellation = true)).use { harness ->
            val remote = remoteEntry("remote")
            val local = localEntry("local")

            harness.owner.reconcile(listOf(remote, local), remote.occurrenceId)
            val firstCall = harness.repository.calls.single()
            harness.owner.reconcile(listOf(remote, local), local.occurrenceId)
            harness.owner.reconcile(listOf(remote, local), remote.occurrenceId)
            val secondCall = harness.repository.calls[1]

            assertEquals(2L, harness.owner.attemptIdFor(remote.occurrenceId))
            secondCall.result.complete(success("new"))
            yield()
            val accepted = harness.owner.stateFor(remote.occurrenceId) as RemotePlaybackSourceState.Resolved
            assertEquals("https://example.test/new.mp3", accepted.source.uri)

            firstCall.result.complete(RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing))
            yield()
            assertEquals(accepted, harness.owner.stateFor(remote.occurrenceId))
        }
    }

    @Test
    fun `provider native rank reselection increments generation and stale source cannot leak`() = runBlocking {
        Harness(ControlledRemoteRepository(ignoreCancellation = true)).use { harness ->
            val rank = providerNativeRankEntry("rank-provider-generation")
            val local = localEntry("local-provider-generation")
            val entries = listOf(rank, local)

            harness.owner.reconcile(entries, rank.occurrenceId)
            val firstCall = harness.repository.calls.single()
            harness.owner.reconcile(entries, local.occurrenceId)
            harness.owner.reconcile(entries, rank.occurrenceId)
            val secondCall = harness.repository.calls[1]

            assertEquals(2L, harness.owner.attemptIdFor(rank.occurrenceId))
            assertTrue(firstCall.request.identity is RemotePlaybackSourceIdentity.KugouProviderNative)
            assertTrue(secondCall.request.identity is RemotePlaybackSourceIdentity.KugouProviderNative)

            secondCall.result.complete(success("provider-current"))
            yield()
            val accepted = harness.owner.stateFor(rank.occurrenceId) as RemotePlaybackSourceState.Resolved
            assertEquals("https://example.test/provider-current.mp3", accepted.source.uri)

            firstCall.result.complete(success("provider-stale"))
            yield()
            assertEquals(accepted, harness.owner.stateFor(rank.occurrenceId))
        }
    }

    @Test
    fun `stale Standard result cannot publish after same occurrence authority changes to Lite`() = runBlocking {
        Harness(ControlledRemoteRepository(ignoreCancellation = true)).use { harness ->
            val occurrence = "backend-authority"
            val standard = remoteEntry(occurrence).copy(
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, occurrence),
                ),
            )
            val lite = standard.copy(
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.Known(KugouBackend.LITE),
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, occurrence),
                ),
            )

            harness.owner.reconcile(listOf(standard), standard.occurrenceId)
            val standardCall = harness.repository.calls.single()

            harness.owner.reconcile(listOf(lite), lite.occurrenceId)
            assertEquals(2, harness.repository.calls.size)
            val liteCall = harness.repository.calls.last()
            assertEquals(AudioQuality.Standard, liteCall.request.requestedQuality)
            assertTrue(harness.owner.stateFor(lite.occurrenceId) is RemotePlaybackSourceState.Resolving)

            standardCall.result.complete(success("stale-standard"))
            yield()

            assertEquals(2, harness.repository.calls.size)
            assertTrue(harness.owner.stateFor(lite.occurrenceId) is RemotePlaybackSourceState.Resolving)
            liteCall.result.complete(success("lite-without-guard"))
            yield()
            assertTrue(harness.owner.stateFor(lite.occurrenceId) is RemotePlaybackSourceState.Failed)
        }
    }

    @Test
    fun `reentrant authority replacement keeps new active job owned after old finalizer`() = runBlocking {
        Harness(ControlledRemoteRepository(ignoreCancellation = true)).use { harness ->
            val occurrence = "reentrant-authority"
            val original = remoteEntry(occurrence).copy(
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, occurrence),
                ),
            )
            val replacement = original.copy(
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.UnknownLegacy,
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, occurrence),
                ),
            )
            var replaced = false
            harness.owner.setStateObserver {
                if (!replaced && harness.owner.stateFor(original.occurrenceId) is RemotePlaybackSourceState.Resolved) {
                    replaced = true
                    harness.owner.reconcile(listOf(replacement), replacement.occurrenceId)
                }
            }

            harness.owner.reconcile(listOf(original), original.occurrenceId)
            val oldCall = harness.repository.calls.single()
            oldCall.result.complete(success("old-authority"))
            yield()

            assertTrue(replaced)
            assertEquals(2, harness.repository.calls.size)
            assertEquals(RemotePlaybackSourceState.Resolving(1L), harness.owner.stateFor(original.occurrenceId))

            harness.repository.calls[1].result.complete(success("new-authority"))
            yield()

            val resolved = harness.owner.stateFor(original.occurrenceId) as? RemotePlaybackSourceState.Resolved
            assertEquals("https://example.test/new-authority.mp3", resolved?.source?.uri)
        }
    }

    @Test
    fun `remove deletes only removed occurrence source slot`() = runBlocking {
        Harness().use { harness ->
            val first = remoteEntry("a")
            val second = remoteEntry("b")

            harness.owner.reconcile(listOf(first, second), first.occurrenceId)
            harness.repository.calls[0].result.complete(success("a"))
            yield()
            harness.owner.reconcile(listOf(first, second), second.occurrenceId)
            harness.repository.calls[1].result.complete(success("b"))
            yield()

            val secondState = harness.owner.stateFor(second.occurrenceId)
            harness.owner.reconcile(listOf(second), second.occurrenceId)

            assertNull(harness.owner.stateFor(first.occurrenceId))
            assertEquals(secondState, harness.owner.stateFor(second.occurrenceId))
        }
    }

    @Test
    fun `clear deletes every remote source slot`() = runBlocking {
        Harness().use { harness ->
            val first = remoteEntry("a")
            val second = remoteEntry("b")
            harness.owner.reconcile(listOf(first, second), first.occurrenceId)
            harness.repository.calls[0].result.complete(success("a"))
            yield()
            harness.owner.reconcile(listOf(first, second), second.occurrenceId)

            harness.owner.reconcile(emptyList(), null)

            assertNull(harness.owner.stateFor(first.occurrenceId))
            assertNull(harness.owner.stateFor(second.occurrenceId))
            assertEquals(1, harness.repository.cancelledRequests)
        }
    }

    @Test
    fun `replacement invalidates all old occurrence slots`() = runBlocking {
        Harness().use { harness ->
            val old = remoteEntry("old")
            val replacement = remoteEntry("replacement")
            harness.owner.reconcile(listOf(old), old.occurrenceId)
            harness.repository.calls[0].result.complete(success("old"))
            yield()

            harness.owner.reconcile(listOf(replacement), replacement.occurrenceId)

            assertNull(harness.owner.stateFor(old.occurrenceId))
            assertEquals(RemotePlaybackSourceState.Resolving(1L), harness.owner.stateFor(replacement.occurrenceId))
            assertEquals(2, harness.repository.calls.size)
        }
    }

    @Test
    fun `survivor index movement preserves source state by occurrence ID`() = runBlocking {
        Harness().use { harness ->
            val remote = remoteEntry("remote")
            val local = localEntry("local")
            harness.owner.reconcile(listOf(remote, local), remote.occurrenceId)
            harness.repository.calls.single().result.complete(success("remote"))
            yield()
            val resolved = harness.owner.stateFor(remote.occurrenceId)

            harness.owner.reconcile(listOf(local, remote), local.occurrenceId)
            harness.owner.reconcile(listOf(local, remote), remote.occurrenceId)

            assertEquals(resolved, harness.owner.stateFor(remote.occurrenceId))
            assertEquals(1, harness.repository.calls.size)
        }
    }

    @Test
    fun `duplicate songs have independent occurrence source state`() = runBlocking {
        Harness().use { harness ->
            val song = remoteSong("same-native")
            val first = remoteEntry("first", song = song)
            val second = remoteEntry("second", song = song)
            assertEquals(first.song!!.id, second.song!!.id)

            harness.owner.reconcile(listOf(first, second), first.occurrenceId)
            harness.repository.calls[0].result.complete(success("first"))
            yield()
            harness.owner.reconcile(listOf(first, second), second.occurrenceId)

            assertTrue(harness.owner.stateFor(first.occurrenceId) is RemotePlaybackSourceState.Resolved)
            assertEquals(RemotePlaybackSourceState.Resolving(1L), harness.owner.stateFor(second.occurrenceId))
            assertEquals(2, harness.repository.calls.size)
        }
    }

    @Test
    fun `duplicate songs expose favorite metadata only for the exact current occurrence`() = runBlocking {
        Harness().use { harness ->
            val coordinator = coordinator(harness.owner)
            val duplicate = remoteSong("same-native")
            val first = remoteEntry("first-metadata", song = duplicate)
            val second = remoteEntry("second-metadata", song = duplicate)
            try {
                assertTrue(coordinator.replaceQueue(listOf(first, second), 0, true))
                harness.repository.calls[0].result.complete(success("first", writeTag = "first"))
                yield()
                assertEquals("hash-first", coordinator.snapshot.favoriteWriteMetadata?.providerHash)

                val secondOccurrence = coordinator.snapshot.queueEntries[1].occurrenceId
                assertTrue(coordinator.playOccurrence(secondOccurrence))
                assertNull(coordinator.snapshot.favoriteWriteMetadata)

                harness.repository.calls[1].result.complete(success("second", writeTag = "second"))
                yield()
                assertEquals(secondOccurrence, coordinator.snapshot.currentOccurrence?.occurrenceId)
                assertEquals("hash-second", coordinator.snapshot.favoriteWriteMetadata?.providerHash)
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun `source completion order cannot mutate queue or shuffle order`() = runBlocking {
        Harness(ControlledRemoteRepository(ignoreCancellation = true)).use { harness ->
            val first = remoteEntry("a")
            val second = remoteEntry("b")
            val entries = listOf(first, second)
            val queueOrder = entries.map(PlaybackQueueEntry::occurrenceId)
            val traversal = PlaybackTraversalSession(listOf(second.occurrenceId, first.occurrenceId))

            harness.owner.reconcile(entries, first.occurrenceId)
            val firstCall = harness.repository.calls[0]
            harness.owner.reconcile(entries, second.occurrenceId)
            val secondCall = harness.repository.calls[1]
            secondCall.result.complete(success("second"))
            firstCall.result.complete(success("first-stale"))
            yield()

            assertEquals(queueOrder, entries.map(PlaybackQueueEntry::occurrenceId))
            assertEquals(listOf(second.occurrenceId, first.occurrenceId), traversal.shuffleOrder)
        }
    }

    @Test
    fun `every A3 failure maps stably without changing occurrence identity`() = runBlocking {
        val failures = listOf<RemotePlaybackSourceFailure>(
            RemotePlaybackSourceFailure.InvalidSource("raw-secret-invalid-source"),
            RemotePlaybackSourceFailure.Transport(RemoteDataError.Unknown("raw-secret-transport")),
            RemotePlaybackSourceFailure.DeviceValidationRequired,
            RemotePlaybackSourceFailure.AuthRequired,
            RemotePlaybackSourceFailure.VipRequired,
            RemotePlaybackSourceFailure.AccessDenied,
            RemotePlaybackSourceFailure.Unavailable("raw-secret-unavailable"),
            RemotePlaybackSourceFailure.SourceMissing,
            RemotePlaybackSourceFailure.InvalidResponse,
            RemotePlaybackSourceFailure.ProtocolFailure("raw-secret-protocol"),
            RemotePlaybackSourceFailure.Unknown("raw-secret-unknown"),
        )

        failures.forEachIndexed { index, failure ->
            val mapped = failure.toPlaybackError()
            if (failure is RemotePlaybackSourceFailure.InvalidSource) {
                assertTrue(mapped is PlaybackError.UnsupportedSource)
            } else {
                assertTrue(mapped is PlaybackError.SourceUnavailable)
            }
            assertFalse(mapped.detail.orEmpty().contains("raw-secret"))

            Harness().use { harness ->
                val entry = remoteEntry("failure-$index")
                harness.owner.reconcile(listOf(entry), entry.occurrenceId)
                harness.repository.calls.single().result.complete(RemotePlaybackSourceResult.Failure(failure))
                yield()

                assertEquals(RemotePlaybackSourceState.Failed(failure), harness.owner.stateFor(entry.occurrenceId))
                assertEquals(entry.occurrenceId, entry.occurrenceId)
            }
        }
    }

    @Test
    fun `failed same item reselect retries exactly once`() = runBlocking {
        Harness().use { harness ->
            val entry = remoteEntry("remote")
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            harness.repository.calls.single().result.complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            )
            yield()

            assertTrue(harness.owner.onReselected(entry.occurrenceId))
            assertFalse(harness.owner.onReselected(entry.occurrenceId))

            assertEquals(2, harness.repository.calls.size)
            assertEquals(2L, harness.owner.attemptIdFor(entry.occurrenceId))
        }
    }

    @Test
    fun `Play on failed current retries exactly once`() = runBlocking {
        Harness().use { harness ->
            val entry = remoteEntry("remote")
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            harness.repository.calls.single().result.complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AccessDenied),
            )
            yield()

            assertTrue(harness.owner.onPlayRequested())
            assertFalse(harness.owner.onPlayRequested())

            assertEquals(2, harness.repository.calls.size)
            assertEquals(RemotePlaybackSourceState.Resolving(2L), harness.owner.stateFor(entry.occurrenceId))
        }
    }

    @Test
    fun `Play while already resolving does not duplicate request`() = runBlocking {
        Harness().use { harness ->
            val entry = remoteEntry("remote")
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)

            repeat(5) { assertFalse(harness.owner.onPlayRequested()) }

            assertEquals(1, harness.repository.calls.size)
            assertEquals(1L, harness.owner.attemptIdFor(entry.occurrenceId))
        }
    }

    @Test
    fun `production Play bridge while resolving does not duplicate repository request`() = runBlocking {
        Harness().use { harness ->
            val entry = remoteEntry("remote")
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            val callback = callback(harness.owner::onPlayRequested)

            callback.onPlayerInteractionFinished(playPauseCommands(), finalPlayWhenReady = true)

            assertEquals(1, harness.repository.calls.size)
            assertEquals(RemotePlaybackSourceState.Resolving(1L), harness.owner.stateFor(entry.occurrenceId))
        }
    }

    @Test
    fun `failed current remote production Play bridge starts exactly one retry attempt`() = runBlocking {
        Harness().use { harness ->
            val entry = remoteEntry("remote")
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            harness.repository.calls.single().result.complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            )
            yield()
            val callback = callback(harness.owner::onPlayRequested)

            callback.onPlayerInteractionFinished(playPauseCommands(), finalPlayWhenReady = true)

            assertEquals(2, harness.repository.calls.size)
            assertEquals(RemotePlaybackSourceState.Resolving(2L), harness.owner.stateFor(entry.occurrenceId))
            assertEquals(2L, harness.owner.attemptIdFor(entry.occurrenceId))
        }
    }

    @Test
    fun `production playOccurrence reselects failed current occurrence exactly once`() = runBlocking {
        Harness().use { harness ->
            val coordinator = coordinator(harness.owner)
            val seed = remoteEntry("remote")
            assertTrue(coordinator.replaceQueue(listOf(seed), startIndex = 0, playWhenReady = true))
            val currentId = coordinator.snapshot.currentOccurrence!!.occurrenceId
            harness.repository.calls.single().result.complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            )
            yield()

            assertTrue(coordinator.playOccurrence(currentId))

            assertEquals(2, harness.repository.calls.size)
            assertEquals(RemotePlaybackSourceState.Resolving(2L), harness.owner.stateFor(currentId))
            coordinator.release()
        }
    }

    @Test
    fun `production playOccurrence switch to failed occurrence reconciles one retry without reselect duplicate`() =
        runBlocking {
            Harness().use { harness ->
                val coordinator = coordinator(harness.owner)
                assertTrue(
                    coordinator.replaceQueue(
                        listOf(remoteEntry("first"), remoteEntry("second")),
                        startIndex = 0,
                        playWhenReady = true,
                    ),
                )
                val firstId = coordinator.snapshot.queueEntries[0].occurrenceId
                val secondId = coordinator.snapshot.queueEntries[1].occurrenceId
                completeCurrentWithFailure(harness)

                assertTrue(coordinator.playOccurrence(secondId))
                completeCurrentWithFailure(harness)
                assertTrue(coordinator.playOccurrence(firstId))
                completeCurrentWithFailure(harness)
                val callsBeforeSwitch = harness.repository.calls.size

                assertTrue(coordinator.playOccurrence(secondId))

                assertEquals(callsBeforeSwitch + 1, harness.repository.calls.size)
                assertEquals(RemotePlaybackSourceState.Resolving(2L), harness.owner.stateFor(secondId))
                assertEquals(2L, harness.owner.attemptIdFor(secondId))
                coordinator.release()
            }
        }

    @Test
    fun `rapid Next then Previous fences every abandoned attempt`() = runBlocking {
        Harness(ControlledRemoteRepository(ignoreCancellation = true)).use { harness ->
            val first = remoteEntry("a")
            val second = remoteEntry("b")
            val entries = listOf(first, second)

            harness.owner.reconcile(entries, first.occurrenceId)
            val firstAttempt = harness.repository.calls[0]
            harness.owner.reconcile(entries, second.occurrenceId)
            val secondAttempt = harness.repository.calls[1]
            harness.owner.reconcile(entries, first.occurrenceId)
            val latestFirstAttempt = harness.repository.calls[2]

            secondAttempt.result.complete(success("stale-b"))
            firstAttempt.result.complete(success("stale-a"))
            latestFirstAttempt.result.complete(success("accepted-a"))
            yield()

            val resolved = harness.owner.stateFor(first.occurrenceId) as RemotePlaybackSourceState.Resolved
            assertEquals("https://example.test/accepted-a.mp3", resolved.source.uri)
            assertEquals(RemotePlaybackSourceState.Unresolved, harness.owner.stateFor(second.occurrenceId))
            assertEquals(2L, harness.owner.attemptIdFor(first.occurrenceId))
            assertEquals(1L, harness.owner.attemptIdFor(second.occurrenceId))
            assertEquals(3, harness.repository.calls.size)
        }
    }

    @Test
    fun `local and deterministic entries make zero A3 calls and create no slots`() = runBlocking {
        Harness().use { harness ->
            val local = localEntry("local")
            val deterministic = deterministicEntry("demo")

            harness.owner.reconcile(listOf(local, deterministic), local.occurrenceId)
            harness.owner.reconcile(listOf(local, deterministic), deterministic.occurrenceId)

            assertTrue(harness.repository.calls.isEmpty())
            assertNull(harness.owner.stateFor(local.occurrenceId))
            assertNull(harness.owner.stateFor(deterministic.occurrenceId))
        }
    }

    @Test
    fun `malformed canonical remote identity fails safely without repository call`() = runBlocking {
        Harness().use { harness ->
            val malformed = remoteEntry("bad", songId = "remote_kugou_song_***not-base64***")

            harness.owner.reconcile(listOf(malformed), malformed.occurrenceId)

            val failed = harness.owner.stateFor(malformed.occurrenceId) as RemotePlaybackSourceState.Failed
            assertTrue(failed.failure is RemotePlaybackSourceFailure.InvalidSource)
            assertTrue(failed.remotePlaybackErrorOrNull() is PlaybackError.UnsupportedSource)
            assertTrue(harness.repository.calls.isEmpty())
        }
    }

    @Test
    fun `controller observer reconnect does not own or restart source attempt`() = runBlocking {
        Harness().use { harness ->
            val entry = remoteEntry("remote")
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)

            repeat(4) {
                harness.owner.setStateObserver(null)
                harness.owner.setStateObserver { }
                harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            }

            assertEquals(1, harness.repository.calls.size)
            assertEquals(RemotePlaybackSourceState.Resolving(1L), harness.owner.stateFor(entry.occurrenceId))
        }
    }

    @Test
    fun `remote state projects structural preparing and stable error semantics`() {
        assertTrue(RemotePlaybackSourceState.Unresolved.isRemoteSourcePreparing())
        assertTrue(RemotePlaybackSourceState.Resolving(7L).isRemoteSourcePreparing())
        assertFalse(RemotePlaybackSourceState.Resolved(playable("ready")).isRemoteSourcePreparing())
        assertNull(RemotePlaybackSourceState.Resolved(playable("ready")).remotePlaybackErrorOrNull())
        assertTrue(
            RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing).remotePlaybackErrorOrNull()
                is PlaybackError.SourceUnavailable,
        )
    }

    @Test
    fun `coordinator snapshot exposes effective provider fallback quality for current occurrence`() = runBlocking {
        Harness(initialRequestedQuality = AudioQuality.HiRes).use { harness ->
            val coordinator = coordinator(harness.owner)
            try {
                val entry = remoteEntry(
                    occurrence = "fallback-quality",
                    song = remoteSong("fallback-quality").copy(quality = AudioQuality.HiRes),
                )
                assertTrue(coordinator.replaceQueue(listOf(entry), startIndex = 0, playWhenReady = true))
                assertEquals(AudioQuality.HiRes, harness.repository.calls.single().request.requestedQuality)

                harness.repository.calls.single().result.complete(
                    RemotePlaybackSourceResult.Success(
                        RemotePlayableSource("https://example.test/fallback.mp3", AudioQuality.Standard),
                    ),
                )
                yield()

                assertEquals(AudioQuality.Standard, coordinator.snapshot.resolvedPlaybackQuality)
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun `changing global preference does not replace or restart current resolved occurrence`() = runBlocking {
        Harness(initialRequestedQuality = AudioQuality.Standard).use { harness ->
            val coordinator = coordinator(harness.owner)
            try {
                val entry = remoteEntry("stable-current")
                assertTrue(coordinator.replaceQueue(listOf(entry), 0, true))
                val currentOccurrence = checkNotNull(coordinator.snapshot.currentOccurrence)
                harness.repository.calls.single().result.complete(
                    RemotePlaybackSourceResult.Success(
                        RemotePlayableSource("https://example.test/stable.mp3", AudioQuality.Standard),
                    ),
                )
                yield()
                val accepted = harness.owner.stateFor(currentOccurrence.occurrenceId)
                assertEquals(1, harness.repository.calls.size)

                harness.requestedQuality = AudioQuality.HiRes
                harness.owner.reconcile(coordinator.snapshot.queueEntries, currentOccurrence.occurrenceId)

                assertEquals(1, harness.repository.calls.size)
                assertSame(accepted, harness.owner.stateFor(currentOccurrence.occurrenceId))
                assertEquals(AudioQuality.Standard, coordinator.snapshot.resolvedPlaybackQuality)
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun `R2 keeps override occurrence keyed while durable global preference stays song independent`() {
        val source = java.io.File(
            "src/main/java/com/wenking/samoyedmusic/playback/RemotePlaybackSourceStateMachine.kt",
        ).readText()
        val preferenceSource = java.io.File(
            "src/main/java/com/wenking/samoyedmusic/playback/GlobalPlaybackQualityPreference.kt",
        ).readText()

        assertTrue(source.contains("OccurrencePlaybackQualityOverride"))
        assertTrue(source.contains("occurrenceId: PlaybackQueueEntryId"))
        assertFalse(source.contains("Map<SongId"))
        assertFalse(preferenceSource.contains("OccurrencePlaybackQualityOverride"))
        assertFalse(preferenceSource.contains("Song.id"))
    }

    @Test
    fun `coordinator snapshot preserves null when provider cannot prove current quality`() = runBlocking {
        Harness().use { harness ->
            val coordinator = coordinator(harness.owner)
            try {
                assertTrue(coordinator.replaceQueue(listOf(remoteEntry("unknown-quality")), 0, true))
                harness.repository.calls.single().result.complete(
                    RemotePlaybackSourceResult.Success(
                        RemotePlayableSource("https://example.test/unknown.flac", null),
                    ),
                )
                yield()

                assertNull(coordinator.snapshot.resolvedPlaybackQuality)
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun `late previous occurrence completion cannot overwrite current snapshot quality`() = runBlocking {
        Harness(ControlledRemoteRepository(ignoreCancellation = true)).use { harness ->
            val coordinator = coordinator(harness.owner)
            try {
                assertTrue(
                    coordinator.replaceQueue(
                        listOf(remoteEntry("first-quality"), remoteEntry("second-quality")),
                        startIndex = 0,
                        playWhenReady = true,
                    ),
                )
                val firstCall = harness.repository.calls.single()
                val secondId = coordinator.snapshot.queueEntries[1].occurrenceId
                assertTrue(coordinator.playOccurrence(secondId))
                val secondCall = harness.repository.calls[1]

                secondCall.result.complete(
                    RemotePlaybackSourceResult.Success(
                        RemotePlayableSource("https://example.test/current.mp3", AudioQuality.HiRes),
                    ),
                )
                yield()
                assertEquals(AudioQuality.HiRes, coordinator.snapshot.resolvedPlaybackQuality)

                firstCall.result.complete(
                    RemotePlaybackSourceResult.Success(
                        RemotePlayableSource("https://example.test/stale.mp3", AudioQuality.Standard),
                    ),
                )
                yield()

                assertEquals(secondId, coordinator.snapshot.currentOccurrence?.occurrenceId)
                assertEquals(AudioQuality.HiRes, coordinator.snapshot.resolvedPlaybackQuality)
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun `canonical remote identity parser is round trip safe`() {
        val ref = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = "mix_song/中文_42",
        )

        assertEquals(ref, RemoteCatalogRef.parseCanonicalId(ref.canonicalId()))
        assertNull(RemoteCatalogRef.parseCanonicalId("remote_kugou_song_***"))
        assertNull(RemoteCatalogRef.parseCanonicalId(ref.canonicalId() + "="))
        assertNull(RemoteCatalogRef.parseCanonicalId("local_song_42"))
    }

    private class Harness(
        val repository: ControlledRemoteRepository = ControlledRemoteRepository(),
        initialRequestedQuality: AudioQuality = AudioQuality.Standard,
    ) : AutoCloseable {
        private val job = SupervisorJob()
        private val scope = CoroutineScope(job + Dispatchers.Unconfined)
        var requestedQuality: AudioQuality = initialRequestedQuality
        val owner = RemotePlaybackSourceStateMachine(scope, repository) { requestedQuality }

        override fun close() {
            owner.release()
            scope.cancel()
        }
    }

    private class ControlledRemoteRepository(
        private val ignoreCancellation: Boolean = false,
    ) : RemotePlaybackSourceRepository {
        data class Call(
            val request: RemotePlaybackSourceRequest,
            val result: CompletableDeferred<RemotePlaybackSourceResult> = CompletableDeferred(),
        )

        val calls = mutableListOf<Call>()
        var cancelledRequests: Int = 0
            private set

        override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
            val call = Call(request)
            calls += call
            return try {
                call.result.await()
            } catch (cancelled: CancellationException) {
                cancelledRequests += 1
                if (!ignoreCancellation) throw cancelled
                withContext(NonCancellable) { call.result.await() }
            }
        }
    }

    private fun callback(playRequestHandler: () -> Unit): PlaybackMediaSessionCallback =
        PlaybackMediaSessionCallback(
            ownPackageName = "com.wenking.samoyedmusic.test",
            ownUid = 1,
            dispatcher = PlaybackDomainCommandDispatcher(ServicePlaybackCoordinator(TestPlaybackEngine())),
            snapshotProvider = { PlaybackEngineSnapshot() },
            playRequestHandler = playRequestHandler,
        )

    private fun coordinator(owner: RemotePlaybackSourceStateMachine): ServicePlaybackCoordinator =
        ServicePlaybackCoordinator(
            engine = TestPlaybackEngine(),
            sourceAdapter = Media3PlaybackSourceAdapter(
                PlaybackSourceResolver {
                    PlaybackSourceResolution.Resolved(
                        ResolvedPlaybackSource.DeterministicDemo("a4-a-production-seam-test.mp3"),
                    )
                },
            ),
            remoteSourceStateMachine = owner,
        )

    private fun playPauseCommands(): Set<Int> = setOf(Player.COMMAND_PLAY_PAUSE)

    private suspend fun completeCurrentWithFailure(harness: Harness) {
        harness.repository.calls.last().result.complete(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
        )
        yield()
    }

    private fun remoteEntry(
        occurrence: String,
        nativeId: String = occurrence,
        access: PlaybackAccess = PlaybackAccess.Unresolved,
        song: Song? = null,
        songId: String? = null,
    ): PlaybackQueueEntry = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrence),
        song = song ?: remoteSong(nativeId, access, songId),
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
    )

    private fun providerNativeRankEntry(occurrence: String): PlaybackQueueEntry = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrence),
        song = null,
        source = PlaybackQueueSource.ProviderNativeRemote,
        sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
            providerAlbumAudioId = "222",
            providerAudioId = "333",
            providerAlbumId = "444",
            providerHash = "0123456789abcdef0123456789abcdef",
            rankIdentityKey = "rank:1:kugou-album-audio:222",
        ),
        presentation = PlaybackPresentation(
            title = "Provider Only",
            artist = "Artist",
            durationMs = 245_000L,
            playbackAccess = PlaybackAccess.Unresolved,
        ),
    )

    private fun remoteSong(
        nativeId: String,
        access: PlaybackAccess = PlaybackAccess.Unresolved,
        songId: String? = null,
    ): Song {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        return Song(
            id = songId ?: ref.canonicalId(),
            hash = "HASH-$nativeId",
            title = nativeId,
            artist = "Samoyed",
            album = "Stage 3",
            artworkUrl = null,
            durationMs = 10_000L,
            quality = AudioQuality.Standard,
            playbackAccess = access,
            providerAlbumAudioId = "album-audio-$nativeId",
            providerAlbumId = "album-$nativeId",
        )
    }

    private fun localEntry(occurrence: String): PlaybackQueueEntry = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrence),
        song = localSong(occurrence),
        source = PlaybackQueueSource.LocalLibrary,
        sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/audio/$occurrence"),
    )

    private fun deterministicEntry(occurrence: String): PlaybackQueueEntry = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrence),
        song = localSong(occurrence),
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.DeterministicDemo("stage2/$occurrence.mp3"),
    )

    private fun localSong(id: String) = Song(
        id = "local-$id",
        hash = null,
        title = id,
        artist = "Samoyed",
        album = null,
        artworkUrl = null,
        durationMs = 1_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )

    private fun success(tag: String, writeTag: String? = null) = RemotePlaybackSourceResult.Success(playable(tag, writeTag))

    private fun playable(tag: String, writeTag: String? = null) = RemotePlayableSource(
        uri = "https://example.test/$tag.mp3",
        resolvedQuality = AudioQuality.Standard,
        favoriteWriteMetadata = writeTag?.let(::favoriteMetadata),
    )

    private fun favoriteMetadata(tag: String) = RemoteFavoriteWriteMetadata(
        providerHash = "hash-$tag",
        timelenMs = 60_000L,
        sizeBytes = 1_000_000L,
        providerBitrate = 128_000,
    )
}
