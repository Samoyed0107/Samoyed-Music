package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.resolvePlayerMoreRequest
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.songaction.SongAction
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionHandlers
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.dispatchSongAction
import com.wenking.samoyedmusic.feature.songaction.playerMoreActionsFor
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRemovalUiIntegrationTest {
    @Test
    fun baseLocalRequestHasNoRemovalUntilCanonicalAuthoritativeEnrichment() {
        val track = authoritativeTrack("base-authority")
        val library = Stage1ExternalLocalLibraryState(listOf(track))
        val base = localTrackSongActionRequest(track, SongActionContext.LocalLibrary)

        assertNull(base.sourceRemoval)
        assertFalse(songActionsFor(base, false).any { it.id == SongActionId.RemoveLocal })

        val enriched = base.withAuthoritativeLocalRemoval(
            externalLibrary = library,
            removalInProgress = { false },
            onRemoveImportedExternal = { true },
        )

        assertTrue(songActionsFor(enriched, false).any { it.id == SongActionId.RemoveLocal })
        assertTrue(requireNotNull(enriched.sourceRemoval).canRequestConfirmation())
    }

    @Test
    fun authoritativeMembershipOffersSingleItemRemovalRegardlessOfPlaybackCapability() {
        val variants = listOf(
            authoritativeTrack("available", LocalBackingFileAvailability.Available, isPlayable = true),
            authoritativeTrack("permission-denied", LocalBackingFileAvailability.Available, isPlayable = false),
            authoritativeTrack("missing", LocalBackingFileAvailability.Missing, isPlayable = false),
            authoritativeTrack("volume-unavailable", LocalBackingFileAvailability.Unavailable, isPlayable = false),
        )

        variants.forEach { track ->
            val library = Stage1ExternalLocalLibraryState(listOf(track))
            val removedKeys = mutableListOf<MediaStoreAssetKey>()
            val request = localTrackSongActionRequest(track, SongActionContext.LocalLibrary)
                .withAuthoritativeLocalRemoval(library) { key ->
                    removedKeys += key
                    true
                }

            assertTrue(songActionsFor(request, false).any { it.id == SongActionId.RemoveLocal })
            requireNotNull(request.sourceRemoval).onConfirmed()
            assertEquals(listOf(track.mediaStoreAssetKey), removedKeys)
        }
    }

    @Test
    fun artistAndAlbumRowsUseTheSameStructuredAuthoritativeKey() {
        val track = authoritativeTrack("grouped")
        val library = Stage1ExternalLocalLibraryState(listOf(track))

        listOf(SongActionContext.LocalArtist, SongActionContext.LocalAlbum).forEach { context ->
            var removedKey: MediaStoreAssetKey? = null
            val request = localTrackSongActionRequest(track, context)
                .withAuthoritativeLocalRemoval(library) { key ->
                    removedKey = key
                    true
                }

            assertTrue(songActionsFor(request, false).any { it.id == SongActionId.RemoveLocal })
            requireNotNull(request.sourceRemoval).onConfirmed()
            assertEquals(track.mediaStoreAssetKey, removedKey)
        }
    }

    @Test
    fun staleOrCanonicalLookingNonmemberCannotOfferOrExecuteRemoval() {
        val stale = authoritativeTrack("canonical").copy(
            id = "local_mediastore_v1:looks-valid-but-is-not-membership",
            membershipAuthoritative = false,
        )
        val library = Stage1ExternalLocalLibraryState(listOf(stale))
        var removeCalls = 0
        val request = localTrackSongActionRequest(stale, SongActionContext.LocalLibrary)
            .withAuthoritativeLocalRemoval(library) {
                removeCalls += 1
                true
            }

        assertFalse(songActionsFor(request, false).any { it.id == SongActionId.RemoveLocal })
        assertNull(request.sourceRemoval)
        assertEquals(0, removeCalls)
    }

    @Test
    fun confirmationRevalidatesAuthorityAndKeyBeforeCoordinatorAdmission() {
        val selected = authoritativeTrack("dialog")
        val library = Stage1ExternalLocalLibraryState(listOf(selected))
        var removeCalls = 0
        val request = localTrackSongActionRequest(selected, SongActionContext.LocalLibrary)
            .withAuthoritativeLocalRemoval(library) {
                removeCalls += 1
                true
            }
        val confirmed = requireNotNull(request.sourceRemoval).onConfirmed

        library.replaceProjection(listOf(selected.copy(membershipAuthoritative = false)))
        confirmed()

        assertEquals(0, removeCalls)
    }


    @Test
    fun activeRemovalSuppressesSameAndDifferentAuthoritativeRowsAcrossLocalContexts() {
        val active = authoritativeTrack("active")
        val other = authoritativeTrack("other", LocalBackingFileAvailability.Missing, isPlayable = false)
        val library = Stage1ExternalLocalLibraryState(listOf(active, other))
        var removeCalls = 0

        listOf(
            active to SongActionContext.LocalLibrary,
            other to SongActionContext.LocalLibrary,
            other to SongActionContext.LocalArtist,
            other to SongActionContext.LocalAlbum,
        ).forEach { (track, context) ->
            val request = localTrackSongActionRequest(track, context)
                .withAuthoritativeLocalRemoval(
                    externalLibrary = library,
                    removalInProgress = { true },
                    onRemoveImportedExternal = {
                        removeCalls += 1
                        true
                    },
                )
            assertFalse(songActionsFor(request, false).any { it.id == SongActionId.RemoveLocal })
            assertNull(request.sourceRemoval)
        }
        assertEquals(0, removeCalls)
    }

    @Test
    fun stalePreRemovingActionCannotOpenConfirmationAcrossLocalContextsAndReenablesAfterTerminal() {
        val active = authoritativeTrack("stale-click-active")
        val other = authoritativeTrack("stale-click-other")
        val library = Stage1ExternalLocalLibraryState(listOf(active, other))
        val activeKey = requireNotNull(active.mediaStoreAssetKey)

        listOf(
            SongActionContext.LocalLibrary,
            SongActionContext.LocalArtist,
            SongActionContext.LocalAlbum,
        ).forEach { context ->
            var removalState: LocalRemovalState = LocalRemovalState.Idle
            var confirmationRequests = 0
            var pendingConfirmation: (() -> Unit)? = null
            var removeCalls = 0
            val request = localTrackSongActionRequest(other, context)
                .withAuthoritativeLocalRemoval(
                    externalLibrary = library,
                    removalInProgress = { removalState is LocalRemovalState.Removing },
                    onRemoveImportedExternal = {
                        removeCalls += 1
                        true
                    },
                )
            val staleAction = songActionsFor(request, false).single { it.id == SongActionId.RemoveLocal }

            removalState = LocalRemovalState.Removing(activeKey)
            dispatchSongAction(
                staleAction,
                request,
                removalHandlers { _, confirmed ->
                    confirmationRequests += 1
                    pendingConfirmation = confirmed
                },
            )

            assertEquals(0, confirmationRequests)
            assertNull(pendingConfirmation)
            assertEquals(0, removeCalls)

            removalState = LocalRemovalState.Success(activeKey)
            dispatchSongAction(
                staleAction,
                request,
                removalHandlers { _, confirmed ->
                    confirmationRequests += 1
                    pendingConfirmation = confirmed
                },
            )

            assertEquals(1, confirmationRequests)
            requireNotNull(pendingConfirmation).invoke()
            assertEquals(1, removeCalls)
        }
    }

    @Test
    fun staleSameKeyActionCannotOpenConfirmationOnceThatKeyIsRemoving() {
        val selected = authoritativeTrack("stale-click-same")
        val library = Stage1ExternalLocalLibraryState(listOf(selected))
        val selectedKey = requireNotNull(selected.mediaStoreAssetKey)
        var removalState: LocalRemovalState = LocalRemovalState.Idle
        var confirmationRequests = 0
        var removeCalls = 0
        val request = localTrackSongActionRequest(selected, SongActionContext.LocalLibrary)
            .withAuthoritativeLocalRemoval(
                externalLibrary = library,
                removalInProgress = { removalState is LocalRemovalState.Removing },
                onRemoveImportedExternal = {
                    removeCalls += 1
                    true
                },
            )
        val staleAction = songActionsFor(request, false).single { it.id == SongActionId.RemoveLocal }

        removalState = LocalRemovalState.Removing(selectedKey)
        dispatchSongAction(
            staleAction,
            request,
            removalHandlers { _, _ -> confirmationRequests += 1 },
        )

        assertEquals(0, confirmationRequests)
        assertEquals(0, removeCalls)
    }

    @Test
    fun alreadyOpenConfirmationNoOpsIfAnotherRemovalStartsBeforeConfirm() {
        val selected = authoritativeTrack("dialog-race")
        val library = Stage1ExternalLocalLibraryState(listOf(selected))
        var removalActive = false
        var removeCalls = 0
        val request = localTrackSongActionRequest(selected, SongActionContext.LocalLibrary)
            .withAuthoritativeLocalRemoval(
                externalLibrary = library,
                removalInProgress = { removalActive },
                onRemoveImportedExternal = {
                    removeCalls += 1
                    true
                },
            )
        val confirmed = requireNotNull(request.sourceRemoval).onConfirmed
        removalActive = true
        confirmed()
        assertEquals(0, removeCalls)
    }

    @Test
    fun removalActionReturnsAfterAnyTerminalStateAndKeepsNonPlayableMembershipEligibility() {
        val variants = listOf(
            authoritativeTrack("terminal-permission-denied", LocalBackingFileAvailability.Available, isPlayable = false),
            authoritativeTrack("terminal-missing", LocalBackingFileAvailability.Missing, isPlayable = false),
            authoritativeTrack("terminal-volume", LocalBackingFileAvailability.Unavailable, isPlayable = false),
        )
        variants.forEach { track ->
            val library = Stage1ExternalLocalLibraryState(listOf(track))
            listOf(
                LocalRemovalState.Success(track.mediaStoreAssetKey!!),
                LocalRemovalState.StorageFailure(track.mediaStoreAssetKey),
                LocalRemovalState.RefreshFailure(track.mediaStoreAssetKey),
            ).forEach { terminal ->
                val request = localTrackSongActionRequest(track, SongActionContext.LocalLibrary)
                    .withAuthoritativeLocalRemoval(
                        externalLibrary = library,
                        removalInProgress = { terminal is LocalRemovalState.Removing },
                        onRemoveImportedExternal = { true },
                    )
                assertTrue(songActionsFor(request, false).any { it.id == SongActionId.RemoveLocal })
            }
        }
    }

    @Test
    fun playerMoreUsesCurrentMembershipAndNeverMutatesExistingQueueOccurrence() {
        val track = authoritativeTrack("player")
        val library = Stage1ExternalLocalLibraryState(listOf(track))
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(track.asPlaybackQueueEntry()), 0)
        val beforeQueue = player.state.queueEntries
        var removedKey: MediaStoreAssetKey? = null

        val currentRequest = requireNotNull(
            resolvePlayerMoreRequest(
                playerState = player.state,
                downloadLibrary = Stage1DownloadLibraryState(emptyList()),
                externalLocalLibrary = library,
                anchor = SongOverflowAnchor(0, 0, 1, 1),
                onRemoveImportedExternal = { key ->
                    removedKey = key
                    true
                },
            ),
        )
        assertTrue(playerMoreActionsFor(currentRequest).any { it.id == SongActionId.RemoveLocal })
        requireNotNull(currentRequest.sourceRemoval).onConfirmed()
        assertEquals(track.mediaStoreAssetKey, removedKey)
        assertEquals(beforeQueue, player.state.queueEntries)

        library.replaceProjection(listOf(track.copy(membershipAuthoritative = false)))
        val staleRequest = requireNotNull(
            resolvePlayerMoreRequest(
                playerState = player.state,
                downloadLibrary = Stage1DownloadLibraryState(emptyList()),
                externalLocalLibrary = library,
                anchor = SongOverflowAnchor(0, 0, 1, 1),
                onRemoveImportedExternal = { error("stale membership must not remove") },
            ),
        )
        assertFalse(playerMoreActionsFor(staleRequest).any { it.id == SongActionId.RemoveLocal })
        assertEquals(beforeQueue, player.state.queueEntries)
    }

    @Test
    fun playerMoreSuppressesOnlyRemoveLocalWhileAnyRemovalIsActive() {
        val track = authoritativeTrack("player-active")
        val library = Stage1ExternalLocalLibraryState(listOf(track))
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(track.asPlaybackQueueEntry()), 0)
        val activeRequest = requireNotNull(
            resolvePlayerMoreRequest(
                playerState = player.state,
                downloadLibrary = Stage1DownloadLibraryState(emptyList()),
                externalLocalLibrary = library,
                anchor = SongOverflowAnchor(0, 0, 1, 1),
                removalInProgress = { true },
                onRemoveImportedExternal = { error("active removal must suppress coordinator admission") },
            ),
        )
        val actions = playerMoreActionsFor(activeRequest)
        assertFalse(actions.any { it.id == SongActionId.RemoveLocal })
        assertTrue(actions.any { it.id == SongActionId.Share })
        assertTrue(actions.any { it.id == SongActionId.SongInfo })
        assertTrue(actions.any { it.id == SongActionId.Quality })
    }

    @Test
    fun stalePlayerMoreRemoveLocalCannotOpenConfirmationDuringAnotherRemoval() {
        val active = authoritativeTrack("player-stale-active")
        val current = authoritativeTrack("player-stale-current")
        val library = Stage1ExternalLocalLibraryState(listOf(active, current))
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(current.asPlaybackQueueEntry()), 0)
        var removalState: LocalRemovalState = LocalRemovalState.Idle
        var confirmationRequests = 0
        var removeCalls = 0
        val request = requireNotNull(
            resolvePlayerMoreRequest(
                playerState = player.state,
                downloadLibrary = Stage1DownloadLibraryState(emptyList()),
                externalLocalLibrary = library,
                anchor = SongOverflowAnchor(0, 0, 1, 1),
                removalInProgress = { removalState is LocalRemovalState.Removing },
                onRemoveImportedExternal = {
                    removeCalls += 1
                    true
                },
            ),
        )
        val actions = playerMoreActionsFor(request)
        val staleAction = actions.single { it.id == SongActionId.RemoveLocal }
        assertTrue(actions.any { it.id == SongActionId.Share })
        assertTrue(actions.any { it.id == SongActionId.SongInfo })
        assertTrue(actions.any { it.id == SongActionId.Quality })

        removalState = LocalRemovalState.Removing(requireNotNull(active.mediaStoreAssetKey))
        dispatchSongAction(
            staleAction,
            request,
            removalHandlers { _, _ -> confirmationRequests += 1 },
        )

        assertEquals(0, confirmationRequests)
        assertEquals(0, removeCalls)
    }

    @Test
    fun terminalFeedbackIsTruthfulConsumedOnceAndRearmedByTheNextOperation() {
        val key = MediaStoreAssetKey("external_primary", 91L)
        val tracker = LocalRemovalFeedbackTracker()

        assertNull(tracker.noticeFor(LocalRemovalState.Removing(key)))
        assertEquals(
            "未能从本地音乐移除，歌曲仍保留在本地音乐中。请稍后重试。",
            tracker.noticeFor(LocalRemovalState.StorageFailure(key)),
        )
        assertNull(tracker.noticeFor(LocalRemovalState.StorageFailure(key)))
        assertNull(tracker.noticeFor(LocalRemovalState.Removing(key)))
        assertEquals(
            "已从本地音乐移除，但本地音乐列表刷新失败。",
            tracker.noticeFor(LocalRemovalState.RefreshFailure(key)),
        )
        assertNull(tracker.noticeFor(LocalRemovalState.RefreshFailure(key)))
        tracker.onRemovalAdmitted()
        assertEquals(
            "已从本地音乐移除，但本地音乐列表刷新失败。",
            tracker.noticeFor(LocalRemovalState.RefreshFailure(key)),
        )
    }

    private fun removalHandlers(
        onConfirmationRequired: (SongAction, () -> Unit) -> Unit,
    ): SongActionHandlers = SongActionHandlers(
        onPlayNext = {},
        onToggleFavorite = {},
        onAddToPlaylist = {},
        onDownload = {},
        onShare = {},
        onShowInformation = {},
        onConfirmationRequired = onConfirmationRequired,
    )

    private fun authoritativeTrack(
        suffix: String,
        backingAvailability: LocalBackingFileAvailability = LocalBackingFileAvailability.Available,
        isPlayable: Boolean = true,
    ): LocalExternalTrack {
        val key = MediaStoreAssetKey("external_primary", suffix.hashCode().toLong().and(Long.MAX_VALUE))
        return LocalExternalTrack(
            id = "real-local-$suffix",
            title = "Track $suffix",
            artist = "Artist",
            album = "Album",
            durationMs = 120_000L,
            quality = AudioQuality.Standard,
            artworkStyle = LocalArtworkStyle.BlueHour,
            format = "MP3",
            fileSizeLabel = "4 MB",
            addedTimeLabel = "刚刚",
            localLocation = "content://media/external/audio/media/${key.mediaStoreId}",
            audioAssetCapability = LocalAudioAssetCapability(
                backingFileAvailability = backingAvailability,
                sizeBytes = 4_000_000L,
            ),
            mediaStoreAssetKey = key,
            membershipAuthoritative = true,
            isPlayable = isPlayable,
        )
    }
}
