package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 30, 33])
class AndroidLiteVideoNumberCompatibilityTest {
    @Test fun numericMetadataAcceptsExactIntegersButNeverRoundsOrWraps() {
        val parser = LiteVideoRealDetailResponseParser()
        val id = LiteSearchMvId.fromNumber(7, LiteVideoBackend.LITE, LiteVideoLeafPolicy.SEARCH_ID_PROOF)
        fun read(status: String) = parser.parse(
            """{"status":$status,"error_code":0,"data":[{"video_id":"7","sd_hash":"1234567890ABCDEF1234567890ABCDEF"}]}""",
            id,
        )
        assertTrue(read("1.000") is RemoteDataResult.Success)
        // Both would become 1 with ordinary truncation to Int.
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), read("1.5"))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), read("4294967297"))
    }

    @Test fun strictLongMetadataConversionChecksBothBoundsAndRejectsFractionalNumbers() {
        fun read(number: String): Long? = JsonParser.parseString(number).strictLongNumberElement()
        assertEquals(Long.MAX_VALUE, read("9223372036854775807.0"))
        assertEquals(Long.MIN_VALUE, read("-9223372036854775808"))
        assertEquals(1250L, read("1.25e3"))
        for (invalid in listOf("9223372036854775808", "-9223372036854775809",
            "18446744073709551617", "12.5", "\"1\"", "true", "null")) {
            assertNull(invalid, read(invalid))
        }
    }
}
