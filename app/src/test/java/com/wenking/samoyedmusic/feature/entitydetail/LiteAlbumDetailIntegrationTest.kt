package com.wenking.samoyedmusic.feature.entitydetail

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumRealResponse
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumParsed
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteAlbumDetailIntegrationTest {
    private val albumId = LiteAlbumId.of(960399)

    @Test
    fun realDetailAndElevenRowSongListLoadInProviderOrderWithOneAnonymousContext() = runBlocking {
        val requests = mutableListOf<Request>()
        val repository = repository { request ->
            requests += request
            successResponseFor(request)
        }

        val content = repository.loadAlbum(albumId) as LiteAlbumLoad.Content
        assertEquals("魔杰座", content.detail.name)
        assertEquals("周杰伦", content.detail.authorName)
        assertEquals("2008-10-15", content.detail.publishDate)
        assertEquals("国语", content.detail.language)
        assertEquals("录音室专辑", content.detail.type)
        assertEquals(
            listOf(
                "龙战骑士", "给我一首歌的时间", "蛇舞", "花海", "魔术先生", "说好的幸福呢",
                "兰亭序", "流浪诗人", "时光机", "乔克叔叔", "稻香",
            ),
            content.songPage.members.map { it.title },
        )
        assertEquals(11, content.songPage.members.size)
        assertEquals(2, requests.size)
        assertEquals(requests[0].header("mid"), requests[1].header("mid"))
        assertEquals("-", requests[0].header("dfid"))
        assertEquals("-", requests[1].header("dfid"))
        assertEquals("-", requests[0].url.queryParameter("uuid"))
        assertEquals("-", requests[1].url.queryParameter("uuid"))
    }

    @Test
    fun songListFailureRetainsVerifiedDetailAsDetailOnly() = runBlocking {
        val repository = repository { request ->
            if (request.url.encodedPath == "/kmr/v2/albums") {
                RemoteDataResult.Success(KugouHttpResponse(200, fixture("detail.json")))
            } else {
                RemoteDataResult.Failure(RemoteDataError.Network)
            }
        }
        val load = repository.loadAlbum(albumId) as LiteAlbumLoad.DetailOnly
        assertEquals("魔杰座", load.detail.name)
        assertTrue(load.songListFailure is LiteAlbumFailure.Transport)
    }

    @Test
    fun missingMemberAlbumIdentityNeverBecomesRenderableContent() = runBlocking {
        val badSongList = JsonParser.parseString(fixture("songlist.json")).asJsonObject
        badSongList.getAsJsonObject("data").getAsJsonArray("songs")[4]
            .asJsonObject.getAsJsonObject("base").remove("album_id")
        val repository = repository { request ->
            if (request.url.encodedPath == "/kmr/v2/albums") {
                RemoteDataResult.Success(KugouHttpResponse(200, fixture("detail.json")))
            } else {
                RemoteDataResult.Success(KugouHttpResponse(200, badSongList.toString()))
            }
        }
        val load = repository.loadAlbum(albumId)
        assertTrue(load is LiteAlbumLoad.DetailOnly)
        assertFalse(load is LiteAlbumLoad.Content)
    }

    @Test
    fun detailIdentityMismatchFailsBeforeSongListDispatch() = runBlocking {
        val badDetail = JsonParser.parseString(fixture("detail.json")).asJsonObject
        badDetail.getAsJsonArray("data")[0].asJsonObject.addProperty("album_id", "960398")
        var calls = 0
        val repository = repository { request ->
            calls++
            check(request.url.encodedPath == "/kmr/v2/albums")
            RemoteDataResult.Success(KugouHttpResponse(200, badDetail.toString()))
        }
        assertTrue(repository.loadAlbum(albumId) is LiteAlbumLoad.Error)
        assertEquals(1, calls)
    }

    @Test
    fun routeReplacementCancelsOrRejectsLateStaleResponse() = runBlocking {
        val a = CompletableDeferred<LiteAlbumLoad>()
        val b = CompletableDeferred<LiteAlbumLoad>()
        val idA = LiteAlbumId.of(960399)
        val idB = LiteAlbumId.of(960400)
        val owner = owner(LiteAlbumRepository { id -> if (id == idA) a.await() else b.await() })

        owner.ensureAlbum(idA)
        yield()
        owner.ensureAlbum(idB)
        yield()
        b.complete(realLoad(idB))
        yield()
        a.complete(realLoad(idA))
        yield()

        val state = owner.state as LiteAlbumState.Content
        assertEquals(idB, state.albumId)
    }

    @Test
    fun litePresentationUsesSharedPlaybackAndNativeDownloadsWithoutStandardFallbackActions() {
        val presentation = File(
            "src/main/java/com/wenking/samoyedmusic/feature/entitydetail/LiteAlbumDetailDestination.kt",
        ).readText()
        listOf(
            "onEnqueueNext", "onSongActionRequest", "onAddToPlaylist",
            "PlaybackService", "Media3", "Standard fallback",
        ).forEach { forbidden ->
            assertFalse("Lite Album must preserve native action boundaries: $forbidden", presentation.contains(forbidden))
        }
        assertTrue(presentation.contains("member.nativeAudioId"))
        assertTrue(presentation.contains("member.nativeAlbumAudioId"))
        assertTrue(presentation.contains("playAllEnabled = queue.isNotEmpty()"))
        // Downloaded playable Lite audio is also a valid local playback source.
        assertTrue(presentation.contains("playbackEnabled = localEntry != null || index in queue.indices"))
        assertTrue(presentation.contains("liteAlbumDownloadCandidate(detail, member)"))
        assertTrue(presentation.contains("dimTitleWhenPlaybackUnavailable = false"))

        val navHost = File(
            "src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt",
        ).readText()
        val liteStart = navHost.indexOf("is AlbumDetailRouteSource.Lite -> LiteAlbumDetailDestination(")
        val standardStart = navHost.indexOf("is AlbumDetailRouteSource.Remote ->", liteStart)
        assertTrue("Lite Album route branch must exist before Standard remote branch", liteStart >= 0 && standardStart > liteStart)
        val liteBranch = navHost.substring(liteStart, standardStart)
        assertTrue(liteBranch.contains("albumId = source.albumId"))
        listOf(
            "onPlayQueue =",
            "onPlayerQueueNext =",
            "resolvedSongActionRequest",
            "onAddToPlaylist",
        ).forEach { forbidden ->
            assertFalse("Lite route must not dispatch Standard playback/action dependency: $forbidden", liteBranch.contains(forbidden))
        }
        assertTrue(liteBranch.contains("onPlayQueueEntries = onPlayerPlayQueueEntries"))
        // The native Lite download route gained quality selection and shared
        // playback queue-next. Neither adds Standard fallback transport.
        assertTrue(liteBranch.contains(
            "onDownloadsAdmitted = { candidates -> downloadLibrary.admitLiteAlbumDownloads(candidates) }",
        ))
        assertTrue(liteBranch.contains("downloadLibrary.admitLiteAlbumDownloads(candidates, quality)"))
        assertTrue(liteBranch.contains("onQueueNextEntry = { entry -> onPlayerQueueNextEntries(listOf(entry)) }"))
    }

    private fun CoroutineScope.owner(repository: LiteAlbumRepository) =
        LiteAlbumStateOwner(repository, this)

    private fun repository(
        execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    ) = KugouLiteAlbumRepository(
        execute = execute,
        guidSeed = { "fixed-lite-album-guid" },
    )

    private fun successResponseFor(request: Request): RemoteDataResult<KugouHttpResponse> =
        when (request.url.encodedPath) {
            "/kmr/v2/albums" -> RemoteDataResult.Success(KugouHttpResponse(200, fixture("detail.json")))
            "/v1/album_audio/lite" -> RemoteDataResult.Success(KugouHttpResponse(200, fixture("songlist.json")))
            else -> error("Unexpected Lite Album endpoint: " + request.url.encodedPath)
        }

    private fun realLoad(id: LiteAlbumId): LiteAlbumLoad.Content {
        val detail = KugouLiteAlbumRealResponse.detail(id, 200, detailFor(id))
        val songs = KugouLiteAlbumRealResponse.songs(id, 1, 30, 200, songListFor(id))
        check(detail is LiteAlbumParsed.Success)
        check(songs is LiteAlbumParsed.Success)
        return LiteAlbumLoad.Content(detail.value, songs.value)
    }

    private fun detailFor(id: LiteAlbumId): String =
        JsonParser.parseString(fixture("detail.json")).asJsonObject.apply {
            getAsJsonArray("data")[0].asJsonObject.addProperty("album_id", id.value.toString())
        }.toString()

    private fun songListFor(id: LiteAlbumId): String =
        JsonParser.parseString(fixture("songlist.json")).asJsonObject.apply {
            getAsJsonObject("data").getAsJsonArray("songs").forEach { row ->
                row.asJsonObject.getAsJsonObject("base").addProperty("album_id", id.value)
            }
        }.toString()

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("lite-album-real/$name")).readText()
}
