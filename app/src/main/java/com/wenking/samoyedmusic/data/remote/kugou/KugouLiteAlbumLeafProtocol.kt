package com.wenking.samoyedmusic.data.remote.kugou

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Qualified Lite identity; never infer an Album identity from a Standard id or a title match.
 * Construction does not imply entitlement to access the Detail or Song List endpoints.
 */
internal class LiteAlbumId private constructor(val value: Long) {
    companion object {
        fun of(value: Long): LiteAlbumId {
            require(value > 0L) { "Lite album id must be positive." }
            return LiteAlbumId(value)
        }
    }
    override fun equals(other: Any?): Boolean = other is LiteAlbumId && value == other.value
    override fun hashCode(): Int = value.hashCode()
    override fun toString(): String = "LiteAlbumId($value)"
}

/**
 * Context must be independently qualified for this endpoint family.
 *
 * Accepted live Album evidence uses the source-defined anonymous shape:
 * fresh source-compatible decimal MID + dfid=- + uuid=-. A non-placeholder DFID
 * remains accepted only for bounded/offline parity seams; production Album reads
 * must not manufacture or borrow a registered device identity.
 */
internal data class LiteAlbumQualifiedContext(
    val mid: String,
    val dfid: String,
    val uuid: String = "-",
) {
    init {
        require(mid.isNotBlank() && mid != "-" && mid != "undefined" && mid.none(Char::isWhitespace)) {
            "An eligible, non-placeholder Lite MID is required."
        }
        val acceptedAnonymous = dfid == "-" && mid.matches(Regex("[0-9]+"))
        val acceptedExplicit = dfid.isNotBlank() && dfid != "-" && dfid != "undefined" && dfid.none(Char::isWhitespace)
        require(acceptedAnonymous || acceptedExplicit) {
            "Lite Album context must use the accepted anonymous fallback or an explicit qualified DFID."
        }
        require(uuid == "-") { "Anonymous Album contract requires uuid=-." }
    }
}

internal fun newKugouLiteAlbumAnonymousContext(guidSeed: String): LiteAlbumQualifiedContext =
    LiteAlbumQualifiedContext(
        mid = kugouLiteAlbumSearchMidFromGuid(guidSeed),
        dfid = "-",
        uuid = "-",
    )

internal enum class LiteAlbumEndpoint { DETAIL, SONG_LIST }

internal object LiteAlbumLeafWire {
    const val APP_ID = "3116"
    const val CLIENT_VERSION = "11440"
    const val ROUTER = "openapi.kugou.com"
    const val USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
    const val FIELDS = "album_id,album_name,publish_date,sizable_cover,intro,language,is_publish,heat,type,quality,authors,exclusive,author_name,trans_param"
    const val DEFAULT_PAGE = 1
    const val DEFAULT_PAGE_SIZE = 30
    const val MAX_LOCAL_PAGE_SIZE = 100 // Local safety policy, NOT a proved Provider limit.
}

