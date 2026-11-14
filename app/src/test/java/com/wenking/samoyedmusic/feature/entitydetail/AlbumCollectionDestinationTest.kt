package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.library.*
import com.wenking.samoyedmusic.feature.account.write.*
import com.wenking.samoyedmusic.playback.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land")
class AlbumCollectionDestinationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun standardCollaborationDispatchesAndMissingMembershipCancelResolvesWithinOneClick() = scenario(false)
    @Test fun liteCollaborationDispatchesAndMissingMembershipCancelResolvesWithinOneClick() = scenario(true)

    private fun scenario(lite: Boolean) {
        val namespace = if (lite) KugouSessionNamespace.LITE else KugouSessionNamespace.STANDARD
        val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "789")
        val context = AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, "42"), SessionGeneration(7, namespace),
            AccountProvider.KUGOU, AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            AuthenticatedRequestExecutor { error("UI regression must not contact Provider") },
            sessionNamespace = namespace,
        )
        val state = mutableStateOf<AccountWriteState>(AccountWriteState.Idle)
        var collects = 0
        var cancels = 0
        var reads = 0
        val readRepository = object : AccountReadRepository {
            override suspend fun readPlaylists(context: AuthenticatedRequestContext): AccountReadResult<AccountLibrarySnapshot> {
                reads++
                // Initial read and natural post-ACK sync are both stale; next user
                // cancellation must resolve its real membership without a second click.
                return AccountReadResult.Success(AccountLibrarySnapshot(context.accountIdentity,
                    context.sessionGeneration, 7, if (reads >= 3) listOf(membership()) else emptyList(), null))
            }
            override suspend fun readPlaylistMembership(context: AuthenticatedRequestContext,
                providerListId: String, providerType: Int): AccountReadResult<AccountPlaylistTrackSnapshot> = error("Unexpected")
        }
        fun accepted(generation: Long, uncollect: Boolean): AccountWriteState = AccountWriteState.Succeeded(
            AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded()),
            AccountWriteOperationScope(context.accountIdentity, context.sessionGeneration, namespace,
                generation, if (uncollect) "album_uncollect" else if (lite) "lite_album_collect" else "album_collect",
                album.canonicalId()),
        )
        val player = PlayerUiState(emptyList(), -1, false, 0, 0, 0, PlaybackMode.Sequential,
            PlaybackPhase.Idle, null, false, false, null)
        val standardDetail = AlbumDetail(album.canonicalId(), "合作专辑", "甲 / 乙", null, null, emptyList(),
            artistRefs = listOf(ArtistRef("kugou:artist:11", "甲"), ArtistRef("kugou:artist:22", "乙")))
        val standardOwner = RemoteAlbumStateOwner(object : RemoteAlbumRepository {
            override suspend fun loadAlbum(canonicalAlbumId: String) =
                RemoteDataResult.Success(RemoteAlbumLoad.Content(standardDetail))
        })
        val liteId = LiteAlbumId.of(789)
        val detail = LiteAlbumDetail(liteId, "合作专辑", null, null, null, null, null, null, null,
            null, "甲 / 乙", null, null,
            listOf(LiteAlbumAuthor("11", "甲"), LiteAlbumAuthor("22", "乙")), null)
        val liteOwner = LiteAlbumStateOwner(LiteAlbumRepository {
            LiteAlbumLoad.Content(detail, LiteAlbumSongPage(liteId, 1, 30, 0, 0, emptyList()))
        })
        compose.setContent {
            KugouConceptTheme {
                if (lite) LiteAlbumDetailDestination(
                    albumId = liteId, onBack = {}, playerState = player, onPlayQueueEntries = { _, _ -> },
                    onPlayPause = {}, onDownloadsAdmitted = { error("Unexpected download") },
                    accountContext = context, accountWriteState = state.value,
                    onCollectAlbum = { candidate ->
                        assertNull(candidate.creatorAuthorId)
                        collects++
                        state.value = accepted(1, false)
                    },
                    onUncollectAlbum = { target, id ->
                        assertEquals(album, target); assertEquals("9001", id)
                        cancels++
                        state.value = accepted(2, true)
                    }, stateOwner = liteOwner, collectionReadRepository = readRepository,
                ) else RemoteAlbumDetailDestination(
                    canonicalAlbumId = album.canonicalId(), playerState = player, onBack = {},
                    onPlayQueue = { _, _ -> }, onEnqueueNext = {}, onPlayPause = {}, onSongActionRequest = {},
                    onVideoClick = {}, isFavorite = false, onFavoriteToggle = null,
                    onCollectAlbum = { loaded ->
                        assertEquals(2, loaded.artistRefs.size)
                        collects++
                        state.value = accepted(1, false)
                    }, onUncollectAlbum = { _, relation ->
                        assertEquals("9001", relation.providerMembershipListId)
                        cancels++
                        state.value = accepted(2, true)
                    }, accountWriteState = state.value, accountContext = context,
                    onArtistClick = {}, onAddToPlaylist = {}, stateOwner = standardOwner,
                    collectionReadRepository = readRepository,
                )
            }
        }
        compose.onNodeWithContentDescription("收藏").performClick()
        compose.onNodeWithContentDescription("已收藏").assertExists().assertHasClickAction()
        compose.runOnIdle { assertEquals(1, collects); assertEquals(2, reads); assertEquals(0, cancels) }
        compose.onNodeWithContentDescription("已收藏").performClick()
        compose.onNodeWithContentDescription("收藏").assertExists().assertHasClickAction()
        compose.runOnIdle { assertEquals(1, collects); assertEquals(1, cancels); assertEquals(3, reads) }
    }

    private fun membership() = AccountPlaylistMembership(
        providerListId = "9001", canonicalPlaylist = null, relationship = AccountPlaylistRelationship.Saved,
        providerType = 1, providerListVersion = 1, title = "旧收藏标题", description = null, artworkUrl = null,
        creator = AccountPlaylistCreatorIdentity(null, null, "789", null), providerPrivateFlag = null,
        providerPublishFlag = null, trackCount = 0, providerSort = null, createdAt = null, updatedAt = null,
        systemKind = AccountPlaylistSystemKind.Regular, providerDefaultFlag = null, tags = emptyList(),
        providerSource = 2, savedResourceKind = AccountSavedResourceKind.Album,
    )
}
