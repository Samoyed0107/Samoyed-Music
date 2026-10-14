package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

private const val MEMBERSHIP_ENDPOINT = "https://gateway.kugou.com/pubsongs/v2/get_other_list_file_nofilt"
private const val MEMBERSHIP_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
internal const val LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE = 100

/** The original SpecialSongListUnionProtocol's independent device/header contract.
 * Never substitute a Standard, Audio, or MV profile, or a made-up machine code.
 */
internal data class LitePlaylistMembershipWireContext(
    val mid: String,
    val dfid: String,
    val machineIdCode: String,
    val signingKey: String = MEMBERSHIP_SALT,
) {
    init {
        require(listOf(mid, dfid, machineIdCode, signingKey).all { it.isNotBlank() && it.none(Char::isISOControl) })
    }
}

/** Accepted R5 M1/M2 physical Android QueryMap + HeaderMap order and signatures. */
internal class KugouLitePlaylistMembershipRequestFactory(
    private val endpoint: HttpUrl = MEMBERSHIP_ENDPOINT.toHttpUrl(),
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    init {
        require(endpoint == MEMBERSHIP_ENDPOINT.toHttpUrl() ||
            (endpoint.scheme == "http" && endpoint.host == "127.0.0.1" &&
                endpoint.encodedPath == "/pubsongs/v2/get_other_list_file_nofilt"))
        require(endpoint.query == null && endpoint.fragment == null &&
            endpoint.username.isEmpty() && endpoint.password.isEmpty())
    }

    /** R13-proven anonymous public Search4 profile; never infer a device identity. */
    fun createAnonymous(target: LitePlaylistDetailTarget, beginIndex: Int): Request {
        require(beginIndex in 0..10_000 && beginIndex % LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE == 0)
        val canonical = linkedMapOf(
            "appid" to "3116", "clientver" to "5290", "specialid" to target.specialId.toString(),
            "need_sort" to "1", "module" to "CloudMusic", "pagesize" to "100",
            "need_rd" to "0", "userid" to "0", "mode" to "1", "type" to "0",
            "area_code" to "1", "begin_idx" to beginIndex.toString(),
        )
        val signedText = canonical.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        val signature = md5Hex(MEMBERSHIP_SALT + signedText + MEMBERSHIP_SALT)
        val params = canonical + ("signature" to signature)
        val url = endpoint.newBuilder().apply {
            listOf(
                "specialid", "need_sort", "module", "signature", "clientver",
                "pagesize", "need_rd", "userid", "mode", "type",
                "area_code", "begin_idx", "appid",
            ).forEach { addQueryParameter(it, params.getValue(it)) }
        }.build()
        return Request.Builder().get().url(url).build()
    }

    fun create(
        target: LitePlaylistDetailTarget,
        beginIndex: Int,
        context: LitePlaylistMembershipWireContext,
    ): Request {
        require(beginIndex in 0..10_000 && beginIndex % LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE == 0)
        val timeMs = clockMillis().also { require(it > 0) }
        val canonical = linkedMapOf(
            "appid" to "1000", "clientver" to "5290", "specialid" to target.specialId.toString(),
            "need_sort" to "1", "module" to "CloudMusic", "pagesize" to "100",
            "need_rd" to "0", "userid" to "0", "mode" to "1", "type" to "0",
            "area_code" to "1", "begin_idx" to beginIndex.toString(),
        )
        val text = canonical.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        val signature = md5Hex(context.signingKey + text + context.signingKey)
        val params = canonical + ("signature" to signature)
        val url = endpoint.newBuilder().apply {
            // Android ART's original Hashtable iteration order; not sorted signature order.
            listOf(
                "specialid", "need_sort", "module", "signature", "clientver",
                "pagesize", "need_rd", "userid", "mode", "type",
                "area_code", "begin_idx", "appid",
            ).forEach { addQueryParameter(it, params.getValue(it)) }
        }.build()
        return Request.Builder().get().url(url)
            .header("dfid", context.dfid)
            .header("KG-DEVID", context.machineIdCode)
            .header("mid", context.mid)
            .header("clienttime", (timeMs / 1000L).toString())
            .header("KG-CLIENTTIMEMS", timeMs.toString())
            .build()
    }
}
