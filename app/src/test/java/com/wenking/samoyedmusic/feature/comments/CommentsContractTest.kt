package com.wenking.samoyedmusic.feature.comments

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
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.comments.remote.KugouSongCommentsRepository
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CommentsContractTest {
    @Test
    fun resolverKeepsMixSongAndAlbumAudioRolesDistinctAndOccurrenceQualified() {
        val standard = canonicalEntry("101", KugouBackend.STANDARD, "occ-standard")
        val lite = canonicalEntry("101", KugouBackend.LITE, "occ-lite")
        val albumAudio = providerNativeEntry("101", KugouBackend.LITE, "occ-album")

        val standardTarget = requireNotNull(resolveCommentsTarget(standard))
        val liteTarget = requireNotNull(resolveCommentsTarget(lite))
        val albumTarget = requireNotNull(resolveCommentsTarget(albumAudio))

        assertEquals(CommentSongLocator.MixSongId("101"), standardTarget.locator)
        assertEquals(CommentSongLocator.MixSongId("101"), liteTarget.locator)
        assertEquals(CommentSongLocator.AlbumAudioId("101"), albumTarget.locator)
        assertNotEquals(standardTarget, liteTarget)
        assertNotEquals(liteTarget, albumTarget)
        assertEquals("occ-album", albumTarget.occurrenceId.value)
    }

    @Test
    fun resolverFailsClosedForUnknownBackendOrBindingMismatch() {
        val song = remoteSong("201")
        val unknown = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("unknown"),
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.UnknownLegacy,
                KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "201"),
            ),
        )
        assertNull(resolveCommentsTarget(unknown))

        // PlaybackQueueEntry itself rejects an inconsistent provider binding before resolution.
        assertTrue(
            runCatching {
                providerNativeEntry("301", KugouBackend.LITE, "bad").copy(
                    remoteBinding = KugouRemoteBinding(
                        KugouBackendProvenance.Known(KugouBackend.LITE),
                        KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "302"),
                    ),
                )
            }.isFailure,
        )
    }

    @Test
    fun managedDownloadKeepsLocalPlaybackAndUsesSeparateCommentsIdentity() {
        for (backend in listOf(KugouBackend.STANDARD, KugouBackend.LITE)) {
            val remote = canonicalEntry("711", backend, "occ-$backend")
            val local = remote.copy(
                source = PlaybackQueueSource.ManagedDownload,
                sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external/audio/media/711"),
                remoteBinding = null,
            )
            val binding = requireNotNull(remote.remoteBinding)
            assertNull(local.remoteBinding)
            assertNull(resolveCommentsTarget(local))
            assertEquals(
                CommentsTarget(backend, CommentSongLocator.MixSongId("711"), local.occurrenceId),
                resolveCommentsTarget(local, binding),
            )
            assertNull(resolveCommentsTarget(local, binding.copy(provenance = KugouBackendProvenance.UnknownLegacy)))
            assertNull(resolveCommentsTarget(local, binding.copy(
                nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "712"),
            )))
            assertNull(resolveCommentsTarget(local.copy(source = PlaybackQueueSource.LocalLibrary), binding))
        }
        val native = PlaybackQueueEntry(
            song = remoteSong("721").copy(id = "lite-album:-:721:-"),
            source = PlaybackQueueSource.ManagedDownload,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external/audio/media/721"),
        )
        val binding = KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.LITE),
            KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "721"),
        )
        assertEquals(
            CommentsTarget(KugouBackend.LITE, CommentSongLocator.AlbumAudioId("721"), native.occurrenceId),
            resolveCommentsTarget(native, binding),
        )
        assertNull(resolveCommentsTarget(native.copy(source = PlaybackQueueSource.LocalLibrary), binding))
    }

    @Test
    fun repositorySeparatesBackendLocatorRoleSortAndFloorThread() = runTest {
        val calls = mutableListOf<String>()
        val source = object : KugouSongCommentsRepository.Source {
            override suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
                calls += "top/${target.backend}/${target.locator::class.simpleName}/$sortMode/$page"
                val resource = CommentResourceRef(
                    when {
                        target.backend == KugouBackend.STANDARD && target.locator is CommentSongLocator.MixSongId -> "9101"
                        target.backend == KugouBackend.STANDARD -> "9102"
                        target.locator is CommentSongLocator.MixSongId -> "9201"
                        else -> "9202"
                    },
                    target.backend,
                )
                return RemoteDataResult.Success(
                    CommentsPage(resource, listOf(comment(resource, "row-$page")), 3, 300, endReached = false),
                )
            }

            override suspend fun loadReplies(target: CommentsTarget, resource: CommentResourceRef, parentCommentId: String, page: Int, pageSize: Int): RemoteDataResult<RepliesPage> {
                calls += "floor/${target.backend}/$parentCommentId/$page"
                return RemoteDataResult.Success(
                    RepliesPage(resource, parentCommentId, listOf(reply(resource, "$parentCommentId-$page")), 2, 300, endReached = page > 1),
                )
            }
        }
        val repository = KugouSongCommentsRepository(source, nowMillis = { 1000L })
        val standard = requireNotNull(resolveCommentsTarget(canonicalEntry("401", KugouBackend.STANDARD, "s")))
        val liteAlbum = requireNotNull(resolveCommentsTarget(providerNativeEntry("401", KugouBackend.LITE, "l")))

        val s = repository.load(standard, CommentSortMode.Hot, 1, 20).success()
        val l = repository.load(liteAlbum, CommentSortMode.Hot, 1, 20).success()
        repository.load(standard, CommentSortMode.Latest, 1, 20).success()
        repository.loadReplies(standard, s.resource, "parent-a", 1, 20).success()
        repository.loadReplies(standard, s.resource, "parent-b", 1, 20).success()

        assertNotEquals(s.resource, l.resource)
        assertTrue(calls.any { it.contains("STANDARD/MixSongId/Hot") })
        assertTrue(calls.any { it.contains("LITE/AlbumAudioId/Hot") })
        assertTrue(calls.contains("floor/STANDARD/parent-a/1"))
        assertTrue(calls.contains("floor/STANDARD/parent-b/1"))
    }

    @Test
    fun ownerRejectsLateOldOccurrenceAndKeepsFloorThreadCurrent() = runTest {
        val repository = object : CommentsRepository {
            override suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
                val resource = CommentResourceRef(
                    if (target.occurrenceId.value == "occ-1") "9301" else "9302",
                    target.backend,
                )
                return RemoteDataResult.Success(
                    CommentsPage(resource, listOf(comment(resource, "row-${target.occurrenceId.value}", replies = 2)), 1, 300, true),
                )
            }
            override suspend fun loadReplies(target: CommentsTarget, resource: CommentResourceRef, parentCommentId: String, page: Int, pageSize: Int): RemoteDataResult<RepliesPage> =
                RemoteDataResult.Success(RepliesPage(resource, parentCommentId, listOf(reply(resource, "reply")), 1, 300, true))
        }
        val owner = PlayerCommentsStateOwner(repository, this)
        val first = requireNotNull(resolveCommentsTarget(canonicalEntry("501", KugouBackend.STANDARD, "occ-1")))
        val second = requireNotNull(resolveCommentsTarget(canonicalEntry("501", KugouBackend.STANDARD, "occ-2")))

        owner.acceptCurrentTarget(first)
        owner.acceptCurrentTarget(second)
        runCurrent()

        val content = owner.state as PlayerCommentsState.Content
        assertEquals(second, content.target)
        owner.openReplies(content.page.comments.single())
        runCurrent()
        val replies = owner.repliesState as PlayerRepliesState.Content
        assertEquals(second.key(), replies.thread.target)
        assertEquals(content.page.comments.single().key.providerCommentId, replies.thread.parentCommentId)
    }

    @Test
    fun providerFailureIsNotProjectedAsEmpty() = runTest {
        val repository = object : CommentsRepository {
            override suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int) =
                RemoteDataResult.Failure(RemoteDataError.ProviderFailure(10002, "provider"))
            override suspend fun loadReplies(target: CommentsTarget, resource: CommentResourceRef, parentCommentId: String, page: Int, pageSize: Int) =
                RemoteDataResult.Failure(RemoteDataError.Network)
        }
        val owner = PlayerCommentsStateOwner(repository, this)
        owner.acceptCurrentTarget(requireNotNull(resolveCommentsTarget(canonicalEntry("601", KugouBackend.STANDARD, "occ"))))
        runCurrent()
        assertTrue(owner.state is PlayerCommentsState.Error)
    }

    private fun canonicalEntry(id: String, backend: KugouBackend, occurrence: String): PlaybackQueueEntry {
        val song = remoteSong(id)
        return PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrence),
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.Known(backend),
                KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, id),
            ),
        )
    }

    private fun providerNativeEntry(id: String, backend: KugouBackend, occurrence: String): PlaybackQueueEntry =
        PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrence),
            song = null,
            source = PlaybackQueueSource.ProviderNativeRemote,
            sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
                providerAlbumAudioId = id,
                providerHash = "0123456789abcdef0123456789abcdef",
                rankIdentityKey = "rank-$id",
            ),
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.Known(backend),
                KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, id),
            ),
            presentation = PlaybackPresentation("title-$id", "artist"),
        )

    private fun remoteSong(id: String) = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = "title-$id",
        artist = "artist",
        album = null,
        artworkUrl = null,
        durationMs = 180000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )

    private fun comment(resource: CommentResourceRef, id: String, replies: Int = 0) =
        PlayerComment(CommentKey(resource, id), CommentAuthor("u", "name", null), "body", "now", 1, replies)

    private fun reply(resource: CommentResourceRef, id: String) =
        CommentReply(CommentKey(resource, id), CommentAuthor("u2", "reply", null), "reply body", "now", 2, "u", "name", "parent")

    private fun <T> RemoteDataResult<T>.success(): T = (this as RemoteDataResult.Success<T>).value
}
