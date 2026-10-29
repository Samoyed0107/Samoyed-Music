package com.wenking.samoyedmusic.feature.comments

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.wenking.samoyedmusic.PlayerSidePane
import com.wenking.samoyedmusic.PlayerSidePaneBackAction
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.asAccountPlaylistPlaybackEntries
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistSongsResponseParser
import com.wenking.samoyedmusic.feature.player.PlayerPrimaryAndSecondaryControls
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playerSidePaneBackAction
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp")
class CommentsSevenP2IntegrationRepairTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun artistParserToProductionQueuePreservesAlbumAudioIdentity() {
        val parsed = KugouArtistSongsResponseParser().parse(
            """{"status":1,"error_code":0,"data":{"total":1,"songs":[{"album_audio_id":960833630,"audio_id":650833611,"audio_name":"时间中央","author_name":"郁可唯","author_id":6539,"album_id":194920827,"authors":[{"base":{"author_id":6539,"author_name":"郁可唯"}}],"audio_info":{"hash":"0123456789abcdef0123456789abcdef","timelength":20000}}]}}""",
            pageSize = 100,
        ) as RemoteDataResult.Success
        val song = parsed.value.songs.single().song

        assertEquals("960833630", song.providerAlbumAudioId)
        assertEquals("650833611", song.providerAudioId)
        assertEquals("194920827", song.providerAlbumId)

        val entry = listOf(song).asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD).single()
        assertEquals(KugouNativeIdentityRole.ALBUM_AUDIO_ID, entry.remoteBinding?.nativeIdentity?.role)
        assertEquals(CommentSongLocator.AlbumAudioId("960833630"), requireNotNull(resolveCommentsTarget(entry)).locator)
    }

    @Test
    fun playerBackHierarchyClosesFloorBeforeCommentsPaneAndKeepsQueueSingleStep() {
        assertEquals(
            PlayerSidePaneBackAction.CloseCommentsFloor,
            playerSidePaneBackAction(PlayerSidePane.Comments, commentsFloorOpen = true),
        )
        assertEquals(
            PlayerSidePaneBackAction.ClosePane,
            playerSidePaneBackAction(PlayerSidePane.Comments, commentsFloorOpen = false),
        )
        assertEquals(
            PlayerSidePaneBackAction.ClosePane,
            playerSidePaneBackAction(PlayerSidePane.Queue, commentsFloorOpen = false),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun closingFloorCancelsLateReplyPublication() = runTest {
        var pending: Continuation<RemoteDataResult<RepliesPage>>? = null
        val resource = CommentResourceRef("99101", KugouBackend.STANDARD)
        val target = CommentsTarget(
            KugouBackend.STANDARD,
            CommentSongLocator.MixSongId("991"),
            com.wenking.samoyedmusic.playback.PlaybackQueueEntryId("occ"),
        )
        val parent = PlayerComment(
            CommentKey(resource, "p1"),
            CommentAuthor("u", "parent", null),
            "body",
            null,
            0,
            1,
        )
        val repo = object : CommentsRepository {
            override suspend fun load(
                target: CommentsTarget,
                sortMode: CommentSortMode,
                page: Int,
                pageSize: Int,
            ): RemoteDataResult<CommentsPage> =
                RemoteDataResult.Success(CommentsPage(resource, listOf(parent), 1, 300, true))

            override suspend fun loadReplies(
                target: CommentsTarget,
                resource: CommentResourceRef,
                parentCommentId: String,
                page: Int,
                pageSize: Int,
            ): RemoteDataResult<RepliesPage> = suspendCoroutine { pending = it }
        }
        val owner = PlayerCommentsStateOwner(repo, this)
        owner.acceptCurrentTarget(target)
        runCurrent()
        owner.openReplies(parent)
        runCurrent()
        owner.closeReplies()
        pending?.resume(
            RemoteDataResult.Success(
                RepliesPage(resource, "p1", emptyList(), 0, 300, true),
            ),
        )
        runCurrent()

        assertEquals(PlayerRepliesState.Closed, owner.repliesState)
    }

    @Test
    fun commentsActionIsBelowPrimaryPlayPauseControl() {
        compose.setContent {
            KugouConceptTheme {
                PlayerPrimaryAndSecondaryControls(
                    state = playerState(),
                    favoriteMembership = AccountFavoriteMembership.NotFavorite,
                    commentsEnabled = true,
                    onRepeat = {},
                    onPrevious = {},
                    onPlayPause = {},
                    onNext = {},
                    onFavorite = {},
                    onQueue = {},
                    onComments = {},
                    modifier = Modifier,
                )
            }
        }

        val playBounds = compose.onNodeWithContentDescription("播放").fetchSemanticsNode().boundsInRoot
        val commentsBounds = compose.onNodeWithContentDescription("评论").fetchSemanticsNode().boundsInRoot
        assertTrue("comments must be below play/pause controls", commentsBounds.top >= playBounds.bottom)
    }

    private fun playerState(): PlayerUiState {
        val song = Song(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                "771",
            ).canonicalId(),
            hash = "0123456789abcdef0123456789abcdef",
            title = "Track",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 180_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Free,
        )
        val entry = PlaybackQueueEntry(
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        return PlayerUiState(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            isPlaying = false,
            positionMs = 0L,
            durationMs = 180_000L,
            bufferedPositionMs = 0L,
            playbackMode = PlaybackMode.Sequential,
            playbackPhase = PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = false,
            hasNext = false,
            qualityInfo = null,
        )
    }
}
