package com.wenking.samoyedmusic.feature.comments

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CommentsC4PlayerIntegrationTest {
    @Test
    fun rootOwnsOneDemandDrivenCommentsOwnerWithoutCommentsDestination() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val destinations = File("src/main/java/com/wenking/samoyedmusic/core/navigation/AppDestination.kt").readText()

        assertEquals(1, Regex("PlayerCommentsStateOwner\\s*\\(").findAll(nav).count())
        assertTrue(nav.contains("defaultKugouSongCommentsRepository()"))
        assertTrue(nav.contains("rememberCoroutineScope()"))
        assertTrue(nav.contains("LaunchedEffect(playerCommentsOpen, playerState.currentSong?.id)"))
        assertTrue(nav.contains("playerCommentsOwner.state.songId == playerCommentsSong?.id"))
        assertTrue(nav.contains("if (playerCommentsOpen && playerCommentsEnabled)"))
        val openBlockStart = nav.indexOf("val onPlayerComments: () -> Unit = {")
        val openBlockEnd = nav.indexOf("LaunchedEffect(playerCommentsOpen", startIndex = openBlockStart)
        assertTrue(openBlockStart >= 0 && openBlockEnd > openBlockStart)
        val openBlock = nav.substring(openBlockStart, openBlockEnd)
        assertTrue(openBlock.contains("val currentSong = playerState.currentSong"))
        assertTrue(openBlock.contains("commentsEligibility(currentSong) is CommentsEligibility.Available"))
        assertTrue(openBlock.contains("playerCommentsOwner.acceptCurrentSong(currentSong)"))
        listOf(
            "onPlayerPlayQueue(",
            "onPlayerPlayPause(",
            "onPlayerPrevious(",
            "onPlayerNext(",
            "onPlayerRepeat(",
            "onPlayerSeek(",
            "onPlayerQueue(",
        ).forEach { playbackMutation -> assertFalse(openBlock.contains(playbackMutation)) }
        assertFalse(destinations.contains("Comments"))
    }

    @Test
    fun standardAndImmersivePlayersUseTheSameRootCommentsCallbackAndDoNotOwnRepositories() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val standard = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt").readText()
        val immersive = File("src/main/java/com/wenking/samoyedmusic/feature/player/ImmersiveLyricsScreen.kt").readText()

        assertTrue(standard.contains("commentsEnabled: Boolean"))
        assertTrue(standard.contains("onComments: () -> Unit"))
        assertTrue(immersive.contains("commentsEnabled: Boolean"))
        assertTrue(immersive.contains("onComments: () -> Unit"))
        assertEquals(2, Regex("onComments\\s*=\\s*onPlayerComments").findAll(nav).count())
        listOf(standard, immersive).forEach { source ->
            assertFalse(source.contains("CommentsRepository"))
            assertFalse(source.contains("KugouSongCommentsRepository"))
            assertFalse(source.contains("PlayerCommentsStateOwner"))
        }
    }

    @Test
    fun commentsPresentationIsAReadOnlyDismissibleBottomSheet() {
        val surface = File("src/main/java/com/wenking/samoyedmusic/feature/comments/PlayerCommentsSurface.kt").readText()
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()

        assertTrue(surface.contains("ModalBottomSheet"))
        assertTrue(surface.contains("onDismissRequest = onDismiss"))
        assertTrue(surface.contains("PlayerCommentsSurface("))
        assertTrue(nav.contains("onDismiss = { playerCommentsOpen = false }"))
        val overlayBlock = nav.substring(nav.lastIndexOf("PlayerCommentsOverlay("), nav.indexOf("removalNotice?.let"))
        assertFalse(overlayBlock.contains("navController"))
        listOf("onPostComment", "onDeleteComment", "onLikeComment", "onReplyComment").forEach { forbidden ->
            assertFalse(surface.contains(forbidden))
            assertFalse(nav.contains(forbidden))
        }
    }

    @Test
    fun acceptingTheSameCanonicalSongAgainDoesNotCreateNPlusOneFetches() = runTest {
        var calls = 0
        val resource = CommentResourceRef("resource")
        val owner = PlayerCommentsStateOwner(
            repository = CommentsRepository { _, _, _, _ ->
                calls += 1
                RemoteDataResult.Success(
                    CommentsPage(resource, emptyList(), 0, 300, endReached = true),
                )
            },
            scope = this,
        )
        val song = remoteSong("same")

        owner.acceptCurrentSong(song)
        runCurrent()
        owner.acceptCurrentSong(song.copy(title = "same identity, recomposed presentation"))
        runCurrent()

        assertEquals(1, calls)
    }

    @Test
    fun managedRemoteDownloadKeepsCommentsIdentityWhilePureLocalCannotFabricateIt() {
        val remote = remoteSong("managed")
        val managed = DownloadedKugouTrack(
            id = "managed-download:${remote.id}",
            song = remote,
            artworkStyle = LocalArtworkStyle.BlueHour,
            downloadedQualityLabel = "HQ",
            format = "MP3",
            fileSizeLabel = null,
            downloadedTimeLabel = "刚刚",
            localLocation = null,
        )
        val local = remote.copy(id = "local_mediastore_v1:external_primary:42", hash = null)

        assertSame(remote, managed.asPlaybackSong())
        assertEquals(CommentsEligibility.Available("managed"), commentsEligibility(managed.asPlaybackSong()))
        assertEquals(CommentsEligibility.Unavailable, commentsEligibility(local))
    }

    @Test
    fun commentsStateWorkDoesNotMutatePlaybackState() = runTest {
        val current = remoteSong("current")
        val next = remoteSong("next")
        val player = FakePlayerController(
            queue = listOf(current, next),
            initialQueueIndex = 0,
            initialPositionMs = 91_000L,
            initiallyPlaying = true,
        )
        val before = player.state
        val resource = CommentResourceRef("resource")
        val owner = PlayerCommentsStateOwner(
            repository = CommentsRepository { _, _, _, _ ->
                RemoteDataResult.Success(
                    CommentsPage(resource, emptyList(), 0, 300, endReached = true),
                )
            },
            scope = this,
        )

        owner.acceptCurrentSong(requireNotNull(player.state.currentSong))
        runCurrent()

        assertEquals(before, player.state)
        assertSame(before.queue, player.state.queue)
        assertSame(before.currentSong, player.state.currentSong)
    }

    private fun remoteSong(nativeId: String) = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = "title-$nativeId",
        artist = "artist",
        album = "album",
        artworkUrl = null,
        durationMs = 240_000L,
        quality = AudioQuality.HighQuality,
        playbackAccess = PlaybackAccess.Free,
    )
}
