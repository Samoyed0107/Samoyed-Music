package com.wenking.samoyedmusic.data.remote.kugou

import android.content.Context
import com.wenking.samoyedmusic.core.lite.Lite529MidDeriver
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal object KugouLiteSearchSuggestionV3Wire {
    const val APP_ID = "3116"
    const val CLIENT_VERSION = "11590"
    const val UUID = "-"
    const val BODY = "{}"
    const val ENDPOINT = "https://gateway.kugou.com/searchtip/v3/getSearchTip"
}

internal data class KugouLiteSearchSuggestionIdentity(
    val mid: String,
    val dfid: String,
    val uuid: String = KugouLiteSearchSuggestionV3Wire.UUID,
) {
    init {
        require(mid.isNotEmpty() && mid.all(Char::isDigit)) {
            "Lite Suggestions requires a decimal MID."
        }
        require(dfid.isNotBlank() && dfid.length <= 256 && dfid.none(Char::isISOControl)) {
            "Lite Suggestions DFID must be a bounded nonblank value or '-'."
        }
        require(uuid == KugouLiteSearchSuggestionV3Wire.UUID) {
            "Lite Suggestions must use the accepted anonymous uuid=- contract."
        }
    }
}

internal fun ownedLiteSearchSuggestionIdentity(
    mid: String?,
    midProvenance: String?,
    dfid: String?,
): KugouLiteSearchSuggestionIdentity? {
    // The on-wire fields include uuid='-' and permit dfid='-'. There is no
    // evidence that this local provenance tag must reject a public read before
    // Provider can evaluate it. Provider may still refuse an anonymous request.
    // Use a stored MID/DFID only when they are owned and source-verified; otherwise
    // use the source-derived privacy-denied Lite MID with anonymous dfid='-'.
    val verifiedMid = mid?.takeIf {
        midProvenance == "SOURCE_VERIFIED_SAMOYED" &&
            it.isNotEmpty() && it.all(Char::isDigit)
    }
    val ownedMid = verifiedMid ?: Lite529MidDeriver.privacyDenied()
    val ownedDfid = (if (verifiedMid != null) dfid else null)
        ?.takeIf { it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl) }
        ?: "-"
    return runCatching {
        KugouLiteSearchSuggestionIdentity(mid = ownedMid, dfid = ownedDfid)
    }.getOrNull()
}

/**
 * Read-only bridge to the existing Samoyed-owned Lite registration identity.
 * It never creates, resets, registers, or borrows identity from the original application.
 */
internal class KugouLiteSearchSuggestionOwnedRuntime(context: Context) {
    private val applicationContext = context.applicationContext

    fun currentIdentity(): KugouLiteSearchSuggestionIdentity? = runCatching {
        val prefs = applicationContext.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)
        ownedLiteSearchSuggestionIdentity(
            mid = prefs.getString("mid", null),
            midProvenance = prefs.getString("mid_provenance", null),
            dfid = prefs.getString("dfid", null),
        )
    }.getOrNull()
}

internal class KugouLiteSearchSuggestionV3RequestFactory(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val signer: (Map<String, String>, String) -> String = { parameters, body ->
        KugouSigningProfile.LITE_ANDROID.sign(parameters, body)
    },
) {
    fun create(query: String, identity: KugouLiteSearchSuggestionIdentity): Request {
        val normalizedKeyword = query.replace('\u2006', ' ')
        require(normalizedKeyword.isNotBlank()) { "Lite Search suggestion query must be nonblank." }

        val clientTime = clockSeconds().also {
            require(it >= 0L) { "Lite Search suggestion clienttime must be non-negative." }
        }.toString()
        val body = KugouLiteSearchSuggestionV3Wire.BODY
        val unsigned = linkedMapOf(
            "keyword" to normalizedKeyword,
            "appid" to KugouLiteSearchSuggestionV3Wire.APP_ID,
            "clientver" to KugouLiteSearchSuggestionV3Wire.CLIENT_VERSION,
            "clienttime" to clientTime,
            "mid" to identity.mid,
            "uuid" to identity.uuid,
            "dfid" to identity.dfid,
        )
        val signature = signer(unsigned.toMap(), body)
        require(signature.matches(Regex("[a-f0-9]{32}"))) { "Malformed Lite Search suggestion signature." }

        val parameters = LinkedHashMap(unsigned)
        parameters["signature"] = signature
        val url = KugouLiteSearchSuggestionV3Wire.ENDPOINT.toHttpUrl()
            .newBuilder()
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        return Request.Builder()
            .url(url)
            .post(body.toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType()))
            .build()
    }
}
