package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import java.io.StringReader
import java.time.LocalDate

internal val LITE_DAILY_VIP_CLAIM_PURPOSE = AuthenticatedRequestPurpose("lite-daily-vip-claim")
internal const val LITE_DAILY_VIP_CLAIM_ENDPOINT = "/youth/v1/recharge/receive_vip_listen_song"

internal fun liteDailyVipClaimRequest(day: LocalDate): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.LITE,
    purpose = LITE_DAILY_VIP_CLAIM_PURPOSE,
    endpoint = LITE_DAILY_VIP_CLAIM_ENDPOINT,
    method = "POST",
    query = mapOf("receive_day" to day.toString()),
)

internal enum class LiteDailyVipClaimOutcome(
    val confirmed: Boolean = false,
    val retryable: Boolean = false,
) {
    CLAIMED(confirmed = true),
    ALREADY_CLAIMED(confirmed = true),
    RESTRICTED,
    AUTH_REJECTED,
    PROVIDER_REJECTED,
    REQUEST_REJECTED,
    TRANSPORT_FAILURE(retryable = true),
    UNKNOWN_RESPONSE(retryable = true),
}

internal fun parseLiteDailyVipClaim(response: AuthenticatedResponse): LiteDailyVipClaimOutcome {
    if (response.failureCategory == AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT) {
        return LiteDailyVipClaimOutcome.REQUEST_REJECTED
    }
    if (response.transportFailure != null) {
        return when (response.transportFailure) {
            AuthFailure.Network, AuthFailure.Timeout -> LiteDailyVipClaimOutcome.TRANSPORT_FAILURE
            else -> LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE
        }
    }
    if (response.safeProviderHeaders.any { (name, value) ->
            (name.equals("ssa-code", ignoreCase = true) || name.equals("ssaCode", ignoreCase = true)) &&
                value.isNotBlank()
        }
    ) return LiteDailyVipClaimOutcome.RESTRICTED
    return when (response.statusCode) {
        401 -> LiteDailyVipClaimOutcome.AUTH_REJECTED
        403 -> LiteDailyVipClaimOutcome.RESTRICTED
        408, in 500..599 -> LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE
        in 200..299 -> parseClaimBody(response.body)
        in 400..499 -> when (val result = parseClaimBody(response.body)) {
            LiteDailyVipClaimOutcome.ALREADY_CLAIMED,
            LiteDailyVipClaimOutcome.RESTRICTED,
            LiteDailyVipClaimOutcome.AUTH_REJECTED,
            -> result
            else -> LiteDailyVipClaimOutcome.PROVIDER_REJECTED
        }
        else -> LiteDailyVipClaimOutcome.PROVIDER_REJECTED
    }
}

private fun parseClaimBody(body: String): LiteDailyVipClaimOutcome = runCatching {
    JsonReader(StringReader(body)).use { reader ->
        reader.strictness = Strictness.STRICT
        reader.beginObject()
        var status: Int? = null
        var errorCode: Int? = null
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "status" -> {
                    check(status == null)
                    status = reader.readClaimInt()
                }
                "error_code" -> {
                    check(errorCode == null)
                    errorCode = reader.readClaimInt()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        check(reader.peek() == JsonToken.END_DOCUMENT)
        when {
            errorCode == 131001 -> LiteDailyVipClaimOutcome.ALREADY_CLAIMED
            errorCode == 20028 || errorCode == 34139 -> LiteDailyVipClaimOutcome.RESTRICTED
            errorCode == 20017 -> LiteDailyVipClaimOutcome.AUTH_REJECTED
            status == 1 && (errorCode == null || errorCode == 0) -> LiteDailyVipClaimOutcome.CLAIMED
            status == 1 -> LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE
            status == 0 || (errorCode != null && errorCode != 0) -> LiteDailyVipClaimOutcome.PROVIDER_REJECTED
            else -> LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE
        }
    }
}.getOrDefault(LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE)

private fun JsonReader.readClaimInt(): Int {
    val type = peek()
    check(type == JsonToken.NUMBER || type == JsonToken.STRING)
    return nextString().toInt()
}
