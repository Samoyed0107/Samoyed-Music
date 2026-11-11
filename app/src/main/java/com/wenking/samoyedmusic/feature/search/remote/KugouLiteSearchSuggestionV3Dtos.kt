package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchSuggestion

internal data class KugouLiteSearchSuggestionV3EnvelopeDto(
    val status: Int?,
    val data: List<KugouLiteSearchSuggestionV3GroupDto>?,
)

internal data class KugouLiteSearchSuggestionV3GroupDto(
    @SerializedName("RecordDatas") val recordDatas: List<KugouLiteSearchSuggestionV3RecordDto>?,
)

internal data class KugouLiteSearchSuggestionV3RecordDto(
    @SerializedName("HintInfo") val hintInfo: String?,
    val icon: Int?,
)

internal class KugouLiteSearchSuggestionV3ResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<List<SearchSuggestion>> {
        val envelope = try {
            gson.fromJson(body, KugouLiteSearchSuggestionV3EnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } catch (_: RuntimeException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

        val status = envelope.status
            ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        if (status == 0) {
            return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code = 0, message = null))
        }

        val seenText = LinkedHashSet<String>()
        val suggestions = ArrayList<SearchSuggestion>()
        envelope.data.orEmpty().forEach { group ->
            group.recordDatas.orEmpty().forEach { record ->
                // Icon is presentation metadata, not a provider capability gate.
                // Unknown future icon types still carry valid HintInfo text.
                val text = record.hintInfo?.takeIf(String::isNotBlank) ?: return@forEach
                if (!seenText.add(text)) return@forEach
                suggestions += SearchSuggestion(
                    id = "kugou-lite-v3-tip-${suggestions.size}-${text.hashCode().toUInt().toString(16)}",
                    text = text,
                )
            }
        }
        return RemoteDataResult.Success(suggestions)
    }
}
