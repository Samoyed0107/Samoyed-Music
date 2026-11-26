package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.entitydetail.realLocalAlbumDetail
import com.wenking.samoyedmusic.feature.entitydetail.realLocalArtistDetail
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.MediaStoreDiscoveryResult
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.VolumeDiscoveryResult
import com.wenking.samoyedmusic.feature.localmusic.data.persistence.LocalImportRepository
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScopeOverride
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedAssetRecord
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedMetadataSnapshot
import com.wenking.samoyedmusic.feature.localmusic.domain.LOCAL_MEDIASTORE_SONG_ID_PREFIX
import com.wenking.samoyedmusic.feature.localmusic.domain.LocalImportPersistentState
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.ReconciliationResult
import com.wenking.samoyedmusic.feature.localmusic.domain.StoredAssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import com.wenking.samoyedmusic.feature.localmusic.domain.toStoredAvailability
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RealLocalUnionPlaybackTest {
    @Test
    fun canonicalIdentityIsVolumeNamespacedMetadataIndependentAndNeverLegacyPlaybackId() {
        val primary = key("external_primary", 7L)
        val removable = key("0123-4567", 7L)

        assertEquals(canonicalLocalSongId(primary), canonicalLocalSongId(primary))
        assertNotEquals(canonicalLocalSongId(primary), canonicalLocalSongId(removable))
        assertTrue(canonicalLocalSongId(primary).startsWith(LOCAL_MEDIASTORE_SONG_ID_PREFIX))
        assertFalse(canonicalLocalSongId(primary).startsWith("local-playback:"))

        val before = importedExternalTrack(record(primary, title = "Old", artist = "A"), true, uri(primary))
        val after = importedExternalTrack(record(primary, title = "Renamed", artist = "B"), true, uri(primary))
        assertEquals(before.asPlaybackSong().id, after.asPlaybackSong().id)
        assertEquals(primary, before.mediaStoreAssetKey)
    }

    @Test
    fun durableProjectionIsTruthfulRestorableAndPermissionRecomputesWithoutMembershipMutation() = runTest {
        var permissionGranted = true
        val durable = record(
            key = key("external_primary", 11L),
            title = null,
            artist = null,
            album = null,
            fileName = "persisted.m4a",
        )
        val repository = ProjectionRepository(listOf(durable))
        val dispatcher = RecordingDispatcher(StandardTestDispatcher(testScheduler))
        val owner = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { permissionGranted },
            contentLocation = ::uri,
            ioDispatcher = dispatcher,
            requestScope = this,
        )
        assertTrue(owner.externalLibrary.externalTracks.isEmpty())
        advanceUntilIdle()

        val track = owner.externalLibrary.externalTracks.single()
        val song = track.asPlaybackSong()
        assertEquals("persisted.m4a", track.title)
        assertEquals("未知歌手", track.artist)
        assertEquals("未知专辑", track.album)
        assertEquals(canonicalLocalSongId(durable.key), song.id)
        assertNull(song.hash)
        assertNull(song.album)
        assertEquals(com.wenking.samoyedmusic.feature.localmusic.artwork.localEmbeddedArtworkUri(durable.key, 0L), song.artworkUrl)
        assertNull(song.artistRef)
        assertEquals(AudioQuality.Unknown, song.quality)
        assertTrue(track.membershipAuthoritative)
        assertTrue(track.isPlayable)
        assertTrue(dispatcher.dispatchCount > 0)
        assertTrue(repository.listCalls > 0)

        permissionGranted = false
        owner.refreshPermissionAccess()
        assertEquals(1, owner.externalLibrary.externalTracks.size)
        assertTrue(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)
        assertEquals(durable.key, owner.externalLibrary.externalTracks.single().mediaStoreAssetKey)
        assertEquals(
            track.id,
            requireNotNull(owner.externalLibrary.findAuthoritativeExternalTrack(track.id)).id,
        )

        permissionGranted = true
        owner.refreshPermissionAccess()
        assertTrue(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertTrue(owner.externalLibrary.externalTracks.single().isPlayable)

        val recreated = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { true },
            contentLocation = ::uri,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            requestScope = this,
        )
        advanceUntilIdle()
        assertEquals(song.id, recreated.externalLibrary.externalTracks.single().asPlaybackSong().id)
        assertTrue(defaultStage1ExternalLocalLibraryState().externalTracks.isEmpty())
    }

    @Test
    fun everyDurableAvailabilityRemainsVisibleAndOnlyAvailableWithPermissionIsPlayable() {
        StoredAssetAvailability.entries.forEachIndexed { index, availability ->
            val record = record(key("external_primary", index.toLong() + 20L), availability = availability)
            val granted = importedExternalTrack(record, true, uri(record.key))
            val denied = importedExternalTrack(record, false, uri(record.key))

            assertEquals(record.key, granted.mediaStoreAssetKey)
            assertTrue(granted.membershipAuthoritative)
            assertTrue(denied.membershipAuthoritative)
            assertEquals(availability == StoredAssetAvailability.Available, granted.isPlayable)
            assertFalse(denied.isPlayable)
        }
    }

    @Test
    fun playableQueueFiltersUnavailableRowsPreservesOrderAndKeepsLocalProvenance() {
        val a = importedExternalTrack(record(key("external_primary", 31L), title = "A"), true, uri(key("external_primary", 31L)))
        val bRecord = record(key("external_primary", 32L), title = "B", availability = StoredAssetAvailability.Missing)
        val b = importedExternalTrack(bRecord, true, uri(bRecord.key))
        val c = importedExternalTrack(record(key("external_primary", 33L), title = "C"), true, uri(key("external_primary", 33L)))
        val visible: List<LocalDownloadTrack> = listOf(a, b, c)

        val request = requireNotNull(localPlaybackRequest(visible, c.id))
        assertEquals(listOf(a.id, c.id), request.entries.map { it.song!!.id })
        assertEquals(1, request.startIndex)
        assertNull(localPlaybackRequest(visible, b.id))

        val playAll = localSelectionPlan(visible)
        assertEquals(listOf(a.id, c.id), playAll.playbackEntries.map { it.song!!.id })
        assertTrue(playAll.playbackEntries.all { it.source == PlaybackQueueSource.LocalLibrary })
        assertEquals(
            listOf(uri(a.mediaStoreAssetKey!!), uri(c.mediaStoreAssetKey!!)),
            playAll.playbackEntries.map { (it.sourceContext as PlaybackSourceContext.LocalMediaLocation).location },
        )

        val unavailableAction = localTrackSongActionRequest(b, SongActionContext.LocalLibrary)
        assertFalse(unavailableAction.capabilities.canPlayNext)
        assertNull(unavailableAction.playbackEntry)

        val firstOccurrence = a.asPlaybackQueueEntry()
        val secondOccurrence = a.asPlaybackQueueEntry()
        assertEquals(firstOccurrence.song!!.id, secondOccurrence.song!!.id)
        assertNotEquals(firstOccurrence.occurrenceId, secondOccurrence.occurrenceId)
    }

    @Test
    fun successfulScanConvergesAvailableMembershipToVisibleMissingAndExcludesPlayback() = runTest {
        val imported = record(key("external_primary", 35L), title = "Becomes missing")
        val repository = ProjectionRepository(listOf(imported))
        val owner = projectionOwner(repository)
        advanceUntilIdle()
        assertTrue(owner.externalLibrary.externalTracks.single().isPlayable)

        val coordinator = projectionCoordinator(
            repository = repository,
            owner = owner,
            discovery = MediaStoreDiscoveryResult(
                listOf(VolumeDiscoveryResult.Success("external_primary", emptyList())),
            ),
        )
        startScan(coordinator)
        advanceUntilIdle()

        assertEquals(StoredAssetAvailability.Missing, repository.records.single().lastKnownAvailability)
        val visible = owner.externalLibrary.externalTracks
        val missing = visible.single()
        assertEquals(imported.key, missing.mediaStoreAssetKey)
        assertTrue(missing.membershipAuthoritative)
        assertFalse(missing.isPlayable)
        assertEquals("文件缺失", missing.availabilityLabel)
        assertNull(localPlaybackRequest(visible, missing.id))
        assertTrue(localSelectionPlan(visible).playbackEntries.isEmpty())

        val player = FakePlayerController(emptyList())
        val before = player.state
        localPlaybackRequest(visible, missing.id)?.let { request ->
            player.playQueueEntries(request.entries, request.startIndex)
        }
        assertEquals(before, player.state)
    }

    @Test
    fun successfulUnavailableVolumeScanConvergesProjectionAndExcludesPlayback() = runTest {
        val imported = record(key("0123-4567", 36L), title = "Unavailable volume")
        val repository = ProjectionRepository(listOf(imported))
        val owner = projectionOwner(repository)
        advanceUntilIdle()
        assertTrue(owner.externalLibrary.externalTracks.single().isPlayable)

        val coordinator = projectionCoordinator(
            repository = repository,
            owner = owner,
            discovery = MediaStoreDiscoveryResult(
                listOf(VolumeDiscoveryResult.Unavailable("0123-4567")),
            ),
        )
        startScan(coordinator)
        advanceUntilIdle()

        assertEquals(
            StoredAssetAvailability.VolumeUnavailable,
            repository.records.single().lastKnownAvailability,
        )
        val unavailable = owner.externalLibrary.externalTracks.single()
        assertTrue(unavailable.membershipAuthoritative)
        assertFalse(unavailable.isPlayable)
        assertEquals("存储卷不可用", unavailable.availabilityLabel)
        assertNull(localPlaybackRequest(listOf(unavailable), unavailable.id))
        assertTrue(localSelectionPlan(listOf(unavailable)).playbackEntries.isEmpty())
    }

    @Test
    fun refreshFailureAfterDurableMissingFailsClosedAndPermissionCannotReenableStaleRow() = runTest {
        var permissionGranted = true
        val imported = record(key("external_primary", 37L), title = "Refresh fails")
        val repository = ProjectionRepository(
            records = listOf(imported),
            failListOnCall = 2,
        )
        val owner = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { permissionGranted },
            contentLocation = ::uri,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            requestScope = this,
        )
        advanceUntilIdle()
        assertTrue(owner.externalLibrary.externalTracks.single().isPlayable)

        val coordinator = projectionCoordinator(
            repository = repository,
            owner = owner,
            discovery = MediaStoreDiscoveryResult(
                listOf(VolumeDiscoveryResult.Success("external_primary", emptyList())),
            ),
        )
        startScan(coordinator)
        advanceUntilIdle()

        assertEquals(StoredAssetAvailability.Missing, repository.records.single().lastKnownAvailability)
        val failure = coordinator.uiStateOwner.state as LocalImportUiState.Failure
        assertTrue(failure.message.contains("扫描结果已保存"))
        val stale = owner.externalLibrary.externalTracks.single()
        assertEquals(imported.key, stale.mediaStoreAssetKey)
        assertFalse(stale.membershipAuthoritative)
        assertFalse(stale.isPlayable)
        assertNull(owner.externalLibrary.findAuthoritativeExternalTrack(stale.id))
        assertNull(localPlaybackRequest(listOf(stale), stale.id))
        assertTrue(localSelectionPlan(listOf(stale)).playbackEntries.isEmpty())

        permissionGranted = false
        owner.refreshPermissionAccess()
        assertFalse(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)
        permissionGranted = true
        owner.refreshPermissionAccess()
        assertFalse(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)
        permissionGranted = false
        owner.refreshPermissionAccess()
        assertFalse(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)
        permissionGranted = true
        owner.refreshPermissionAccess()
        assertFalse(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)
    }

    @Test
    fun callerCancellationDoesNotCancelRootOwnedRefreshAndProjectionConverges() = runTest {
        val refreshEntered = CompletableDeferred<Unit>()
        val releaseRefresh = CountDownLatch(1)
        val imported = record(key("external_primary", 38L), title = "Caller canceled")
        val repository = ProjectionRepository(
            records = listOf(imported),
            beforeList = { call ->
                if (call == 2) {
                    refreshEntered.complete(Unit)
                    releaseRefresh.await()
                }
            },
        )
        val owner = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { true },
            contentLocation = ::uri,
            ioDispatcher = Dispatchers.IO,
            requestScope = backgroundScope,
        )
        requireNotNull(owner.latestReloadJob).join()
        assertTrue(owner.externalLibrary.externalTracks.single().isPlayable)

        val coordinator = projectionCoordinator(
            repository = repository,
            owner = owner,
            discovery = MediaStoreDiscoveryResult(
                listOf(VolumeDiscoveryResult.Success("external_primary", emptyList())),
            ),
        )
        startScan(coordinator)
        refreshEntered.await()

        assertEquals(StoredAssetAvailability.Missing, repository.records.single().lastKnownAvailability)
        val invalidated = owner.externalLibrary.externalTracks.single()
        assertFalse(invalidated.membershipAuthoritative)
        assertFalse(invalidated.isPlayable)
        assertNull(localPlaybackRequest(listOf(invalidated), invalidated.id))

        val callerJob = requireNotNull(coordinator.latestScanJob)
        callerJob.cancel()
        callerJob.join()
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)

        releaseRefresh.countDown()
        requireNotNull(owner.latestReloadJob).join()
        advanceUntilIdle()

        val converged = owner.externalLibrary.externalTracks.single()
        assertEquals(imported.key, converged.mediaStoreAssetKey)
        assertTrue(converged.membershipAuthoritative)
        assertFalse(converged.isPlayable)
        assertEquals("文件缺失", converged.availabilityLabel)
        assertNull(localPlaybackRequest(listOf(converged), converged.id))
        assertTrue(localSelectionPlan(listOf(converged)).playbackEntries.isEmpty())
    }

    @Test
    fun cancellationAfterIoMutationReturnStillHandsOffRootRefresh() = runTest {
        val refreshEntered = CompletableDeferred<Unit>()
        val releaseRefresh = CountDownLatch(1)
        val imported = record(key("external_primary", 39L), title = "Canceled before handoff")
        val repository = ProjectionRepository(
            records = listOf(imported),
            beforeList = { call ->
                if (call == 2) {
                    refreshEntered.complete(Unit)
                    releaseRefresh.await()
                }
            },
        )
        val owner = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { true },
            contentLocation = ::uri,
            ioDispatcher = Dispatchers.IO,
            requestScope = backgroundScope,
        )
        requireNotNull(owner.latestReloadJob).join()
        assertTrue(owner.externalLibrary.externalTracks.single().isPlayable)

        val mutationDispatcher = StepDispatcher(Dispatchers.IO, stepCount = 3)
        val coordinator = LocalImportCoordinator(
            uiStateOwner = LocalImportUiStateOwner(),
            discoveryBoundary = LocalImportDiscoveryBoundary {
                MediaStoreDiscoveryResult(
                    listOf(VolumeDiscoveryResult.Success("external_primary", emptyList())),
                )
            },
            repository = repository,
            permissionGranted = { true },
            ioDispatcher = mutationDispatcher,
            clockEpochMillis = { 1_000L },
            requestScope = this,
            onDurableStateChanged = owner::onDurableStateChanged,
        )
        startScan(coordinator)
        runCurrent()

        assertTrue(mutationDispatcher.runStep(0))
        runCurrent()
        assertTrue(mutationDispatcher.runStep(1))
        runCurrent()
        assertTrue(mutationDispatcher.runStep(2))
        assertEquals(StoredAssetAvailability.Missing, repository.records.single().lastKnownAvailability)

        val callerJob = requireNotNull(coordinator.latestScanJob)
        callerJob.cancel()
        runCurrent()
        refreshEntered.await()
        callerJob.join()

        val invalidated = owner.externalLibrary.externalTracks.single()
        assertEquals(imported.key, invalidated.mediaStoreAssetKey)
        assertFalse(invalidated.membershipAuthoritative)
        assertFalse(invalidated.isPlayable)
        assertNull(localPlaybackRequest(listOf(invalidated), invalidated.id))
        assertTrue(localSelectionPlan(listOf(invalidated)).playbackEntries.isEmpty())

        releaseRefresh.countDown()
        requireNotNull(owner.latestReloadJob).join()
        advanceUntilIdle()

        val converged = owner.externalLibrary.externalTracks.single()
        assertEquals(imported.key, converged.mediaStoreAssetKey)
        assertTrue(converged.membershipAuthoritative)
        assertEquals("文件缺失", converged.availabilityLabel)
        assertFalse(converged.isPlayable)
        assertNull(localPlaybackRequest(listOf(converged), converged.id))
        assertTrue(localSelectionPlan(listOf(converged)).playbackEntries.isEmpty())
    }

    @Test
    fun removalCancellationAfterIoReturnStillHandsOffRootRefresh() = runTest {
        val refreshEntered = CompletableDeferred<Unit>()
        val releaseRefresh = CountDownLatch(1)
        val imported = record(key("external_primary", 40L), title = "Removed during cancellation")
        val repository = ProjectionRepository(
            records = listOf(imported),
            beforeList = { call ->
                if (call == 2) {
                    refreshEntered.complete(Unit)
                    releaseRefresh.await()
                }
            },
        )
        val owner = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { true },
            contentLocation = ::uri,
            ioDispatcher = Dispatchers.IO,
            requestScope = backgroundScope,
        )
        requireNotNull(owner.latestReloadJob).join()
        val initial = owner.externalLibrary.externalTracks.single()
        assertTrue(initial.membershipAuthoritative)
        assertTrue(initial.isPlayable)
        assertEquals(1, groupLocalArtists(listOf(initial)).size)
        assertEquals(1, groupLocalAlbums(listOf(initial)).size)

        val mutationDispatcher = StepDispatcher(Dispatchers.IO, stepCount = 1)
        val coordinator = LocalImportCoordinator(
            uiStateOwner = LocalImportUiStateOwner(),
            discoveryBoundary = LocalImportDiscoveryBoundary {
                MediaStoreDiscoveryResult(
                    listOf(VolumeDiscoveryResult.Success("external_primary", emptyList())),
                )
            },
            repository = repository,
            permissionGranted = { true },
            ioDispatcher = mutationDispatcher,
            clockEpochMillis = { 1_000L },
            requestScope = this,
            onDurableStateChanged = owner::onDurableStateChanged,
        )

        assertTrue(coordinator.removeImportedExternal(imported.key))
        runCurrent()
        assertTrue(mutationDispatcher.runStep(0))
        assertTrue(repository.records.isEmpty())

        val callerJob = requireNotNull(coordinator.latestRemovalJob)
        callerJob.cancel()
        runCurrent()
        refreshEntered.await()
        callerJob.join()

        val invalidated = owner.externalLibrary.externalTracks.single()
        assertEquals(imported.key, invalidated.mediaStoreAssetKey)
        assertFalse(invalidated.membershipAuthoritative)
        assertFalse(invalidated.isPlayable)
        assertNull(localPlaybackRequest(listOf(invalidated), invalidated.id))
        assertTrue(localSelectionPlan(listOf(invalidated)).playbackEntries.isEmpty())

        releaseRefresh.countDown()
        requireNotNull(owner.latestReloadJob).join()
        advanceUntilIdle()

        assertTrue(owner.externalLibrary.externalTracks.isEmpty())
        assertTrue(groupLocalArtists(owner.externalLibrary.externalTracks).isEmpty())
        assertTrue(groupLocalAlbums(owner.externalLibrary.externalTracks).isEmpty())
    }

    @Test
    fun removalRefreshFailureKeepsDurableAbsenceAndCachedRowFailsClosed() = runTest {
        var permissionGranted = true
        val imported = record(key("external_primary", 41L), title = "Removed before failed refresh")
        val repository = ProjectionRepository(
            records = listOf(imported),
            failListOnCall = 2,
        )
        val owner = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { permissionGranted },
            contentLocation = ::uri,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            requestScope = this,
        )
        advanceUntilIdle()
        assertTrue(owner.externalLibrary.externalTracks.single().isPlayable)
        val coordinator = projectionCoordinator(
            repository = repository,
            owner = owner,
            discovery = MediaStoreDiscoveryResult(
                listOf(VolumeDiscoveryResult.Success("external_primary", emptyList())),
            ),
        )

        assertTrue(coordinator.removeImportedExternal(imported.key))
        advanceUntilIdle()

        assertTrue(repository.records.isEmpty())
        assertEquals(LocalRemovalState.RefreshFailure(imported.key), coordinator.removalState)
        val cached = owner.externalLibrary.externalTracks.single()
        assertEquals(imported.key, cached.mediaStoreAssetKey)
        assertFalse(cached.membershipAuthoritative)
        assertFalse(cached.isPlayable)
        assertNull(owner.externalLibrary.findAuthoritativeExternalTrack(cached.id))
        assertNull(localPlaybackRequest(listOf(cached), cached.id))
        assertTrue(localSelectionPlan(listOf(cached)).playbackEntries.isEmpty())
        assertEquals(1, groupLocalArtists(listOf(cached)).size)
        assertEquals(1, groupLocalAlbums(listOf(cached)).size)

        permissionGranted = false
        owner.refreshPermissionAccess()
        assertFalse(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)
        permissionGranted = true
        owner.refreshPermissionAccess()
        assertFalse(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)
    }

    @Test
    fun authoritativeLookupUsesProjectionTruthNotIdentityPlayabilityOrAvailability() {
        val availableRecord = record(key("external_primary", 44L), title = "Permission denied member")
        val missingRecord = record(
            key("external_primary", 45L),
            title = "Missing member",
            availability = StoredAssetAvailability.Missing,
        )
        val permissionDenied = importedExternalTrack(
            availableRecord,
            permissionGranted = false,
            contentLocation = uri(availableRecord.key),
        )
        val missing = importedExternalTrack(
            missingRecord,
            permissionGranted = true,
            contentLocation = uri(missingRecord.key),
        )
        val state = Stage1ExternalLocalLibraryState(listOf(permissionDenied, missing))

        assertTrue(permissionDenied.membershipAuthoritative)
        assertFalse(permissionDenied.isPlayable)
        assertEquals(permissionDenied, state.findAuthoritativeExternalTrack(permissionDenied.id))
        assertTrue(missing.membershipAuthoritative)
        assertFalse(missing.isPlayable)
        assertEquals(missing, state.findAuthoritativeExternalTrack(missing.id))

        val canonicalLookingButStale = permissionDenied.copy(membershipAuthoritative = false)
        val staleState = Stage1ExternalLocalLibraryState(listOf(canonicalLookingButStale))
        assertTrue(canonicalLookingButStale.id.startsWith(LOCAL_MEDIASTORE_SONG_ID_PREFIX))
        assertNull(staleState.findAuthoritativeExternalTrack(canonicalLookingButStale.id))
    }

    @Test
    fun olderReloadCannotRestoreAuthorityAfterNewerDurableInvalidation() = runTest {
        val oldReloadEntered = CompletableDeferred<Unit>()
        val newReloadEntered = CompletableDeferred<Unit>()
        val releaseOldReload = CountDownLatch(1)
        val releaseNewReload = CountDownLatch(1)
        val imported = record(key("external_primary", 46L), title = "Generation fenced")
        val repository = ProjectionRepository(
            records = listOf(imported),
            beforeList = { call ->
                when (call) {
                    2 -> {
                        oldReloadEntered.complete(Unit)
                        releaseOldReload.await()
                    }
                    3 -> {
                        newReloadEntered.complete(Unit)
                        releaseNewReload.await()
                    }
                }
            },
        )
        val owner = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { true },
            contentLocation = ::uri,
            ioDispatcher = Dispatchers.IO,
            requestScope = backgroundScope,
        )
        requireNotNull(owner.latestReloadJob).join()
        assertTrue(owner.externalLibrary.externalTracks.single().membershipAuthoritative)

        val oldReload = owner.reload()
        oldReloadEntered.await()
        repository.records = listOf(
            imported.copy(lastKnownAvailability = StoredAssetAvailability.Missing),
        )
        val currentRefresh = owner.onDurableStateChanged()
        val invalidated = owner.externalLibrary.externalTracks.single()
        assertFalse(invalidated.membershipAuthoritative)
        assertFalse(invalidated.isPlayable)

        releaseOldReload.countDown()
        newReloadEntered.await()
        oldReload.join()
        assertFalse(owner.externalLibrary.externalTracks.single().membershipAuthoritative)
        assertFalse(owner.externalLibrary.externalTracks.single().isPlayable)

        releaseNewReload.countDown()
        currentRefresh.await()
        val current = owner.externalLibrary.externalTracks.single()
        assertTrue(current.membershipAuthoritative)
        assertFalse(current.isPlayable)
        assertEquals("文件缺失", current.availabilityLabel)
    }

    @Test
    fun serializedReloadsConvergeToLatestRepositoryTruthAndGroupingUsesOneProjection() = runTest {
        val old = record(key("external_primary", 41L), title = "Old", artist = "Artist", album = "Album")
        val middle = record(key("external_primary", 42L), title = "Middle", artist = "Artist", album = "Album")
        val latest = record(key("external_primary", 43L), title = "Latest", artist = "Artist", album = "Album")
        val repository = SequencedProjectionRepository(listOf(listOf(old), listOf(middle), listOf(latest)))
        val owner = LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { true },
            contentLocation = ::uri,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            requestScope = this,
        )
        advanceUntilIdle()
        owner.reload()
        owner.reload()
        advanceUntilIdle()

        val tracks: List<LocalDownloadTrack> = owner.externalLibrary.externalTracks
        assertEquals(listOf(canonicalLocalSongId(latest.key)), tracks.map { it.id })
        assertTrue((tracks.single() as LocalExternalTrack).membershipAuthoritative)
        assertEquals(1, groupLocalArtists(tracks).single().songCount)
        assertEquals(1, groupLocalAlbums(tracks).single().songCount)
        assertEquals(tracks.map { it.id }, realLocalArtistDetail(groupLocalArtists(tracks).single().id, tracks)!!.tracks.map { it.id })
        assertEquals(tracks.map { it.id }, realLocalAlbumDetail(groupLocalAlbums(tracks).single().id, tracks)!!.tracks.map { it.id })
    }

    @Test
    fun productionWiringExcludesFakeExternalManagedUnionFakeDetailsAndInMemoryRemoval() {
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalDownloadScreen.kt").readText()
        val models = File(
            "src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalDownloadModels.kt",
        ).readText()
        val projectionOwner = File(
            "src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalLibraryProjectionOwner.kt",
        ).readText()
        val projectionState = File(
            "src/main/java/com/wenking/samoyedmusic/feature/localmusic/Stage1ExternalLocalLibraryState.kt",
        ).readText()
        val persistence = File(
            "src/main/java/com/wenking/samoyedmusic/feature/localmusic/data/persistence/LocalImportPersistence.kt",
        ).readText()

        assertFalse(app.contains("defaultStage1ExternalLocalLibraryState()"))
        assertFalse(app.contains("local-playback:"))
        assertTrue(nav.contains("val localTracks = derivedLocalTracks(externalLocalLibrary.externalTracks, downloadLibrary.downloadedTracks)"))
        assertFalse(nav.contains("FakeEntityDetailCatalog.localArtist("))
        assertFalse(nav.contains("FakeEntityDetailCatalog.localAlbum("))
        assertFalse(nav.contains("externalLocalLibrary::removeTracks"))
        assertTrue(screen.contains("val localTracks: List<LocalDownloadTrack> = derivedLocalTracks("))
        assertTrue(screen.contains("activeDownloads = downloadLibrary.activeDownloads"))
        assertTrue(screen.contains("completedTracks = downloadLibrary.downloadedTracks"))
        assertTrue(screen.contains("managedDownloads = downloadSongs.completedTracks"))
        assertFalse(screen.contains("managedDownloads = downloadLibrary.activeDownloads"))
        assertTrue(models.contains("val membershipAuthoritative: Boolean"))
        assertTrue(projectionOwner.contains("membershipAuthoritative = projectionIsAuthoritative"))
        assertTrue(projectionOwner.contains("projectionIsAuthoritative = projectionFresh"))
        assertTrue(projectionState.contains("track.membershipAuthoritative"))
        assertFalse(persistence.contains("membershipAuthoritative"))
        assertFalse(projectionOwner.contains("startsWith(LOCAL_MEDIASTORE_SONG_ID_PREFIX"))
        assertFalse(projectionState.contains("startsWith(LOCAL_MEDIASTORE_SONG_ID_PREFIX"))
        assertTrue(nav.contains("localImportCoordinator.removeImportedExternal(key)"))
        assertFalse(screen.contains("removeImportedExternal"))
    }

    private fun key(volume: String, id: Long) = MediaStoreAssetKey(volume, id)

    private fun uri(key: MediaStoreAssetKey): String =
        "content://media/${key.volumeName}/audio/media/${key.mediaStoreId}"

    private fun record(
        key: MediaStoreAssetKey,
        title: String? = "Song ${key.mediaStoreId}",
        artist: String? = "Artist",
        album: String? = "Album",
        fileName: String? = "track-${key.mediaStoreId}.mp3",
        availability: StoredAssetAvailability = StoredAssetAvailability.Available,
    ) = ImportedAssetRecord(
        key = key,
        importedAtEpochMillis = 100L,
        metadata = ImportedMetadataSnapshot(
            title = title,
            artist = artist,
            album = album,
            fileName = fileName,
            durationMs = 180_000L,
            declaredFormat = "mp3",
            folderCategory = FolderCategory.Music,
            normalizedRelativePath = "Music/",
        ),
        lastKnownAvailability = availability,
        lastReconciledAtEpochMillis = 100L,
    )

    private fun kotlinx.coroutines.test.TestScope.projectionOwner(
        repository: LocalImportRepository,
    ) = LocalLibraryProjectionOwner(
        repository = repository,
        permissionGranted = { true },
        contentLocation = ::uri,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        requestScope = this,
    )

    private fun kotlinx.coroutines.test.TestScope.projectionCoordinator(
        repository: LocalImportRepository,
        owner: LocalLibraryProjectionOwner,
        discovery: MediaStoreDiscoveryResult,
    ) = LocalImportCoordinator(
        uiStateOwner = LocalImportUiStateOwner(),
        discoveryBoundary = LocalImportDiscoveryBoundary { discovery },
        repository = repository,
        permissionGranted = { true },
        ioDispatcher = StandardTestDispatcher(testScheduler),
        clockEpochMillis = { 1_000L },
        requestScope = this,
        onDurableStateChanged = owner::onDurableStateChanged,
    )

    private fun startScan(coordinator: LocalImportCoordinator) {
        coordinator.uiStateOwner.onPermissionGranted()
        val policy = requireNotNull(coordinator.uiStateOwner.startScan())
        assertEquals(FolderPolicy.Default, policy)
        coordinator.startScan(policy)
    }

    private open class ProjectionRepository(
        var records: List<ImportedAssetRecord>,
        private val failListOnCall: Int? = null,
        private val beforeList: ((Int) -> Unit)? = null,
    ) : LocalImportRepository {
        var listCalls = 0
        override fun loadState(): LocalImportPersistentState =
            LocalImportPersistentState(importedAssets = records.associateBy(ImportedAssetRecord::key))
        override fun getImported(key: MediaStoreAssetKey): ImportedAssetRecord? = records.firstOrNull { it.key == key }
        override fun listImported(): List<ImportedAssetRecord> {
            listCalls++
            val snapshot = records
            beforeList?.invoke(listCalls)
            if (listCalls == failListOnCall) throw IOException("simulated projection reload failure")
            return snapshot
        }
        override fun listImportedByVolume(volumeName: String): List<ImportedAssetRecord> = records.filter { it.key.volumeName == volumeName }
        override fun confirmImports(assets: Collection<DiscoveredAsset>, importedAtEpochMillis: Long, reconciledAtEpochMillis: Long) = Unit
        override fun removeImport(key: MediaStoreAssetKey) {
            records = records.filterNot { it.key == key }
        }
        override fun applyReconciliation(result: ReconciliationResult, reconciledAtEpochMillis: Long) {
            val byKey = records.associateByTo(linkedMapOf(), ImportedAssetRecord::key)
            result.importedAssets.forEach { reconciled ->
                val existing = byKey[reconciled.membership.assetKey] ?: return@forEach
                byKey[existing.key] = existing.copy(
                    lastKnownAvailability = reconciled.availability.toStoredAvailability(),
                    lastReconciledAtEpochMillis = reconciledAtEpochMillis,
                )
            }
            records = byKey.values.toList()
        }
        override fun getFolderOverride(volumeName: String, normalizedRelativePath: String): FolderScopeOverride? = null
        override fun putFolderOverride(override: FolderScopeOverride) = Unit
        override fun removeFolderOverride(volumeName: String, normalizedRelativePath: String) = Unit
    }

    private class SequencedProjectionRepository(
        private val snapshots: List<List<ImportedAssetRecord>>,
    ) : ProjectionRepository(emptyList()) {
        private var index = 0
        override fun listImported(): List<ImportedAssetRecord> =
            snapshots[index.coerceAtMost(snapshots.lastIndex)].also { index++ }
    }

    private class RecordingDispatcher(
        private val delegate: CoroutineDispatcher,
    ) : CoroutineDispatcher() {
        var dispatchCount = 0
            private set
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatchCount++
            delegate.dispatch(context, block)
        }
    }

    private class StepDispatcher(
        private val delegate: CoroutineDispatcher,
        stepCount: Int,
    ) : CoroutineDispatcher() {
        private val nextStep = AtomicInteger(0)
        private val starts = List(stepCount) { CountDownLatch(1) }
        private val completions = List(stepCount) { CountDownLatch(1) }

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val step = nextStep.getAndIncrement()
            if (step !in starts.indices) {
                delegate.dispatch(context, block)
                return
            }
            delegate.dispatch(context) {
                starts[step].await()
                try {
                    block.run()
                } finally {
                    completions[step].countDown()
                }
            }
        }

        fun runStep(step: Int): Boolean {
            starts[step].countDown()
            return completions[step].await(10L, TimeUnit.SECONDS)
        }
    }
}
