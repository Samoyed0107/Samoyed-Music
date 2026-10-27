package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.download.providerNativeDownloadCandidate
import com.wenking.samoyedmusic.feature.player.lyricsLookupEvidence
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLitePublicRankProtocolTest {
    private val context = KugouAnonymousContext(
        mid = "0123456789abcdef0123456789abcdef",
        dfid = "1ABCDEF0123456789ABCDEF0",
        uuid = "abcdef0123456789abcdef0123456789",
    )

    @Test
    fun rankListAndInfoUseLiteQualifiedSignedGetWire() {
        val factory = KugouLitePublicRankRequestFactory(context = context, clockSeconds = { 1_700_000_000L })
        val list = factory.rankList()
        assertEquals("/ocean/v6/rank/list", list.url.encodedPath)
        assertEquals("3116", list.url.queryParameter("appid"))
        assertEquals("11440", list.url.queryParameter("clientver"))
        assertEquals("2", list.url.queryParameter("plat"))
        assertEquals("0", list.url.queryParameter("withsong"))
        assertEquals("0", list.url.queryParameter("parentid"))
        assertLiteSignature(list)

        val info = factory.rankInfo("6666", "7", "cn")
        assertEquals("/ocean/v6/rank/info", info.url.encodedPath)
        assertEquals("6666", info.url.queryParameter("rankid"))
        assertEquals("7", info.url.queryParameter("rank_cid"))
        assertEquals("1", info.url.queryParameter("with_album_img"))
        assertEquals("cn", info.url.queryParameter("zone"))
        assertLiteSignature(info)
    }

    @Test
    fun rankAudioUsesLiteSignedPostBodyAndTid() {
        val request = KugouLitePublicRankRequestFactory(context = context, clockSeconds = { 1_700_000_000L })
            .rankAudio(rankId = "6666", rankCid = "7", page = 2, pageSize = 20)
        assertEquals("/openapi/kmr/v2/rank/audio", request.url.encodedPath)
        assertEquals("POST", request.method)
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11440", request.url.queryParameter("clientver"))
        assertEquals("369", request.header("kg-tid"))
        val buffer = Buffer()
        requireNotNull(request.body).writeTo(buffer)
        val bodyText = buffer.readUtf8()
        val body = JsonParser.parseString(bodyText).asJsonObject
        assertEquals("6666", body["rank_id"].asString)
        assertEquals("7", body["rank_cid"].asString)
        assertEquals(2, body["page"].asInt)
        assertEquals(20, body["pagesize"].asInt)
        assertEquals(1, body["type"].asInt)
        val unsigned = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { requireNotNull(request.url.queryParameter(it)) }
        assertEquals(KugouSigningProfile.LITE_ANDROID.sign(unsigned, bodyText), request.url.queryParameter("signature"))
    }

    @Test
    fun parserPreservesProviderOrderIdentityPagingAndRejectsHashConflictForPlayback() {
        val parser = KugouLitePublicRankParser()
        val list = parser.parseRankList(
            """{"status":1,"data":{"info":[
              {"rankid":11,"rank_cid":2,"rankname":"榜一","imgurl":"a"},
              {"rankid":12,"rankname":"榜二","classify":"流行"}
            ]}}""",
        ) as RemoteDataResult.Success
        assertEquals(listOf("11", "12"), list.value.map { it.rankId })
        assertEquals(listOf("榜一", "榜二"), list.value.map { it.name })

        val hash = "0123456789ABCDEF0123456789ABCDEF"
        val otherHash = "11111111111111111111111111111111"
        val page = parser.parseRankAudio(
            body = """{"status":1,"data":{"total":2,"rank_cid":2,"songlist":[
              {"album_audio_id":101,"audio_id":201,"album_id":301,"songname":"A","singername":"AA",
               "deprecated":{"hash":"$hash"},"audio_info":{"hash_128":"$hash"}},
              {"album_audio_id":102,"audio_id":202,"album_id":302,"songname":"B","singername":"BB",
               "deprecated":{"hash":"$hash"},"audio_info":{"hash_128":"$otherHash"}}
            ]}}""",
            rankId = "11",
            requestedRankCid = "2",
            page = 1,
            pageSize = 30,
        ) as RemoteDataResult.Success
        assertEquals(2, page.value.songs.size)
        assertTrue(page.value.endReached)
        assertTrue(page.value.songs[0].playbackQualified)
        assertTrue(page.value.songs[1].identityConflict)
        assertFalse(page.value.songs[1].playbackQualified)
        assertNull(page.value.songs[1].toPlaybackQueueEntryOrNull("11", "2", 2))
    }

    @Test
    fun validRankRowMapsDirectlyToProviderNativePlaybackDownloadAndLyricsEvidence() {
        val hash = "0123456789ABCDEF0123456789ABCDEF"
        val song = KugouLitePublicRankSong(
            providerAlbumAudioId = "101",
            providerAudioId = "201",
            providerAlbumId = "301",
            providerHash = hash,
            identityConflict = false,
            title = "A",
            artist = "AA",
            album = "Album",
            artworkUrl = null,
            durationMs = 200_000L,
        )
        val entry = requireNotNull(song.toPlaybackQueueEntryOrNull("11", "2", 1))
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, entry.source)
        val source = entry.sourceContext as PlaybackSourceContext.KugouProviderNativeResolution
        assertEquals("101", source.providerAlbumAudioId)
        assertEquals("201", source.providerAudioId)
        assertEquals("301", source.providerAlbumId)
        assertEquals(hash, source.providerHash)
        assertEquals(PlaybackAccess.Unresolved, entry.presentation.playbackAccess)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), entry.remoteBinding?.provenance)
        assertNotNull(entry.rankIdentityKey)

        val candidate = requireNotNull(providerNativeDownloadCandidate(entry))
        assertEquals(101L, candidate.identity.albumAudioId)
        assertEquals(hash, candidate.candidateHash)

        val lyrics = requireNotNull(entry.lyricsLookupEvidence())
        assertEquals(KugouBackend.LITE, lyrics.backend)
        assertEquals("101", lyrics.providerAlbumAudioId)
        assertEquals(hash, lyrics.hash)
    }

    private fun assertLiteSignature(request: okhttp3.Request) {
        val unsigned = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { requireNotNull(request.url.queryParameter(it)) }
        assertEquals(KugouSigningProfile.LITE_ANDROID.sign(unsigned), request.url.queryParameter("signature"))
    }
}
