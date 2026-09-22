package com.wenking.samoyedmusic.feature.video.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouVideoRelationRequestFactory
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionOptions
import kotlinx.coroutines.runBlocking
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
    fun multipleSongRefsRemainOneProviderRequest() = runBlocking {
        var requestCount = 0
        var requestBody = ""
        val dataSource = KugouVideoRelationRemoteDataSource(
            requestFactory = KugouVideoRelationRequestFactory(
                context = KugouAnonymousContext(mid = "123"),
                clockSeconds = { 1_760_000_000L },
            ),
            executeRequest = { request ->
                requestCount += 1
                requestBody = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":1,"error_code":0,"data":[[],[]]}""",
                    ),
                )
            },
        )

        val result = dataSource.loadRelations(listOf(songA, songB))

        assertTrue(result is RemoteDataResult.Success)
        assertEquals(1, requestCount)
        assertTrue(requestBody.contains("\"album_audio_id\":\"855700298\""))
        assertTrue(requestBody.contains("\"album_audio_id\":\"433157310\""))
    }

    @Test
    fun parserKeepsRawHdpicBoundToExactSongAndVideoRelationWithoutChangingIdentityOrRenditions() {
        val body = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"hdpic":"http://imge.kugou.com/stdmusic/{size}/song-a.jpg","h264":{"hd_hash":"HASH-A"}},{"video_id":99,"h264":{"ld_hash":"HASH-MISSING-ART"}}],[{"video_id":17737761,"hdpic":"https://imge.kugou.com/stdmusic/{size}/song-b.jpg","h264":{"hd_hash":"HASH-B"}}]]}"""

        val result = KugouVideoRelationResponseParser().parse(body, listOf(songA, songB)) as RemoteDataResult.Success<VideoRelationBatch>
        val relationA = result.value.relationsFor(songA).first { it.videoRef.nativeId == "17737761" }
        val relationMissing = result.value.relationsFor(songA).first { it.videoRef.nativeId == "99" }
        val relationB = result.value.relationsFor(songB).single()

        assertEquals(relationA.videoRef, relationB.videoRef)
        assertEquals("http://imge.kugou.com/stdmusic/{size}/song-a.jpg", result.value.rawArtworkFor(relationA))
        assertEquals("https://imge.kugou.com/stdmusic/{size}/song-b.jpg", result.value.rawArtworkFor(relationB))
        assertNull(result.value.rawArtworkFor(relationMissing))
        assertEquals(setOf("HASH-A", "HASH-B"), result.value.renditionsFor(relationA.videoRef).mapNotNull { it.providerHash }.toSet())
        assertEquals(listOf("HASH-MISSING-ART"), result.value.renditionsFor(relationMissing.videoRef).mapNotNull { it.providerHash })
    }

    @Test
    fun duplicateCanonicalRelationKeepsArtworkFromItsFirstProviderRowOnly() {
        val body = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"hdpic":"https://imge.kugou.com/stdmusic/{size}/first.jpg","h264":{"hd_hash":"HASH-A"}},{"video_id":17737761,"hdpic":"https://imge.kugou.com/stdmusic/{size}/later.jpg","h264":{"ld_hash":"HASH-B"}}]]}"""

        val result = KugouVideoRelationResponseParser().parse(body, listOf(songA)) as RemoteDataResult.Success<VideoRelationBatch>
        val relation = result.value.relationsFor(songA).single()

        assertEquals(0, relation.providerOrder)
        assertEquals("https://imge.kugou.com/stdmusic/{size}/first.jpg", result.value.rawArtworkFor(relation))
        assertEquals(setOf("HASH-A", "HASH-B"), result.value.renditionsFor(relation.videoRef).mapNotNull { it.providerHash }.toSet())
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

    @Test
    fun structurallyExactDuplicateRenditionObservationsCollapseWithoutLosingEvidence() {
        val body = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"h264":{"hd_hash":"HASH-A","hd_width":1280,"hd_height":720,"hd_bitrate":1000,"hd_filesize":2000}},{"video_id":17737761,"h264":{"hd_hash":"HASH-A","hd_width":1280,"hd_height":720,"hd_bitrate":1000,"hd_filesize":2000}}]]}"""

        val result = KugouVideoRelationResponseParser().parse(body, listOf(songA)) as RemoteDataResult.Success<VideoRelationBatch>
        val videoRef = result.value.relationsFor(songA).single().videoRef

        assertEquals(1, result.value.renditionCandidatesFor(videoRef).size)
    }

    @Test
    fun sameRawHashDimensionConflictReachesDownloadProjectorAndFailsClosed() {
        val body = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"h264":{"hd_hash":"HASH-A","hd_width":1280,"hd_height":720}},{"video_id":17737761,"h264":{"hd_hash":"HASH-A","hd_width":1920,"hd_height":1080}}]]}"""

        val result = KugouVideoRelationResponseParser().parse(body, listOf(songA)) as RemoteDataResult.Success<VideoRelationBatch>
        val videoRef = result.value.relationsFor(songA).single().videoRef
        val candidates = result.value.renditionCandidatesFor(videoRef)

        assertEquals(listOf(720, 1080), candidates.map { it.height })
        assertTrue(VideoDownloadRenditionOptions.project(videoRef, candidates).isEmpty())
        assertEquals(listOf(720), result.value.renditionsFor(videoRef).map { it.height })
    }

    @Test
    fun sameRawHashContainerConflictReachesDownloadProjectorAndFailsClosed() {
        val videoRef = video("17737761")
        val mp4 = rendition(videoRef, "HASH-A", width = 1280, height = 720, container = "mp4")
        val m4v = mp4.copy(containerFamily = "m4v")
        val batch = VideoRelationBatch(
            relationsBySong = emptyMap(),
            renditionsByVideo = mapOf(videoRef to listOf(mp4, m4v)),
        )

        val candidates = batch.renditionCandidatesFor(videoRef)

        assertEquals(listOf("mp4", "m4v"), candidates.map { it.containerFamily })
        assertTrue(VideoDownloadRenditionOptions.project(videoRef, candidates).isEmpty())
        assertEquals(listOf(mp4), batch.renditionsFor(videoRef))
    }

    @Test
    fun caseAndWhitespaceHashAliasesReachSemanticReconciliationUnchanged() {
        val body = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"h264":{"hd_hash":" HASH-A ","hd_width":1280,"hd_height":720,"hd_bitrate":1000}},{"video_id":17737761,"h264":{"hd_hash":"HASH-A","hd_width":1280,"hd_height":720,"hd_bitrate":1500}},{"video_id":17737761,"h264":{"hd_hash":"hash-a","hd_width":1280,"hd_height":720,"hd_bitrate":2000}}]]}"""

        val result = KugouVideoRelationResponseParser().parse(body, listOf(songA)) as RemoteDataResult.Success<VideoRelationBatch>
        val videoRef = result.value.relationsFor(songA).single().videoRef
        val candidates = result.value.renditionCandidatesFor(videoRef)

        assertEquals(listOf(" HASH-A ", "HASH-A", "hash-a"), candidates.map { it.providerHash })
        assertEquals(
            listOf("hash-a"),
            VideoDownloadRenditionOptions.project(videoRef, candidates).map { it.rendition.providerHash },
        )
        assertEquals(listOf("HASH-A", "hash-a"), result.value.renditionsFor(videoRef).map { it.providerHash })
    }

    @Test
    fun unrelatedHashesAndCodecFamiliesRemainIndependent() {
        val body = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"h264":{"hd_hash":"SHARED","hd_width":1280,"hd_height":720,"ld_hash":"OTHER","ld_width":480,"ld_height":270},"h265":{"hd_hash":"SHARED","hd_width":1280,"hd_height":720}}]]}"""

        val result = KugouVideoRelationResponseParser().parse(body, listOf(songA)) as RemoteDataResult.Success<VideoRelationBatch>
        val videoRef = result.value.relationsFor(songA).single().videoRef
        val candidates = result.value.renditionCandidatesFor(videoRef)

        assertEquals(3, candidates.size)
        assertEquals(setOf("AVC_H264", "HEVC_H265"), candidates.mapNotNull { it.codecFamily }.toSet())
        assertEquals(setOf("SHARED", "OTHER"), candidates.mapNotNull { it.providerHash }.toSet())
        assertEquals(listOf("720p", "270p"), VideoDownloadRenditionOptions.project(videoRef, candidates).map { it.label })
        assertEquals(3, result.value.renditionsFor(videoRef).size)
    }

    private fun video(nativeId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, nativeId)

    private fun rendition(
        videoRef: RemoteCatalogRef,
        hash: String,
        width: Int,
        height: Int,
        container: String,
    ) = VideoRendition(
        videoRef = videoRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        width = width,
        height = height,
        providerHash = hash,
        containerFamily = container,
    )

    private fun song(nativeId: String) = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
}
