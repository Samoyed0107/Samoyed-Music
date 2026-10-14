package com.wenking.samoyedmusic.data.remote.kugou

import java.math.BigInteger
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val DETAIL_ENDPOINT = "https://pubsongs.kugou.com/v1/get_list_info/"
private const val SEARCH_ID_PREFIX = "lite-public-search-specialid:"
private const val SOURCE_DEFAULT_SIGNING_KEY = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"

/** Search4's accepted ID is kept intact; neither srid nor gid can become specialid. */
internal data class LitePlaylistDetailTarget(val specialId: Int, val globalCollectionId: String? = null) {
    init {
        require(specialId > 0) { "Invalid Lite Playlist specialid" }
        require(globalCollectionId == null || globalCollectionId.matches(Regex("collection_[0-9]+_[0-9]+_[0-9]+_[0-9]+"))) {
            "Unsupported Lite Playlist global_collection_id"
        }
    }
    val searchId: String get() = SEARCH_ID_PREFIX + specialId

    companion object {
        fun fromSearchId(id: String): LitePlaylistDetailTarget? {
            if (!id.startsWith(SEARCH_ID_PREFIX)) return null
            val value = id.removePrefix(SEARCH_ID_PREFIX)
            if (!value.matches(Regex("[1-9][0-9]*"))) return null
            return value.toIntOrNull()?.takeIf { it > 0 }?.let { LitePlaylistDetailTarget(it) }
        }
    }
}

/**
 * External runtime boundary, not a credential store. Callers must supply current owned context,
 * initialized application UA semantics and the current signing configuration. No random MID,
 * borrowed identity, cookie, Standard context or historical R6 header is a production default.
 */
internal class LitePlaylistDetailContext(
    val mid: String,
    val uuid: String,
    val dfid: String,
    val userAgent: String,
    val internalTestingUser: Boolean,
    private val signingKey: String = SOURCE_DEFAULT_SIGNING_KEY,
) {
    init {
        require(listOf(mid, uuid, dfid, signingKey).all { it.isNotBlank() && it.none(Char::isISOControl) }) {
            "Invalid Lite Playlist runtime context"
        }
        require(userAgent.endsWith("-PlaylistInfoNewProtocol") || userAgent.contains("-PlaylistInfoNewProtocol-")) {
            "Missing Lite Playlist application User-Agent"
        }
        require(userAgent.all { it.code in 32..126 }) { "Invalid Lite Playlist application User-Agent" }
    }

    fun sign(parameters: Map<String, String>, body: String): String {
        require("signature" !in parameters)
        val canonical = parameters.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        return md5Hex(signingKey + canonical + body + signingKey)
    }

    override fun toString(): String = "LitePlaylistDetailContext(REDACTED)"

    companion object {
        /** Accepted empty-legacy-cache, privacy-allowed first-install branch only. */
        fun fromOwnedFirstInstall(
            ownedAndroidId: String?,
            privacyAllowed: Boolean,
            emptyLegacyState: Boolean,
            applicationUserAgent: String,
            internalTestingUser: Boolean,
            newUuidEnabled: Boolean = true,
            signingKey: String = SOURCE_DEFAULT_SIGNING_KEY,
        ): LitePlaylistDetailContext? {
            if (!privacyAllowed || !emptyLegacyState || ownedAndroidId == null ||
                !ownedAndroidId.matches(Regex("[0-9a-fA-F]{16}")) ||
                ownedAndroidId.equals("9774d56d682e549c", ignoreCase = true)
            ) return null
            val transformed = md5Hex(ownedAndroidId)
            return runCatching {
                LitePlaylistDetailContext(
                    BigInteger(1, md5Bytes(transformed)).toString(10),
                    if (newUuidEnabled) "-" else transformed,
                    "-", applicationUserAgent, internalTestingUser, signingKey,
                )
            }.getOrNull()
        }
    }
}

internal class KugouLitePlaylistDetailRequestFactory(
    private val endpoint: HttpUrl = DETAIL_ENDPOINT.toHttpUrl(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    init {
        // The only endpoint substitution supported is a literal IPv4 loopback test boundary.
        require(endpoint == DETAIL_ENDPOINT.toHttpUrl() ||
            (endpoint.scheme == "http" && endpoint.host == "127.0.0.1" &&
                endpoint.encodedPath == "/v1/get_list_info/")) { "Unsupported Lite Playlist Detail endpoint" }
        require(endpoint.username.isEmpty() && endpoint.password.isEmpty() && endpoint.query == null && endpoint.fragment == null)
    }

    fun create(target: LitePlaylistDetailTarget, context: LitePlaylistDetailContext): Request {
        val clientTime = clockSeconds().also { require(it > 0) }.toString()
        // All variable JSON values are admitted ASCII IDs; this is the original JSONObject order.
        val gid = target.globalCollectionId?.let { ",\"global_collection_id\":\"$it\"" }.orEmpty()
        val body = "{\"data\":[{\"userid\":0,\"specialid\":${target.specialId}$gid}]}"
        val params = linkedMapOf(
            "appid" to "1000", "clientver" to "5290", "clienttime" to clientTime,
            "mid" to context.mid, "dfid" to context.dfid, "uuid" to context.uuid,
        )
        params["signature"] = context.sign(params, body)
        val url = endpoint.newBuilder().apply {
            // R5 Android HashMap order, independent of the sorted signing order.
            listOf("dfid", "signature", "appid", "mid", "clientver", "clienttime", "uuid").forEach {
                addQueryParameter(it, params.getValue(it))
            }
        }.build()
        return Request.Builder().url(url)
            .post(body.toRequestBody("application/json;charset=utf-8".toMediaType()))
            .header("Accept-Encoding", "gzip, deflate")
            .header("User-Agent", context.userAgent)
            .header("KG-RFB", if (context.internalTestingUser) "1" else "0")
            .build()
    }
}
