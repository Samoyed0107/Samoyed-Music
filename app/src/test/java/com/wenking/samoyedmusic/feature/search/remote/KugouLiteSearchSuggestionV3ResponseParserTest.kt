package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchSuggestion
import org.junit.Assert.assertEquals
import org.junit.Test

class KugouLiteSearchSuggestionV3ResponseParserTest {
    private val parser = KugouLiteSearchSuggestionV3ResponseParser()

    @Test
    fun unknownIconStillProducesValidHintTextInOriginalOrder() {
        val result = parser.parse(
            """
            {
              "status": 1,
              "data": [
                {"RecordDatas": [
                  {"HintInfo":"Secret Base","icon":0},
                  {"HintInfo":"Secret","icon":3},
                  {"HintInfo":"ignored","icon":1},
                  {"HintInfo":"Secret Base","icon":3},
                  {"HintInfo":"   ","icon":0}
                ]},
                {"RecordDatas": [
                  {"HintInfo":"Secret Base ～君がくれたもの～","icon":0}
                ]}
              ]
            }
            """.trimIndent(),
        ) as RemoteDataResult.Success<List<SearchSuggestion>>

        assertEquals(
            listOf("Secret Base", "Secret", "ignored", "Secret Base ～君がくれたもの～"),
            result.value.map(SearchSuggestion::text),
        )
        assertEquals(result.value.size, result.value.map(SearchSuggestion::id).distinct().size)
    }

    @Test
    fun nonzeroStatusWithEmptyData_isValidEmpty() {
        assertEquals(
            RemoteDataResult.Success(emptyList<SearchSuggestion>()),
            parser.parse("""{"status":1,"data":[]}"""),
        )
    }

    @Test
    fun statusZero_isProviderFailure() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code = 0, message = null)),
            parser.parse("""{"status":0,"data":[]}"""),
        )
    }

    @Test
    fun malformedJson_isFailureNotEmpty() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("{not-json"),
        )
    }
}
