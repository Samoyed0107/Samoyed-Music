package com.wenking.samoyedmusic.feature.songaction

import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.localmusic.localTrackSongActionRequest
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddCoordinator
import com.wenking.samoyedmusic.feature.playlist.defaultStage1PlaylistLibraryState
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongActionContractTest {
    private val downloads = Stage1DownloadLibraryState(FakeLocalDownloadData.downloadedTracks)
    private val song = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "song-action-1",
        ).canonicalId(),
        hash = "hash-song-action-1",
        title = "Northbound",
        artist = "Mira",
        album = "Open Roads",
        artworkUrl = null,
        durationMs = 245_000L,
        quality = AudioQuality.SuperQuality,
        playbackAccess = PlaybackAccess.Free,
    )

    @Test
    fun actionMatrix_isCapabilityDrivenForCanonicalContexts() {
        val remote = downloads.resolve(
            remoteSongActionRequest(
                song,
                SongActionContext.RemoteCatalog,
            ),
        )
        assertEquals(
            listOf(
                SongActionId.PlayNext,
                SongActionId.Favorite,
                SongActionId.AddToPlaylist,
                SongActionId.Download,
                SongActionId.Share,
                SongActionId.SongInfo,
            ),
            songActionsFor(remote, isFavorite = false).map(SongAction::id),
        )

        val recent = remoteSongActionRequest(
            song,
            SongActionContext.Recent,
            sourceRemoval = SongSourceRemoval(SongSourceRemovalKind.Recent, onConfirmed = {}),
        )
        assertEquals(SongActionId.RemoveRecent, songActionsFor(recent, false).last().id)

        val mismatchedRemote = remoteSongActionRequest(
            song,
            SongActionContext.RemoteCatalog,
            sourceRemoval = SongSourceRemoval(SongSourceRemovalKind.Recent, onConfirmed = {}),
        )
        assertFalse(songActionsFor(mismatchedRemote, false).any { it.id == SongActionId.RemoveRecent })

        val favorites = remoteSongActionRequest(song, SongActionContext.Favorites)
        assertFalse(songActionsFor(favorites, true).any { it.id == SongActionId.RemoveRecent })
        assertFalse(songActionsFor(favorites, true).any { it.id == SongActionId.RemoveFromPlaylist })
    }

    @Test
    fun readOnlyPlaylist_cannotRemoveSource_evenWithMismatchedCallback() {
        val request = remoteSongActionRequest(
            song,
            SongActionContext.Playlist("public-1", SongCollectionAccess.ReadOnly),
            sourceRemoval = SongSourceRemoval(SongSourceRemovalKind.OwnedPlaylist, onConfirmed = {}),
        )

        assertFalse(songActionsFor(request, false).any { it.id == SongActionId.RemoveFromPlaylist })
    }

    @Test
    fun ownedPlaylist_exposesTypedSourceRemoval() {
        val request = remoteSongActionRequest(
            song,
            SongActionContext.Playlist("owned-1", SongCollectionAccess.OwnedWritable),
            sourceRemoval = SongSourceRemoval(SongSourceRemovalKind.OwnedPlaylist, onConfirmed = {}),
        )

        assertEquals(SongActionId.RemoveFromPlaylist, songActionsFor(request, false).last().id)
    }

    @Test
    fun favoriteLabel_usesFrozenMembershipWording() {
        val request = remoteSongActionRequest(song, SongActionContext.Search)

        assertEquals("收藏", songActionsFor(request, false).single { it.id == SongActionId.Favorite }.label)
        assertEquals("已收藏", songActionsFor(request, true).single { it.id == SongActionId.Favorite }.label)
    }

    @Test
    fun unknownFavoriteMembershipHasNeutralDisabledOverflowAction() {
        val request = remoteSongActionRequest(song, SongActionContext.Search)
        val unknown = songActionsFor(request, AccountFavoriteMembership.Unknown)
            .single { it.id == SongActionId.Favorite }

        assertEquals("收藏状态未知", unknown.label)
        assertFalse(unknown.enabled)
        assertFalse(songActionsFor(request.copy(capabilities = request.capabilities.copy(
            favoriteUnavailableReason = "账号写入暂不可用",
        )), AccountFavoriteMembership.Favorite).single { it.id == SongActionId.Favorite }.enabled)
    }

    @Test
    fun i01HeartUsesTypedMembershipAndDoesNotInferFavoriteFromText() {
        val request = remoteSongActionRequest(song, SongActionContext.Search)
        val states = listOf(
            Triple(AccountFavoriteMembership.NotFavorite, false, true),
            Triple(AccountFavoriteMembership.Favorite, true, true),
            Triple(AccountFavoriteMembership.PendingFavorite, true, false),
            Triple(AccountFavoriteMembership.PendingUnfavorite, false, false),
        )
        states.forEach { (membership, isFilled, enabled) ->
            val action = songActionsFor(request, membership).single { it.id == SongActionId.Favorite }
            assertEquals(membership, action.favoriteMembership)
            assertEquals(isFilled, action.favoriteHeartIsFilledOrNull())
            assertEquals(enabled, action.enabled)
        }
        val unknown = songActionsFor(request, AccountFavoriteMembership.Unknown)
            .single { it.id == SongActionId.Favorite }
        assertNull(unknown.favoriteHeartIsFilledOrNull())
        assertFalse(unknown.enabled)

        val renamed = unknown.copy(label = "取消收藏")
        assertNull(renamed.favoriteHeartIsFilledOrNull())
        assertFalse(renamed.enabled)
        assertNull(
            SongAction(SongActionId.Share, "收藏", group = SongActionGroup.ExternalInformation)
                .favoriteHeartIsFilledOrNull(),
        )
    }

    @Test
    fun i01SingleHeartClickDispatchesWithoutConfirmationButKeepsDestructiveFences() {
        val request = remoteSongActionRequest(song, SongActionContext.Favorites)
        var toggles = 0
        var confirms = 0
        val callbacks = SongActionHandlers(
            onPlayNext = {},
            onToggleFavorite = { toggles++ },
            onAddToPlaylist = {},
            onDownload = {},
            onShare = {},
            onShowInformation = {},
            onConfirmationRequired = { _, _ -> confirms++ },
        )
        val add = songActionsFor(request, AccountFavoriteMembership.NotFavorite)
            .single { it.id == SongActionId.Favorite }
        val remove = songActionsFor(request, AccountFavoriteMembership.Favorite)
            .single { it.id == SongActionId.Favorite }
        dispatchSongAction(add, request, callbacks)
        dispatchSongAction(remove, request, callbacks)
        assertEquals(2, toggles)
        assertEquals(0, confirms)

        val pending = songActionsFor(request, AccountFavoriteMembership.PendingFavorite)
            .single { it.id == SongActionId.Favorite }
        dispatchSongAction(pending, request, callbacks)
        assertEquals(2, toggles)
        assertEquals(0, confirms)

        val download = downloads.resolve(request)
        val downloadAction = songActionsFor(download, AccountFavoriteMembership.NotFavorite)
            .first { it.id == SongActionId.Download }
        dispatchSongAction(downloadAction, download, callbacks)
        assertEquals(1, confirms) // Download still requires its existing confirmation route.
    }

    @Test
    fun favoriteDispatch_usesExistingRootOwner_withoutChangingPlayback() {
        val favorites = FakeFavoriteUiState()
        val player = FakePlayerController(
            queue = listOf(song, song.copy(id = "song-action-2")),
            initialQueueIndex = 0,
            initialPositionMs = 81_000L,
            initiallyPlaying = true,
        )
        val before = player.state
        val request = remoteSongActionRequest(song, SongActionContext.RemoteCatalog)
        val favoriteAction = songActionsFor(request, false).single { it.id == SongActionId.Favorite }

        dispatchSongAction(favoriteAction, request, handlers(player, favorites))
        assertTrue(favorites.isFavorite(song.id))
        assertEquals(listOf(song.id), favorites.favoriteSongs.map(Song::id))
        assertEquals(before, player.state)

        dispatchSongAction(favoriteAction, request, handlers(player, favorites))
        assertFalse(favorites.isFavorite(song.id))
        assertEquals(before, player.state)
    }

    @Test
    fun downloadAction_reflectsAvailableAndCompletedManagedState() {
        val available = downloads.resolve(
            remoteSongActionRequest(
                song,
                SongActionContext.RemoteCatalog,
            ),
        )
        val downloaded = downloads.resolve(
            localTrackSongActionRequest(
                track = FakeLocalDownloadData.downloadedTracks.first(),
                context = SongActionContext.DownloadCollection,
            ),
        )

        assertNotNull(songActionsFor(available, false).find { it.id == SongActionId.Download && it.label == "下载" })
        assertNotNull(
            songActionsFor(downloaded, false).find {
                it.id == SongActionId.DeleteDownload && it.label == "删除下载" && it.destructive
            },
        )
        assertNull(songActionsFor(downloaded, false).find { it.id == SongActionId.Download })
    }

    @Test
    fun completedStandardSongRowsExposeOneSharedUpgradeActionAcrossCanonicalContexts() {
        val contexts = listOf(
            SongActionContext.Search,
            SongActionContext.RemoteAlbum,
            SongActionContext.Playlist("playlist-1", SongCollectionAccess.ReadOnly),
            SongActionContext.Favorites,
        )

        contexts.forEach { context ->
            val request = remoteSongActionRequest(song, context).copy(
                capabilities = remoteSongActionRequest(song, context).capabilities.copy(
                    downloadState = SongDownloadState.CompletedManaged(onDeleteConfirmed = {}),
                ),
            )
            val action = songActionsFor(
                request,
                favoriteMembership = AccountFavoriteMembership.NotFavorite,
                allowQualityUpgrade = true,
            ).single { it.id == SongActionId.Download }

            assertEquals("升级音质", action.label)
            assertFalse(action.destructive)
        }
    }

    @Test
    fun singleSongDownload_requiresConfirmationAndDelegatesOnlyAfterConfirm() {
        val library = Stage1DownloadLibraryState(emptyList())
        val request = library.resolve(
            remoteSongActionRequest(song, SongActionContext.RemoteCatalog),
        )
        val action = songActionsFor(request, false).single { it.id == SongActionId.Download }
        var pendingConfirm: (() -> Unit)? = null

        dispatchSongAction(
            action = action,
            request = request,
            handlers = SongActionHandlers(
                onPlayNext = {},
                onToggleFavorite = {},
                onAddToPlaylist = {},
                onDownload = library::completeDownload,
                onShare = {},
                onShowInformation = {},
                onConfirmationRequired = { requestedAction, confirmed ->
                    assertEquals(SongActionId.Download, requestedAction.id)
                    pendingConfirm = confirmed
                },
            ),
        )

        assertFalse(library.isDownloaded(song.id))
        assertEquals("确认下载“${song.title}”吗？", songActionConfirmationMessage(action, song.title))
        requireNotNull(pendingConfirm).invoke()
        assertTrue(library.isDownloaded(song.id))
    }

    @Test
    fun destructiveConfirmationCopy_containsNoImplementationBoundaryLanguage() {
        val downloaded = downloads.resolve(
            localTrackSongActionRequest(
                track = FakeLocalDownloadData.downloadedTracks.first(),
                context = SongActionContext.DownloadCollection,
            ),
        )
        val removeLocalAction = SongAction(
            id = SongActionId.RemoveLocal,
            label = "从本地音乐移除",
            destructive = true,
            group = SongActionGroup.ContextRemoval,
        )
        val deleteAction = songActionsFor(downloaded, false).single { it.id == SongActionId.DeleteDownload }
        val messages = listOf(
            songActionConfirmationMessage(deleteAction, song.title),
            songActionConfirmationMessage(removeLocalAction, song.title),
        )

        assertEquals("确定删除“${song.title}”的下载吗？", messages[0])
        assertEquals("确定从本地音乐移除“${song.title}”吗？歌曲文件将保留在设备中。", messages[1])
        assertEquals("移除", songActionConfirmationLabel(removeLocalAction))
        listOf("受管下载记录", "不会声称", "未声明物理删除", "Stage 1", "Fake").forEach { forbidden ->
            assertTrue(messages.none { forbidden in it })
        }
    }

    @Test
    fun songInformation_neverFabricatesRemotePath_butKeepsKnownLocalMetadata() {
        val remote = remoteSongInformation(song)
        val local = localTrackSongActionRequest(
            track = FakeLocalDownloadData.localTracks.first(),
            context = SongActionContext.LocalLibrary,
        ).information

        assertFalse(remote.fields.any { it.id == SongInformationFieldId.LocalPath })
        assertTrue(local.fields.any { it.id == SongInformationFieldId.LocalPath })
        assertTrue(local.fields.any { it.id == SongInformationFieldId.Format })
        assertTrue(local.fields.any { it.id == SongInformationFieldId.FileSize })
    }

    @Test
    fun remoteSongInformation_onlyPublishesPositiveQualityEvidence() {
        listOf(AudioQuality.Standard, AudioQuality.Unknown).forEach { quality ->
            val information = remoteSongInformation(song.copy(quality = quality))

            assertFalse(information.fields.any { it.id == SongInformationFieldId.Quality })
        }

        mapOf(
            AudioQuality.HighQuality to "HQ",
            AudioQuality.SuperQuality to "SQ",
            AudioQuality.HiRes to "Hi-Res",
        ).forEach { (quality, expectedLabel) ->
            val information = remoteSongInformation(song.copy(quality = quality))
            val qualityField = information.fields.single { it.id == SongInformationFieldId.Quality }

            assertEquals(expectedLabel, qualityField.value)
        }
    }

    @Test
    fun localSongInformation_preservesManagedDownloadStandardAndImportedLocalUnknown() {
        fun qualityLabel(quality: AudioQuality, origin: SongMediaOrigin): String = localSongInformation(
            song = song.copy(quality = quality),
            origin = origin,
            album = song.album,
            format = "MP3",
            fileSize = null,
            addedOrDownloaded = null,
            localPath = "Music/test.mp3",
        ).fields.single { it.id == SongInformationFieldId.Quality }.value

        assertEquals("标准", qualityLabel(AudioQuality.Standard, SongMediaOrigin.ManagedDownload))
        assertEquals("未知", qualityLabel(AudioQuality.Unknown, SongMediaOrigin.LocalFile))
    }

    @Test
    fun playbackAccessDoesNotEraseSeparateStructuralDownloadRequestability() {
        val canonical = song.copy(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                "song-action-download",
            ).canonicalId(),
        )
        val results = listOf(
            PlaybackAccess.Free,
            PlaybackAccess.VipRequired,
            PlaybackAccess.Unavailable("known unavailable"),
            PlaybackAccess.Unresolved,
        ).map { access ->
            isDownloadStructurallyRequestable(canonical.copy(playbackAccess = access))
        }

        assertEquals(listOf(true, true, true, true), results)
        assertTrue(remoteSongActionRequest(canonical, SongActionContext.Search).capabilities.canDownload)
        assertFalse(isDownloadStructurallyRequestable(canonical.copy(id = "not-canonical")))
    }

    @Test
    fun addToPlaylist_usesCanonicalRootCoordinatorAndPlaylistSongIndependentlyOfFavoriteSong() {
        val request = remoteSongActionRequest(song, SongActionContext.Search).let { remote ->
            remote.copy(
                capabilities = remote.capabilities.copy(
                    favoriteSong = null,
                    playlistSong = song,
                ),
            )
        }
        val coordinator = PlaylistAddCoordinator(defaultStage1PlaylistLibraryState())
        val action = songActionsFor(request, false).single { it.id == SongActionId.AddToPlaylist }

        dispatchSongAction(
            action,
            request,
            handlers(
                player = FakePlayerController(emptyList()),
                favorites = FakeFavoriteUiState(),
                onAdd = coordinator::open,
            ),
        )

        assertEquals(listOf(song.id), coordinator.activeRequest?.songs?.map(Song::id))
        assertTrue(coordinator.isOpen)
    }

    @Test
    fun triggerLocalAnchor_opensBelowOrFlipsAboveAndClampsToViewport() {
        val normal = SongOverflowAnchor(left = 900, top = 200, right = 948, bottom = 248)
        assertEquals(628 to 248, normal.popupPosition(1_000, 700, 320, 300, 16))

        val nearBottom = SongOverflowAnchor(left = 900, top = 620, right = 948, bottom = 668)
        assertEquals(628 to 320, nearBottom.popupPosition(1_000, 700, 320, 300, 16))
    }

    private fun handlers(
        player: FakePlayerController,
        favorites: FakeFavoriteUiState,
        onAdd: (PlaylistAddRequest) -> Unit = {},
    ): SongActionHandlers = SongActionHandlers(
        onPlayNext = { player.enqueueNext(listOf(it.song)) },
        onToggleFavorite = favorites::toggle,
        onAddToPlaylist = onAdd,
        onDownload = {},
        onShare = {},
        onShowInformation = {},
        onConfirmationRequired = { _, confirmed -> confirmed() },
    )
}
