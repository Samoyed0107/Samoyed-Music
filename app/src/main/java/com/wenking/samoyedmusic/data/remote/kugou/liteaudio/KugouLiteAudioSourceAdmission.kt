package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * There is deliberately no Success/Playable case in R1.
 *
 * The only real /v5/url response observed for the accepted profile was status=0, errcode=20028
 * with zero source candidates. A successful source DTO cannot be admitted until a later task
 * independently proves a nonempty valid Provider source response.
 */
internal sealed interface KugouLiteAudioSourceOutcome {
    data object Unavailable : KugouLiteAudioSourceOutcome
    data object VerificationRequired : KugouLiteAudioSourceOutcome
    data object Unauthorized : KugouLiteAudioSourceOutcome
    data object SourceMissing : KugouLiteAudioSourceOutcome
}

internal object KugouLiteAudioSourceAdmission {
    fun admit(httpStatus: Int, body: String): KugouLiteAudioSourceOutcome {
        if (httpStatus == 401 || httpStatus == 403) {
            return KugouLiteAudioSourceOutcome.Unauthorized
        }
        if (httpStatus !in 200..299) {
            return KugouLiteAudioSourceOutcome.Unavailable
        }

        val envelope = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
            ?: return KugouLiteAudioSourceOutcome.Unavailable
        val status = envelope.strictInt("status")
            ?: return KugouLiteAudioSourceOutcome.Unavailable
        val errcode = envelope.strictInt("errcode") ?: envelope.strictInt("error_code")

        if (status == 0 && errcode == 20028) {
            return KugouLiteAudioSourceOutcome.VerificationRequired
        }
        if (status == 1 && (errcode == null || errcode == 0)) {
            // Fail closed: R1 has no independently proven successful-source response schema.
            return KugouLiteAudioSourceOutcome.SourceMissing
        }
        return KugouLiteAudioSourceOutcome.Unavailable
    }
}

private fun JsonObject.strictInt(name: String): Int? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
    val token = element.toString()
    if (!token.matches(Regex("-?[0-9]+"))) return null
    return token.toIntOrNull()
}
