package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAudioMetadataProtocolTest {
    @Test
    fun batchRequestUsesStandardKmrAudioWireAndKeepsOneRequestBody() {
        val request = KugouAudioMetadataRequestFactory(
            context = KugouAnonymousContext(mid = "123"),
            clockSeconds = { 1_760_000_000L },
        ).create(listOf("111", "222"))
        val bodyText = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        val body = JsonParser.parseString(bodyText).asJsonObject

        assertEquals("/kmr/v2/audio", request.url.encodedPath)
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("238", request.header("KG-TID"))
        assertEquals("1005", request.url.queryParameter("appid"))
        assertEquals("20489", request.url.queryParameter("clientver"))
        assertTrue(request.url.queryParameter("signature")?.isNotBlank() == true)
        assertEquals("base,audio_info", body["fields"].asString)
        assertEquals(
            listOf(111L, 222L),
            body["data"].asJsonArray.map { it.asJsonObject["entity_id"].asLong },
        )
    }

    @Test
    fun parserBindsTimelengthMillisecondsByExactAlbumAudioIdRegardlessOfResponseOrder() {
        val result = KugouAudioMetadataResponseParser().parse(
            body = """
                {
                  "status":1,
                  "error_code":0,
                  "data":[
                    {"base":{"album_audio_id":222},"audio_info":{"timelength":234567}},
                    {"base":{"album_audio_id":111},"audio_info":{"timelength":"123456"}}
                  ]
                }
            """.trimIndent(),
            requestedProviderSongIds = listOf("111", "222"),
        ) as RemoteDataResult.Success<Map<String, Long>>

        assertEquals(mapOf("222" to 234_567L, "111" to 123_456L), result.value)
    }

    @Test
    fun missingDurationRemainsUnknownButMalformedOrForeignRowsFailClosed() {
        val parser = KugouAudioMetadataResponseParser()
        val missing = parser.parse(
            """{"status":1,"data":[{"base":{"album_audio_id":111},"audio_info":{"hash":"0123456789abcdef0123456789abcdef"}}]}""",
            listOf("111"),
        ) as RemoteDataResult.Success<Map<String, Long>>
        assertTrue(missing.value.isEmpty())

        assertTrue(
            parser.parse(
                """{"status":1,"data":[{"base":{"album_audio_id":111},"audio_info":{"timelength":"3:21"}}]}""",
                listOf("111"),
            ) is RemoteDataResult.Failure,
        )
        assertTrue(
            parser.parse(
                """{"status":1,"data":[{"base":{"album_audio_id":999},"audio_info":{"timelength":123456}}]}""",
                listOf("111"),
            ) is RemoteDataResult.Failure,
        )
    }
}
