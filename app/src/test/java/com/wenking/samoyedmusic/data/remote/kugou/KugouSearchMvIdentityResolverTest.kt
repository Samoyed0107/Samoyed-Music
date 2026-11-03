package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouSearchMvIdentityResolverTest {
    private val parser = KugouSearchMvIdentityResponseParser()

    @Test
    fun batchRequestUsesMixSongIdsOnlyAsEntityLocators() {
        val lookups = listOf(
            KugouAudioIdentityLookup("111", HASH_A, null),
            KugouAudioIdentityLookup("222", HASH_B, null),
        )
        val request = KugouSearchMvIdentityRequestFactory(
            context = KugouAnonymousContext(mid = "123"),
            clockSeconds = { 1_760_000_000L },
        ).create(lookups)
        val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()

        assertTrue(body.contains("\"entity_id\":111"))
        assertTrue(body.contains("\"entity_id\":222"))
        assertTrue(body.contains("\"fields\":\"base,audio_info\""))
        assertEquals("/kmr/v2/audio", request.url.encodedPath)
    }

    @Test
    fun responseMapsMixSongIdToDistinctAlbumAudioIdByExactStandardHash() {
        val result = parser.parse(
            body = """
                {
                  "status":1,
                  "error_code":0,
                  "data":[
                    {"base":{"album_audio_id":9002},"audio_info":{"hash":"$HASH_B"}},
                    {"base":{"album_audio_id":9001},"audio_info":{"hash":"$HASH_A"}}
                  ]
                }
            """.trimIndent(),
            lookups = listOf(
                KugouAudioIdentityLookup("111", HASH_A, null),
                KugouAudioIdentityLookup("222", HASH_B, null),
            ),
        ) as RemoteDataResult.Success<Map<String, String>>

        assertEquals(mapOf("222" to "9002", "111" to "9001"), result.value)
        assertTrue(result.value["111"] != "111")
        assertTrue(result.value["222"] != "222")
    }

    @Test
    fun ambiguousHashWithoutLocatorFailsClosedInsteadOfGuessingAlbumAudioId() {
        val result = parser.parse(
            body = """
                {
                  "status":1,
                  "error_code":0,
                  "data":[
                    {"base":{"album_audio_id":9001},"audio_info":{"hash":"$HASH_A"}}
                  ]
                }
            """.trimIndent(),
            lookups = listOf(
                KugouAudioIdentityLookup("111", HASH_A, null),
                KugouAudioIdentityLookup("222", HASH_A, null),
            ),
        )
        assertTrue(result is RemoteDataResult.Failure)
    }

    @Test
    fun explicitLocatorCanResolveEvenWhenStandardHashIsAbsent() {
        val result = parser.parse(
            body = """
                {
                  "status":1,
                  "error_code":0,
                  "data":[
                    {"entity_id":222,"base":{"album_audio_id":9002}}
                  ]
                }
            """.trimIndent(),
            lookups = listOf(
                KugouAudioIdentityLookup("111", null, null),
                KugouAudioIdentityLookup("222", null, null),
            ),
        ) as RemoteDataResult.Success<Map<String, String>>
        assertEquals(mapOf("222" to "9002"), result.value)
    }

    companion object {
        private const val HASH_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        private const val HASH_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
