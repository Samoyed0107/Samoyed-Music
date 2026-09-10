package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchSuggestion

internal data class KugouSearchSuggestionEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: List<KugouSearchSuggestionGroupDto>?,
)

internal data class KugouSearchSuggestionGroupDto(
    @SerializedName("LableName") val labelName: String?,
    @SerializedName("RecordDatas") val recordDatas: List<KugouSearchSuggestionRecordDto>?,
)

internal data class KugouSearchSuggestionRecordDto(
    @SerializedName("HintInfo") val hintInfo: String?,
)

internal class KugouSearchSuggestionResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<List<SearchSuggestion>> {
        val envelope = try {
            gson.fromJson(body, KugouSearchSuggestionEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } catch (_: RuntimeException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

        val errorCode = envelope.errorCode
            ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        if (errorCode != 0) {
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(
                    code = errorCode,
                    message = envelope.errorMessage?.takeIf(String::isNotBlank),
                ),
            )
        }
        if (envelope.status != 1) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }

        val groups = envelope.data
            ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val suggestions = ArrayList<SearchSuggestion>()
        groups.forEach { group ->
            if (!group.labelName.isNullOrBlank()) return@forEach

            val records = group.recordDatas
                ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            records.forEach { record ->
                val text = record.hintInfo?.takeIf(String::isNotBlank) ?: return@forEach
                val index = suggestions.size
                suggestions += SearchSuggestion(
                    id = "kugou-tip-$index-${text.hashCode().toUInt().toString(16)}",
                    text = text,
                )
            }
        }
        return RemoteDataResult.Success(suggestions)
    }
}
