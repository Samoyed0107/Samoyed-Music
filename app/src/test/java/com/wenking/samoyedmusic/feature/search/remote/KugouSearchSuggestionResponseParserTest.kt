package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchSuggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouSearchSuggestionResponseParserTest {
    private val parser = KugouSearchSuggestionResponseParser()

    @Test
    fun genericUnlabelledGroup_mapsOnlyHintInfoAndPreservesProviderOrder() {
        val result = parser.parse(
            envelope(
                """
                {"LableName":"","RecordDatas":[
                  {"HintInfo":"周杰伦","Hot":1,"MatchCount":120,"Use":1},
                  {"HintInfo":"周杰伦 晴天"}
                ]},
                {"LableName":"MV","RecordDatas":[{"HintInfo":"晴天 MV"}]},
                {"LableName":"专辑","RecordDatas":[{"HintInfo":"叶惠美"}]}
                """.trimIndent(),
            ),
        ) as RemoteDataResult.Success<List<SearchSuggestion>>

        assertEquals(listOf("周杰伦", "周杰伦 晴天"), result.value.map(SearchSuggestion::text))
        assertEquals(result.value.size, result.value.map(SearchSuggestion::id).distinct().size)
        assertTrue(result.value.all { it.id.startsWith("kugou-tip-") })
    }

    @Test
    fun genericIdentity_isDeterministicWithoutProviderCatalogIdentity() {
        val body = envelope("""{"LableName":null,"RecordDatas":[{"HintInfo":"你"},{"HintInfo":"你"}]}""")
        val first = (parser.parse(body) as RemoteDataResult.Success<List<SearchSuggestion>>).value
        val second = (parser.parse(body) as RemoteDataResult.Success<List<SearchSuggestion>>).value

        assertEquals(first, second)
        assertNotEquals(first[0].id, first[1].id)
    }

    @Test
    fun emptyFirstGenericAndPopulatedSecond_consumesLaterGenericGroup() {
        val result = parser.parse(
            envelope(
                """{"LableName":"","RecordDatas":[]},
                   {"LableName":null,"RecordDatas":[{"HintInfo":"周杰伦"}]}""",
            ),
        ) as RemoteDataResult.Success<List<SearchSuggestion>>

        assertEquals(listOf("周杰伦"), result.value.map(SearchSuggestion::text))
    }

    @Test
    fun multipleGenericGroups_preserveProviderOrderAndIgnoreTypedGroups() {
        val result = parser.parse(
            envelope(
                """{"LableName":"","RecordDatas":[{"HintInfo":"A"},{"HintInfo":"B"}]},
                   {"LableName":"MV","RecordDatas":[{"HintInfo":"ignored MV"}]},
                   {"LableName":null,"RecordDatas":[{"HintInfo":"C"}]}""",
            ),
        ) as RemoteDataResult.Success<List<SearchSuggestion>>

        assertEquals(listOf("A", "B", "C"), result.value.map(SearchSuggestion::text))
    }

    @Test
    fun identicalHintsAcrossGenericGroups_receiveDistinctDeterministicIds() {
        val body = envelope(
            """{"LableName":"","RecordDatas":[{"HintInfo":"A"}]},
               {"LableName":null,"RecordDatas":[{"HintInfo":"A"}]}""",
        )
        val first = (parser.parse(body) as RemoteDataResult.Success<List<SearchSuggestion>>).value
        val second = (parser.parse(body) as RemoteDataResult.Success<List<SearchSuggestion>>).value

        assertEquals(first, second)
        assertEquals(2, first.size)
        assertNotEquals(first[0].id, first[1].id)
    }

    @Test
    fun emptyGenericOrTypedOnlyGroups_areSuccessfulEmpty() {
        val emptyGeneric = parser.parse(envelope("""{"LableName":"","RecordDatas":[]}"""))
        val invalidHintsAcrossGenericGroups = parser.parse(
            envelope(
                """{"LableName":"","RecordDatas":[{}, {"HintInfo":"   "}]},
                   {"LableName":null,"RecordDatas":[{"HintInfo":null}]}""",
            ),
        )
        val typedOnly = parser.parse(
            envelope(
                """{"LableName":"MV","RecordDatas":[{"HintInfo":"某 MV"}]},
                   {"LableName":"专辑","RecordDatas":[{"HintInfo":"某专辑"}]}""",
            ),
        )

        assertEquals(RemoteDataResult.Success(emptyList<SearchSuggestion>()), emptyGeneric)
        assertEquals(RemoteDataResult.Success(emptyList<SearchSuggestion>()), invalidHintsAcrossGenericGroups)
        assertEquals(RemoteDataResult.Success(emptyList<SearchSuggestion>()), typedOnly)
    }

    @Test
    fun missingOptionalProviderMetadataAndUnicodeHint_areAccepted() {
        val result = parser.parse(
            envelope("""{"LableName":"","RecordDatas":[{"HintInfo":"secret base ～君がくれたもの～"}]}"""),
        ) as RemoteDataResult.Success<List<SearchSuggestion>>

        assertEquals("secret base ～君がくれたもの～", result.value.single().text)
    }

    @Test
    fun malformedSuccessfulEnvelope_isInvalidResponse() {
        listOf(
            "{not-json",
            """{"status":1,"error_code":0}""",
            """{"status":1,"error_code":0,"data":[{"LableName":""}]}""",
        ).forEach { body ->
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parser.parse(body),
            )
        }
    }

    @Test
    fun providerError_isProviderFailureNotFakeFallback() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "Parameter Error")),
            parser.parse("""{"status":1,"error_code":152,"error_msg":"Parameter Error"}"""),
        )
    }

    private fun envelope(groups: String): String =
        """{"status":1,"error_code":0,"error_msg":"","data":[$groups]}"""
}
