package com.wenking.samoyedmusic.feature.video.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouVideoRelationRequestFactory
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouVideoRelationRemoteDataSourceTest {
    private val songA = song("855700298")
    private val songB = song("433157310")

    @Test
    fun batchRequestUsesAlbumAudioIdsFrozenRouterAndKgTid() {
        val request = KugouVideoRelationRequestFactory(
            context = KugouAnonymousContext(mid = "123"),
            clockSeconds = { 1_760_000_000L },
        ).create(listOf(songA, songB))
        val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()

        assertEquals("/kmr/v1/audio/mv", request.url.encodedPath)
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("38", request.header("KG-TID"))
        assertTrue(body.contains("\"album_audio_id\":\"855700298\""))
        assertTrue(body.contains("\"album_audio_id\":\"433157310\""))
        assertTrue(body.contains("\"fields\":\"h264,h265\""))
        assertTrue(request.url.queryParameter("signature")?.isNotBlank() == true)
    }

    @Test
    fun parserPreservesZeroOneManyProviderOrderRecommendationAndRealRenditionFields() {
        val body = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"is_recommend":0,"mv_name":"西西里","duration":233600,"h264":{"hd_hash":"BF743B9D631F8E0F920E0B42A3EB3C3C","hd_width":1280,"hd_height":720,"hd_bitrate":2138061,"hd_filesize":62437796,"ld_hash":"5F17DD1167FA768138C52DD3F3A08D73","ld_width":480,"ld_height":270,"ld_bitrate":536158,"ld_filesize":15657450},"h265":{"hd_hash":"E7C8E25062B10423FF3131086A020AE9","hd_bitrate":900000,"hd_filesize":33983491}},{"video_id":99,"is_recommend":1,"mv_name":"Alternate","duration":1000,"h264":{}}],{}]}"""

        val result = KugouVideoRelationResponseParser().parse(body, listOf(songA, songB)) as RemoteDataResult.Success<VideoRelationBatch>
        val relations = result.value.relationsFor(songA)
        assertEquals(2, relations.size)
        assertEquals(listOf(0, 1), relations.map { it.providerOrder })
        assertEquals(listOf(false, true), relations.map { it.isRecommend })
        assertTrue(result.value.relationsFor(songB).isEmpty())

        val firstVideo = relations.first().videoRef
        val renditions = result.value.renditionsFor(firstVideo)
        val h264Hd = renditions.single { it.codecFamily == "AVC_H264" && it.providerTier == "hd" }
        assertEquals(1280, h264Hd.width)
        assertEquals(720, h264Hd.height)
        assertEquals(2_138_061L, h264Hd.bitrate)
        assertEquals(62_437_796L, h264Hd.filesize)
        assertEquals("BF743B9D631F8E0F920E0B42A3EB3C3C", h264Hd.providerHash)

        val h265Hd = renditions.single { it.codecFamily == "HEVC_H265" && it.providerTier == "hd" }
        assertNull(h265Hd.width)
        assertNull(h265Hd.height)
        assertEquals(900_000L, h265Hd.bitrate)
        assertEquals(33_983_491L, h265Hd.filesize)
        assertTrue(renditions.none { it.providerTier.equals("2k", ignoreCase = true) })
    }

    @Test
    fun duplicateProviderRowsCollapseToOneCanonicalRelationKeepingFirstOrderAndConservativeRecommendationTruth() {
        val body = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"is_recommend":0,"mv_name":"first","h264":{"hd_hash":"HASH-A"}},{"video_id":17737761,"is_recommend":1,"mv_name":"duplicate","h264":{"ld_hash":"HASH-B"}}]]}"""

        val result = KugouVideoRelationResponseParser().parse(body, listOf(songA)) as RemoteDataResult.Success<VideoRelationBatch>
        val relations = result.value.relationsFor(songA)

        assertEquals(1, relations.size)
        assertEquals(0, relations.single().providerOrder)
        assertEquals(true, relations.single().isRecommend)
        assertEquals(1, relations.map { it.identity }.distinct().size)
        assertEquals(setOf("HASH-A", "HASH-B"), result.value.renditionsFor(relations.single().videoRef).mapNotNull { it.providerHash }.toSet())
        assertEquals("first", result.value.videoFor(relations.single().videoRef)?.title)
    }

    private fun song(nativeId: String) = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
}