/** Factory can build offline requests; its output must not be dispatched until a later gate. */
internal class KugouLiteAlbumLeafRequestFactory(
    private val context: LiteAlbumQualifiedContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val signer: (Map<String, String>, String) -> String = { params, body ->
        KugouSigningProfile.LITE_ANDROID.sign(params, body)
    },
) {
    fun detail(id: LiteAlbumId): Request = build(
        LiteAlbumEndpoint.DETAIL,
        "{\"data\":[{\"album_id\":${id.value}}],\"is_buy\":0,\"fields\":\"${LiteAlbumLeafWire.FIELDS}\"}",
    )

    fun songs(
        id: LiteAlbumId,
        page: Int = LiteAlbumLeafWire.DEFAULT_PAGE,
        pageSize: Int = LiteAlbumLeafWire.DEFAULT_PAGE_SIZE,
    ): Request {
        require(page > 0) { "Page must be a positive integer." }
        require(pageSize in 1..LiteAlbumLeafWire.MAX_LOCAL_PAGE_SIZE) {
            "Page size outside local safe range."
        }
        return build(
            LiteAlbumEndpoint.SONG_LIST,
            "{\"album_id\":${id.value},\"is_buy\":\"\",\"page\":$page,\"pagesize\":$pageSize}",
        )
    }

    private fun build(endpoint: LiteAlbumEndpoint, body: String): Request {
        val time = clockSeconds().toString()
        require(time.matches(Regex("[0-9]{10}"))) { "Expected 10-digit Unix seconds." }
        val params = linkedMapOf(
            "dfid" to context.dfid,
            "mid" to context.mid,
            "uuid" to context.uuid,
            "appid" to LiteAlbumLeafWire.APP_ID,
            "clientver" to LiteAlbumLeafWire.CLIENT_VERSION,
            "clienttime" to time,
        )
        val signature = signer(params.toMap(), body)
        require(signature.matches(Regex("[a-f0-9]{32}"))) { "Malformed Lite signature." }
        params["signature"] = signature
        val path = when (endpoint) {
            LiteAlbumEndpoint.DETAIL -> "/kmr/v2/albums"
            LiteAlbumEndpoint.SONG_LIST -> "/v1/album_audio/lite"
        }
        val url = ("https://gateway.kugou.com" + path).toHttpUrl()
            .newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/plain, */*")
            .header("Content-Type", "application/json")
            .header("User-Agent", LiteAlbumLeafWire.USER_AGENT)
            .header("x-router", LiteAlbumLeafWire.ROUTER)
            .header("kg-tid", "255")
            .header("dfid", context.dfid)
            .header("clienttime", time)
            .header("mid", context.mid)
            .header("kg-rc", "1")
            .header("kg-thash", "5d816a0")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .build()
    }
}

/** Not wired to application runtime: deliberate live Provider execution gate. */
internal fun interface LiteAlbumTransport {
    @Throws(IOException::class)
    fun execute(request: Request): LiteAlbumTransportResponse
}
internal data class LiteAlbumTransportResponse(val statusCode: Int, val body: String?)

internal sealed interface LiteAlbumReadState {
    data object NotFetched : LiteAlbumReadState
    data class ValidationUnavailable(val reason: String) : LiteAlbumReadState
    data class TransportFailure(val reason: String) : LiteAlbumReadState
    data class ProviderRejected(val httpCode: Int) : LiteAlbumReadState
    data object ResponseSchemaUnknown : LiteAlbumReadState
}

/** Contracts only: no invented Lite Album metadata or Song membership. */
internal interface LiteAlbumVerifiedMetadata {
    val albumId: LiteAlbumId
}
internal interface LiteAlbumVerifiedSongPage {
    val albumId: LiteAlbumId
    val page: Int
    val pageSize: Int
    val verifiedNativeOrderedMemberIds: List<String>
}

/**
 * An explicit gate must be opened only after independently accepted legitimate context,
 * Provider permission and real response-schema proofs. There is no success parser yet.
 */
internal class KugouLiteAlbumLeafReader(
    private val transport: LiteAlbumTransport,
    private val liveDispatchAuthorized: () -> Boolean = { false },
) {
    fun execute(request: Request): LiteAlbumReadState {
        if (!liveDispatchAuthorized()) return LiteAlbumReadState.ValidationUnavailable(
            "Album Detail / Song List Provider dispatch is not accepted.",
        )
        return try {
            val response = transport.execute(request)
            if (response.statusCode !in 200..299) {
                LiteAlbumReadState.ProviderRejected(response.statusCode)
            } else {
                // HTTP success cannot prove business success or a schema; never expose content.
                LiteAlbumReadState.ResponseSchemaUnknown
            }
        } catch (e: IOException) {
            LiteAlbumReadState.TransportFailure(e.javaClass.simpleName)
        }
    }
}
