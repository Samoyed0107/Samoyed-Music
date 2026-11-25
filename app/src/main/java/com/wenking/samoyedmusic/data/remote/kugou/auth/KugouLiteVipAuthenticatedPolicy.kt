package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.data.remote.kugou.audioIdentityBody
import com.wenking.samoyedmusic.data.remote.kugou.toKugouQuality
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.nio.charset.StandardCharsets
import java.math.BigInteger
import java.time.LocalDate
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

internal val LITE_VIP_ENTITLEMENT_PURPOSE = AuthenticatedRequestPurpose("lite-vip-entitlement")
internal val LITE_VIP_PRIVILEGE_PURPOSE = AuthenticatedRequestPurpose("lite-vip-privilege")
internal val LITE_VIP_IDENTITY_PURPOSE = AuthenticatedRequestPurpose("lite-vip-identity")
internal val LITE_VIP_CHARGED_SOURCE_PURPOSE = AuthenticatedRequestPurpose("lite-vip-charged-source")
internal val LITE_DOWNLOAD_PRIVILEGE_PURPOSE = AuthenticatedRequestPurpose("lite-download-privilege")
internal val LITE_DOWNLOAD_SOURCE_PURPOSE = AuthenticatedRequestPurpose("lite-download-source")
internal val LITE_VIP_SHORT_USER_VERIFY_PURPOSE = AuthenticatedRequestPurpose("lite-vip-short-user-verify")
internal val LITE_VIP_SHORT_SONG_AUTH_PURPOSE = AuthenticatedRequestPurpose("lite-vip-short-song-auth")
internal val LITE_VIP_SHORT_IDENTITY_PURPOSE = AuthenticatedRequestPurpose("lite-vip-short-identity")

internal const val LITE_VIP_ENTITLEMENT_ENDPOINT = "/v1/get_union_vip"
internal const val LITE_VIP_PRIVILEGE_ENDPOINT = "/v2/get_res_privilege/lite"
internal const val LITE_VIP_IDENTITY_ENDPOINT = "/kmr/v2/audio"
internal const val LITE_VIP_CHARGED_SOURCE_ENDPOINT = "/v5/url"
internal const val LITE_VIP_SHORT_USER_VERIFY_ENDPOINT = "/v1/user_verify"
internal const val LITE_VIP_SHORT_SONG_AUTH_ENDPOINT = "/v1/authorization"
internal const val LITE_VIP_SHORT_IDENTITY_ENDPOINT = "/openapi/kmr/v2/audio"

private const val LITE_VIP_APP_ID = "3116"
private const val LITE_VIP_CLIENT_VERSION = "11430"
private const val LITE_DAILY_VIP_CLIENT_VERSION = "11440"
private const val LITE_VIP_PRIVILEGE_CLIENT_VERSION = "11440"
private const val LITE_VIP_SHORT_SONG_AUTH_CLIENT_VERSION = "11561"
private const val LITE_VIP_SHORT_IDENTITY_CLIENT_VERSION = "11590"
private const val LITE_VIP_SHORT_MODULE_ID = "51"
private const val LITE_VIP_SHORT_AUTH_ROUTER = "trackercdngz.kugou.com"
private const val LITE_VIP_PRIVILEGE_ROUTER = "media.store.kugou.com"
private const val LITE_VIP_SOURCE_VERSION = "11430"
private const val LITE_VIP_PID = "411"
// Concept UrlRequestor reads the same global charged-source config keys used by the accepted
// Lite v5 profile. The accepted resolved values are pidversion=3001 and this key salt; do not
// substitute Standard endpoint policy or a caller-provided value.
private const val LITE_VIP_PID_VERSION = "3001"
private const val LITE_VIP_KEY_SALT = "185672dd44712f60bb1736df5a377e82"
private const val LITE_VIP_ROUTER = "trackercdn.kugou.com"
private const val LITE_VIP_USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
private const val LITE_VIP_KG_RF = "B9EDA08A64250DEFFBCADDEE00F8F25F"
private const val LITE_VIP_KG_THASH = "5d816a0"
private const val LITE_VIP_ENTITLEMENT_PRODUCTS = "dvip,qvip,wvip,evip"
private const val LITE_VIP_SPECIAL_PAGE_TICKET_ID = "810079944"
private val FILE_HASH = Regex("[0-9a-fA-F]{32}")
private val POSITIVE_ID = Regex("[1-9][0-9]*")

internal fun liteVipEntitlementRequest(): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.LITE,
    purpose = LITE_VIP_ENTITLEMENT_PURPOSE,
    endpoint = LITE_VIP_ENTITLEMENT_ENDPOINT,
    method = "GET",
)

internal fun liteVipPrivilegeRequest(
    fileHash: String,
    albumId: String?,
    vipType: Int,
): AuthenticatedRequest {
    val hash = fileHash.trim().lowercase().also { require(FILE_HASH.matches(it)) }
    val normalizedAlbumId = albumId?.also { require(POSITIVE_ID.matches(it)) }
    require(vipType >= 0)
    val resource = JsonObject().apply {
        addProperty("type", "audio")
        addProperty("page_id", 0)
        addProperty("hash", hash)
        addProperty("album_id", normalizedAlbumId?.toLong() ?: 0L)
    }
    val body = JsonObject().apply {
        addProperty("behavior", "play")
        addProperty("relate", 1)
        add("qualities", JsonArray().apply {
            add("128")
            add("320")
            add("flac")
            add("high")
            add("viper_atmos")
            add("viper_tape")
            add("viper_clear")
            add("super")
            add("multitrack")
        })
        addProperty("area_code", 1)
        addProperty("need_hash_offset", 1)
        addProperty("support_verify", 1)
        add("resource", JsonArray().apply { add(resource) })
    }.toString()
    return AuthenticatedRequest(
        backend = KugouBackend.LITE,
        purpose = LITE_VIP_PRIVILEGE_PURPOSE,
        endpoint = LITE_VIP_PRIVILEGE_ENDPOINT,
        method = "POST",
        query = mapOf("vip_type" to vipType.toString()),
        body = body,
    )
}


/**
 * Provider-native Lite Download privilege request. This deliberately does not inherit the
 * Playback-only all-quality/relate/hash-offset/verify profile.
 */
internal fun liteDownloadPrivilegeRequest(
    fileHash: String,
    albumId: String?,
    quality: AudioQuality,
): AuthenticatedRequest {
    val hash = fileHash.trim().lowercase().also { require(FILE_HASH.matches(it)) }
    val normalizedAlbumId = albumId?.also { require(POSITIVE_ID.matches(it)) }
    val providerQuality = requireNotNull(quality.toKugouQuality()) {
        "Lite Download privilege requires a provider-requestable quality."
    }
    val resource = JsonObject().apply {
        addProperty("type", "audio")
        addProperty("page_id", 0)
        addProperty("hash", hash)
        normalizedAlbumId?.let { addProperty("album_id", it.toLong()) }
    }
    val body = JsonObject().apply {
        addProperty("behavior", "download")
        addProperty("relate", 0)
        add("qualities", JsonArray().apply { add(providerQuality) })
        addProperty("area_code", 1)
        add("resource", JsonArray().apply { add(resource) })
    }.toString()
    return AuthenticatedRequest(
        backend = KugouBackend.LITE,
        purpose = LITE_DOWNLOAD_PRIVILEGE_PURPOSE,
        endpoint = LITE_VIP_PRIVILEGE_ENDPOINT,
        method = "POST",
        body = body,
    )
}

internal fun liteVipIdentityRequest(mixSongId: String): AuthenticatedRequest {
    require(POSITIVE_ID.matches(mixSongId))
    return AuthenticatedRequest(
        backend = KugouBackend.LITE,
        purpose = LITE_VIP_IDENTITY_PURPOSE,
        endpoint = LITE_VIP_IDENTITY_ENDPOINT,
        method = "POST",
        body = audioIdentityBody(mixSongId),
    )
}

internal fun liteVipShortIdentityRequest(mixSongId: String): AuthenticatedRequest {
    require(POSITIVE_ID.matches(mixSongId))
    val body = JsonObject().apply {
        addProperty("fields", "base")
        add("data", JsonArray().apply {
            add(JsonObject().apply {
                addProperty("entity_id", BigInteger(mixSongId))
            })
        })
    }.toString()
    return AuthenticatedRequest(
        backend = KugouBackend.LITE,
        purpose = LITE_VIP_SHORT_IDENTITY_PURPOSE,
        endpoint = LITE_VIP_SHORT_IDENTITY_ENDPOINT,
        method = "POST",
        body = body,
    )
}

internal fun liteVipShortUserVerifyRequest(): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.LITE,
    purpose = LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
    endpoint = LITE_VIP_SHORT_USER_VERIFY_ENDPOINT,
    method = "GET",
)

internal fun liteVipShortSongAuthRequest(
    albumAudioId: String,
    fileHash: String,
    userAuthorization: String,
): AuthenticatedRequest {
    val normalizedAlbumAudioId = albumAudioId.trim().also { require(POSITIVE_ID.matches(it)) }
    val hash = fileHash.trim().lowercase().also { require(FILE_HASH.matches(it)) }
    val authorization = userAuthorization.trim().also {
        require(it.isNotEmpty() && it.none { char -> char == '\r' || char == '\n' || char.isISOControl() })
    }
    return AuthenticatedRequest(
        backend = KugouBackend.LITE,
        purpose = LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
        endpoint = LITE_VIP_SHORT_SONG_AUTH_ENDPOINT,
        method = "GET",
        query = linkedMapOf(
            "album_audio_id" to normalizedAlbumAudioId,
            "hash" to hash,
            "authorization" to authorization,
        ),
    )
}

internal sealed interface LiteVipContentGrantWire {
    val openTime: String

    data class Auth(
        val auth: String,
        val moduleId: Int,
        override val openTime: String,
    ) : LiteVipContentGrantWire {
        init {
            require(auth.isNotBlank())
            require(moduleId != Int.MIN_VALUE)
            require(openTime.isNotBlank())
        }
    }

    data class Ticket(
        val ticket: String,
        override val openTime: String,
    ) : LiteVipContentGrantWire {
        init {
            require(ticket.isNotBlank())
            require(openTime.isNotBlank())
        }
    }
}

internal data class LiteVipChargedSourceLogical(
    val albumAudioId: String,
    val albumId: String?,
    val fileHash: String,
    val quality: AudioQuality,
    val vipType: Int,
    val ptype: Int = 0,
    val module: String = "",
    val grant: LiteVipContentGrantWire? = null,
    val pageId: String? = null,
    val parentPageIds: String? = null,
    val needOgg: Boolean = true,
) {
    init {
        require(POSITIVE_ID.matches(albumAudioId))
        albumId?.let { require(POSITIVE_ID.matches(it)) }
        require(FILE_HASH.matches(fileHash))
        require(quality.isProviderRequestable)
        require(vipType >= 0)
        require(ptype >= 0)
        require(module.none(Char::isISOControl))
        require((pageId == null) == (parentPageIds == null))
        pageId?.let { require(it.matches(Regex("[1-9][0-9]*"))) }
        parentPageIds?.let { require(it.matches(Regex("[0-9]+(?:,[0-9]+)*"))) }
        // Concept musicfees.a injects a separate implicit ticket for this page id. Stage A does
        // not own that page-ticket authority, so callers must not silently enter that branch.
        require(pageId != LITE_VIP_SPECIAL_PAGE_TICKET_ID)
    }
}

internal fun liteVipChargedSourceRequest(
    logical: LiteVipChargedSourceLogical,
): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.LITE,
    purpose = LITE_VIP_CHARGED_SOURCE_PURPOSE,
    endpoint = LITE_VIP_CHARGED_SOURCE_ENDPOINT,
    method = "GET",
    query = linkedMapOf<String, String>().apply {
        put("album_audio_id", logical.albumAudioId)
        logical.albumId?.let { put("album_id", it) }
        put("hash", logical.fileHash.lowercase())
        put("quality", requireNotNull(logical.quality.toKugouQuality()))
        put("vip_type", logical.vipType.toString())
        put("ptype", logical.ptype.toString())
        put("module", logical.module)
        if (logical.needOgg) put("need_ogg", "1")
        logical.pageId?.let { put("page_id", it) }
        logical.parentPageIds?.let { put("ppage_id", it) }
        when (val grant = logical.grant) {
            is LiteVipContentGrantWire.Auth -> {
                put("grant_kind", "auth")
                put("grant_auth", grant.auth)
                put("grant_module_id", grant.moduleId.toString())
                put("grant_open_time", grant.openTime)
            }
            is LiteVipContentGrantWire.Ticket -> {
                put("grant_kind", "ticket")
                put("grant_ticket", grant.ticket)
                put("grant_open_time", grant.openTime)
            }
            null -> put("grant_kind", "none")
        }
    },
)


internal data class LiteDownloadSourceLogical(
    val albumAudioId: String,
    val albumId: String?,
    val fileHash: String,
    val quality: AudioQuality,
    val vipType: Int,
    val ptype: Int? = null,
    val grant: LiteVipContentGrantWire? = null,
) {
    init {
        require(POSITIVE_ID.matches(albumAudioId))
        albumId?.let { require(POSITIVE_ID.matches(it)) }
        require(FILE_HASH.matches(fileHash))
        require(quality.isProviderRequestable)
        require(vipType >= 0)
        ptype?.let { require(it >= 0) }
    }
}

/**
 * Exact Download source logical request. Playback-only need_ogg/module/page fields and
 * IsFreePart are intentionally absent; ptype/grant are carried only when current Provider
 * evidence exists.
 */
internal fun liteDownloadSourceRequest(
    logical: LiteDownloadSourceLogical,
): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.LITE,
    purpose = LITE_DOWNLOAD_SOURCE_PURPOSE,
    endpoint = LITE_VIP_CHARGED_SOURCE_ENDPOINT,
    method = "GET",
    query = linkedMapOf<String, String>().apply {
        put("album_audio_id", logical.albumAudioId)
        logical.albumId?.let { put("album_id", it) }
        put("hash", logical.fileHash.lowercase())
        put("quality", requireNotNull(logical.quality.toKugouQuality()))
        put("vip_type", logical.vipType.toString())
        logical.ptype?.let { put("ptype", it.toString()) }
        when (val grant = logical.grant) {
            is LiteVipContentGrantWire.Auth -> {
                put("grant_kind", "auth")
                put("grant_auth", grant.auth)
                put("grant_module_id", grant.moduleId.toString())
                put("grant_open_time", grant.openTime)
            }
            is LiteVipContentGrantWire.Ticket -> {
                put("grant_kind", "ticket")
                put("grant_ticket", grant.ticket)
                put("grant_open_time", grant.openTime)
            }
            null -> put("grant_kind", "none")
        }
    },
)

/**
 * Closed Concept 5.2.9 authenticated wire owner for Stage A. Logical callers may supply only
 * resource semantics; userid/token/MID/DFID, source key and final signatures are injected here.
 */
internal class KugouLiteVipWireFactory(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): Request {
        require(request.backend == KugouBackend.LITE)
        require(credential.protocolProfile == LITE_CREDENTIAL_PROFILE)
        require(credential.accountIdentity.provider == AccountProvider.KUGOU)
        val userId = credential.accountIdentity.nativeUserId.trim().also { require(POSITIVE_ID.matches(it)) }
        val token = credential.token.requireLiteVipToken()
        // Preserve a registered DFID when available; registration/rights requirements belong to
        // each Provider endpoint, not a blanket client gate shared by VIP, Short and Download.
        val dfid = device.dfid?.trim()?.takeIf { it.isNotEmpty() } ?: "-"
        val mid = liteVipMid(device)
        val now = clockSeconds().also { require(it in 1_000_000_000L..9_999_999_999L) }.toString()
        return when (request.purpose) {
            LITE_DAILY_VIP_CLAIM_PURPOSE -> dailyClaim(request, userId, token, mid, dfid, now)
            LITE_VIP_ENTITLEMENT_PURPOSE -> entitlement(request, userId, token, mid, dfid, device.uuid, now)
            LITE_VIP_PRIVILEGE_PURPOSE -> privilege(request, userId, token, mid, dfid, now)
            LITE_DOWNLOAD_PRIVILEGE_PURPOSE -> downloadPrivilege(request, userId, token, mid, dfid, now)
            LITE_VIP_IDENTITY_PURPOSE -> identity(request, userId, token, mid, dfid, device.uuid, now)
            LITE_VIP_SHORT_IDENTITY_PURPOSE ->
                shortIdentity(request, mid, dfid, device.uuid, now)
            LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                shortUserVerify(request, userId, token, mid, dfid, device.uuid, now)
            LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                shortSongAuth(request, userId, token, mid, dfid, device.uuid, now)
            LITE_VIP_CHARGED_SOURCE_PURPOSE ->
                chargedSource(request, userId, token, mid, dfid, device.uuid, now)
            LITE_DOWNLOAD_SOURCE_PURPOSE ->
                downloadSource(request, userId, token, mid, dfid, device.uuid, now)
            else -> throw IllegalArgumentException("Unsupported Lite VIP authenticated purpose.")
        }
    }

    private fun shortUserVerify(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        uuid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_SHORT_USER_VERIFY_ENDPOINT && request.method == "GET")
        require(request.query.isEmpty() && request.body == null && request.binaryBody == null)
        val params = linkedMapOf(
            "dfid" to dfid,
            "mid" to mid,
            "uuid" to uuid,
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_PRIVILEGE_CLIENT_VERSION,
            "clienttime" to now,
            "token" to token,
            "userid" to userId,
            "module_id" to LITE_VIP_SHORT_MODULE_ID,
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)
        return trackerGrantRequest(LITE_VIP_SHORT_USER_VERIFY_ENDPOINT, params, mid, dfid, now)
    }

    private fun shortSongAuth(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        uuid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_SHORT_SONG_AUTH_ENDPOINT && request.method == "GET")
        require(request.body == null && request.binaryBody == null)
        require(request.query.keys == setOf("album_audio_id", "hash", "authorization"))
        val albumAudioId = request.query.getValue("album_audio_id").also { require(POSITIVE_ID.matches(it)) }
        val hash = request.query.getValue("hash").lowercase().also { require(FILE_HASH.matches(it)) }
        val authorization = request.query.getValue("authorization").also {
            require(it.isNotBlank() && it.none { char -> char == '\r' || char == '\n' || char.isISOControl() })
        }
        val params = linkedMapOf(
            "dfid" to dfid,
            "mid" to mid,
            "uuid" to uuid,
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_SHORT_SONG_AUTH_CLIENT_VERSION,
            "clienttime" to now,
            "token" to token,
            "userid" to userId,
            "module_id" to LITE_VIP_SHORT_MODULE_ID,
            "album_audio_id" to albumAudioId,
            "hash" to hash,
            "authorization" to authorization,
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)
        return trackerGrantRequest(LITE_VIP_SHORT_SONG_AUTH_ENDPOINT, params, mid, dfid, now)
    }

    private fun trackerGrantRequest(
        endpoint: String,
        params: LinkedHashMap<String, String>,
        mid: String,
        dfid: String,
        now: String,
    ): Request {
        val url = "https://gateway.kugou.com$endpoint".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder().url(url).get()
            .header("x-router", LITE_VIP_SHORT_AUTH_ROUTER)
            .header("User-Agent", LITE_VIP_USER_AGENT)
            .header("dfid", dfid)
            .header("clienttime", now)
            .header("mid", mid)
            .header("kg-rc", "1")
            .header("kg-thash", LITE_VIP_KG_THASH)
            .header("kg-rec", "1")
            .header("kg-rf", LITE_VIP_KG_RF)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(262_144L))
            .build()
    }

    private fun dailyClaim(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        now: String,
    ): Request {
        val day = LocalDate.parse(request.query.getValue("receive_day"))
        require(request == liteDailyVipClaimRequest(day))
        val params = linkedMapOf(
            "source_id" to "90139",
            "receive_day" to day.toString(),
            "userid" to userId,
            "token" to token,
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_DAILY_VIP_CLIENT_VERSION,
            "clienttime" to now,
            "mid" to mid,
            "uuid" to "-",
            "dfid" to dfid,
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)
        val url = "https://gateway.kugou.com$LITE_DAILY_VIP_CLAIM_ENDPOINT".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder().url(url).post(LiteDailyVipClaimBody)
            .header("Cookie", "token=$token; userid=$userId; dfid=$dfid; KUGOU_API_MID=$mid")
            .header("User-Agent", LITE_VIP_USER_AGENT)
            .header("Accept", "application/json")
            .header("dfid", dfid)
            .header("mid", mid)
            .header("clienttime", now)
            .header("kg-rc", "1")
            .header("kg-thash", LITE_VIP_KG_THASH)
            .header("kg-rec", "1")
            .header("kg-rf", LITE_VIP_KG_RF)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(262_144L))
            .build()
    }

    private fun entitlement(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        uuid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_ENTITLEMENT_ENDPOINT && request.method == "GET")
        require(request.query.isEmpty() && request.body == null && request.binaryBody == null)
        val params = linkedMapOf(
            "busi_type" to "concept",
            "opt_product_types" to LITE_VIP_ENTITLEMENT_PRODUCTS,
            "userid" to userId,
            "token" to token,
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_CLIENT_VERSION,
            "clienttime" to now,
            "mid" to mid,
            "uuid" to uuid,
            "dfid" to dfid,
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)
        val url = "https://kugouvip.kugou.com$LITE_VIP_ENTITLEMENT_ENDPOINT".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder().url(url).get()
            .header("Accept", "application/json")
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(262_144L))
            .build()
    }

    private fun privilege(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_PRIVILEGE_ENDPOINT && request.method == "POST")
        require(request.binaryBody == null)
        require(request.query.keys == setOf("vip_type"))
        request.query.getValue("vip_type").toInt().also { require(it >= 0) }
        val semantic = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
        require(
            semantic.keySet() == setOf(
                "behavior", "relate", "qualities", "area_code", "need_hash_offset", "support_verify", "resource",
            ),
        )
        val body = JsonObject().apply {
            addProperty("appid", LITE_VIP_APP_ID.toLong())
            addProperty("clientver", LITE_VIP_PRIVILEGE_CLIENT_VERSION.toLong())
            semantic.entrySet().forEach { (name, value) -> add(name, value.deepCopy()) }
        }.toString()
        val params = linkedMapOf(
            "dfid" to dfid,
            "mid" to mid,
            "uuid" to "-",
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_PRIVILEGE_CLIENT_VERSION,
            "clienttime" to now,
            "token" to token,
            "userid" to userId,
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params, body)
        val url = "https://gateway.kugou.com$LITE_VIP_PRIVILEGE_ENDPOINT".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json")
            .header("x-router", LITE_VIP_PRIVILEGE_ROUTER)
            .header("User-Agent", LITE_VIP_USER_AGENT)
            .header("dfid", dfid)
            .header("clienttime", now)
            .header("mid", mid)
            .header("kg-rc", "1")
            .header("kg-thash", LITE_VIP_KG_THASH)
            .header("kg-rec", "1")
            .header("kg-rf", LITE_VIP_KG_RF)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(1_048_576L))
            .build()
    }


    private fun downloadPrivilege(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_PRIVILEGE_ENDPOINT && request.method == "POST")
        require(request.query.isEmpty() && request.binaryBody == null)
        val semantic = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
        require(semantic.keySet() == setOf("behavior", "relate", "qualities", "area_code", "resource"))
        require(semantic.get("behavior")?.asString == "download")
        require(semantic.get("relate")?.asInt == 0)
        val qualities = semantic.getAsJsonArray("qualities")
        require(qualities.size() == 1 && qualities[0].asString in setOf("128", "320", "flac", "high"))
        val resources = semantic.getAsJsonArray("resource")
        require(resources.size() == 1)
        val resource = resources[0].asJsonObject
        val baseResourceKeys = setOf("type", "page_id", "hash")
        require(resource.keySet() == baseResourceKeys || resource.keySet() == baseResourceKeys + "album_id")
        require(resource.get("type")?.asString == "audio" && resource.get("page_id")?.asInt == 0)
        require(FILE_HASH.matches(resource.get("hash")?.asString.orEmpty()))
        resource.get("album_id")?.let {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isNumber && it.asLong > 0L)
        }
        val body = JsonObject().apply {
            addProperty("appid", LITE_VIP_APP_ID.toLong())
            addProperty("clientver", LITE_VIP_PRIVILEGE_CLIENT_VERSION.toLong())
            semantic.entrySet().forEach { (name, value) -> add(name, value.deepCopy()) }
        }.toString()
        val params = linkedMapOf(
            "dfid" to dfid,
            "mid" to mid,
            "uuid" to "-",
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_PRIVILEGE_CLIENT_VERSION,
            "clienttime" to now,
            "token" to token,
            "userid" to userId,
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params, body)
        val url = "https://gateway.kugou.com$LITE_VIP_PRIVILEGE_ENDPOINT".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json")
            .header("x-router", LITE_VIP_PRIVILEGE_ROUTER)
            .header("User-Agent", LITE_VIP_USER_AGENT)
            .header("dfid", dfid)
            .header("clienttime", now)
            .header("mid", mid)
            .header("kg-rc", "1")
            .header("kg-thash", LITE_VIP_KG_THASH)
            .header("kg-rec", "1")
            .header("kg-rf", LITE_VIP_KG_RF)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(1_048_576L))
            .build()
    }

    private fun identity(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        uuid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_IDENTITY_ENDPOINT && request.method == "POST")
        require(request.query.isEmpty() && request.binaryBody == null)
        val logicalBody = requireNotNull(request.body)
        val entityId = JsonParser.parseString(logicalBody).asJsonObject
            .getAsJsonArray("data").single().asJsonObject.get("entity_id").asString
        require(POSITIVE_ID.matches(entityId))
        require(logicalBody == audioIdentityBody(entityId))
        val params = linkedMapOf(
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_CLIENT_VERSION,
            "clienttime" to now,
            "mid" to mid,
            "dfid" to dfid,
            "uuid" to uuid,
            "userid" to userId,
            "token" to token,
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params, logicalBody)
        val url = "https://gateway.kugou.com$LITE_VIP_IDENTITY_ENDPOINT".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder().url(url)
            .post(logicalBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("x-router", "openapi.kugou.com")
            .header("kg-tid", "238")
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(262_144L))
            .build()
    }

    private fun shortIdentity(
        request: AuthenticatedRequest,
        mid: String,
        dfid: String,
        uuid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_SHORT_IDENTITY_ENDPOINT && request.method == "POST")
        require(request.query.isEmpty() && request.binaryBody == null)
        val logicalBody = requireNotNull(request.body)
        val root = JsonParser.parseString(logicalBody).asJsonObject
        require(root.get("fields")?.asString == "base")
        val row = root.getAsJsonArray("data").single().asJsonObject
        val entityPrimitive = row.getAsJsonPrimitive("entity_id")
        require(entityPrimitive.isNumber)
        val entityId = entityPrimitive.asString.also { require(POSITIVE_ID.matches(it)) }
        require(row.keySet() == setOf("entity_id"))
        require(logicalBody == liteVipShortIdentityRequest(entityId).body)
        val params = linkedMapOf(
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_SHORT_IDENTITY_CLIENT_VERSION,
            "clienttime" to now,
            "mid" to mid,
            "uuid" to uuid,
            "dfid" to dfid,
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params, logicalBody)
        val url = "https://gateway.kugou.com$LITE_VIP_SHORT_IDENTITY_ENDPOINT".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder().url(url)
            .post(logicalBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(262_144L))
            .build()
    }

    private fun chargedSource(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        uuid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_CHARGED_SOURCE_ENDPOINT && request.method == "GET")
        require(request.body == null && request.binaryBody == null)
        val permitted = setOf(
            "album_audio_id", "album_id", "hash", "quality", "vip_type", "ptype", "module",
            "need_ogg",
            "page_id", "ppage_id",
            "grant_kind", "grant_auth", "grant_module_id", "grant_ticket", "grant_open_time",
        )
        require(request.query.keys.all(permitted::contains))
        val albumAudioId = request.query.getValue("album_audio_id").also { require(POSITIVE_ID.matches(it)) }
        val albumId = request.query["album_id"]?.also { require(POSITIVE_ID.matches(it)) }
        val hash = request.query.getValue("hash").lowercase().also { require(FILE_HASH.matches(it)) }
        val quality = request.query.getValue("quality").also { require(it in setOf("128", "320", "flac", "high")) }
        val vipType = request.query.getValue("vip_type").toInt().also { require(it >= 0) }
        val ptype = request.query.getValue("ptype").toInt().also { require(it >= 0) }
        val module = request.query.getValue("module").also { require(it.none(Char::isISOControl)) }
        val params = linkedMapOf(
            "dfid" to dfid,
            "mid" to mid,
            // ParamGenerator.a overwrites the charged request with the current persisted UUID.
            "uuid" to uuid,
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_CLIENT_VERSION,
            "clienttime" to now,
            "album_id" to (albumId ?: "0"),
            "area_code" to "1",
            "hash" to hash,
            "ssa_flag" to "is_fromtrack",
            "version" to LITE_VIP_SOURCE_VERSION,
            "token" to token,
            "vipType" to vipType.toString(),
            "userid" to userId,
            "ptype" to ptype.toString(),
            "quality" to quality,
            "album_audio_id" to albumAudioId,
            "behavior" to "play",
            "pid" to LITE_VIP_PID,
            "cmd" to "26",
            "pidversion" to LITE_VIP_PID_VERSION,
            "IsFreePart" to "0",
            "cdnBackup" to "1",
            "module" to module,
        )
        request.query["need_ogg"]?.let {
            require(it == "1")
            params["need_ogg"] = it
        }
        request.query["page_id"]?.let { params["page_id"] = it }
        request.query["ppage_id"]?.let { params["ppage_id"] = it }
        when (request.query.getValue("grant_kind")) {
            "none" -> require(
                request.query.keys.none { it in setOf("grant_auth", "grant_module_id", "grant_ticket", "grant_open_time") },
            )
            "auth" -> {
                require("grant_ticket" !in request.query)
                params["auth"] = request.query.getValue("grant_auth").also { require(it.isNotBlank()) }
                params["module_id"] = request.query.getValue("grant_module_id").toInt().toString()
                params["open_time"] = request.query.getValue("grant_open_time").also { require(it.isNotBlank()) }
            }
            "ticket" -> {
                require("grant_auth" !in request.query && "grant_module_id" !in request.query)
                params["ticket"] = request.query.getValue("grant_ticket").also { require(it.isNotBlank()) }
                params["open_time"] = request.query.getValue("grant_open_time").also { require(it.isNotBlank()) }
            }
            else -> throw IllegalArgumentException("Unsupported Lite VIP content grant kind.")
        }
        params["key"] = md5Hex(hash + LITE_VIP_KEY_SALT + LITE_VIP_APP_ID + mid + userId)
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)
        val url = "https://gateway.kugou.com$LITE_VIP_CHARGED_SOURCE_ENDPOINT".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder().url(url).get()
            .header("x-router", LITE_VIP_ROUTER)
            .header("User-Agent", LITE_VIP_USER_AGENT)
            .header("dfid", dfid)
            .header("clienttime", now)
            .header("mid", mid)
            .header("kg-rc", "1")
            .header("kg-thash", LITE_VIP_KG_THASH)
            .header("kg-rec", "1")
            .header("kg-rf", LITE_VIP_KG_RF)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(262_144L))
            .build()
    }

    private fun downloadSource(
        request: AuthenticatedRequest,
        userId: String,
        token: String,
        mid: String,
        dfid: String,
        uuid: String,
        now: String,
    ): Request {
        require(request.endpoint == LITE_VIP_CHARGED_SOURCE_ENDPOINT && request.method == "GET")
        require(request.body == null && request.binaryBody == null)
        val permitted = setOf(
            "album_audio_id", "album_id", "hash", "quality", "vip_type", "ptype",
            "grant_kind", "grant_auth", "grant_module_id", "grant_ticket", "grant_open_time",
        )
        require(request.query.keys.all(permitted::contains))
        val albumAudioId = request.query.getValue("album_audio_id").also { require(POSITIVE_ID.matches(it)) }
        val albumId = request.query["album_id"]?.also { require(POSITIVE_ID.matches(it)) }
        val hash = request.query.getValue("hash").lowercase().also { require(FILE_HASH.matches(it)) }
        val quality = request.query.getValue("quality").also { require(it in setOf("128", "320", "flac", "high")) }
        val vipType = request.query.getValue("vip_type").toInt().also { require(it >= 0) }
        val params = linkedMapOf(
            "dfid" to dfid,
            "mid" to mid,
            "uuid" to uuid,
            "appid" to LITE_VIP_APP_ID,
            "clientver" to LITE_VIP_CLIENT_VERSION,
            "clienttime" to now,
            "area_code" to "1",
            "hash" to hash,
            "ssa_flag" to "is_fromtrack",
            "version" to LITE_VIP_SOURCE_VERSION,
            "token" to token,
            "vipType" to vipType.toString(),
            "userid" to userId,
            "quality" to quality,
            "album_audio_id" to albumAudioId,
            "behavior" to "download",
            "pid" to LITE_VIP_PID,
            "cmd" to "26",
            "pidversion" to LITE_VIP_PID_VERSION,
            "cdnBackup" to "1",
            // Official Concept 4.1.9/5.2.9 uses vipdl=1 on the modern VIP Download route.
            // Its legacy pre-Tracker buy_res_vip branch is gated by the opposite feature mode.
            "vipdl" to "1",
        )
        albumId?.let { params["album_id"] = it }
        request.query["ptype"]?.let {
            it.toInt().also { value -> require(value >= 0) }
            params["ptype"] = it
        }
        when (request.query.getValue("grant_kind")) {
            "none" -> require(
                request.query.keys.none { it in setOf("grant_auth", "grant_module_id", "grant_ticket", "grant_open_time") },
            )
            "auth" -> {
                require("grant_ticket" !in request.query)
                params["auth"] = request.query.getValue("grant_auth").also { require(it.isNotBlank()) }
                params["module_id"] = request.query.getValue("grant_module_id").toInt().toString()
                params["open_time"] = request.query.getValue("grant_open_time").also { require(it.isNotBlank()) }
            }
            "ticket" -> {
                require("grant_auth" !in request.query && "grant_module_id" !in request.query)
                params["ticket"] = request.query.getValue("grant_ticket").also { require(it.isNotBlank()) }
                params["open_time"] = request.query.getValue("grant_open_time").also { require(it.isNotBlank()) }
            }
            else -> throw IllegalArgumentException("Unsupported Lite Download content grant kind.")
        }
        params["key"] = md5Hex(hash + LITE_VIP_KEY_SALT + LITE_VIP_APP_ID + mid + userId)
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)
        val url = "https://gateway.kugou.com$LITE_VIP_CHARGED_SOURCE_ENDPOINT".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder().url(url).get()
            .header("x-router", LITE_VIP_ROUTER)
            .header("User-Agent", LITE_VIP_USER_AGENT)
            .header("dfid", dfid)
            .header("clienttime", now)
            .header("mid", mid)
            .header("kg-rc", "1")
            .header("kg-thash", LITE_VIP_KG_THASH)
            .header("kg-rec", "1")
            .header("kg-rf", LITE_VIP_KG_RF)
            .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(262_144L))
            .build()
    }

}

private object LiteDailyVipClaimBody : RequestBody() {
    override fun contentType() = "application/x-www-form-urlencoded".toMediaType()
    override fun contentLength() = 0L
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) = Unit
}

private fun String.requireLiteVipToken(): String = also {
    require(isNotBlank() && none { char -> char == '"' || char == '\\' || char == '\r' || char == '\n' }) {
        "Unsupported Lite VIP token shape."
    }
}

private fun liteVipMid(device: InstallDeviceIdentity): String = device.mid

private fun md5Hex(value: String): String =
    md5Bytes(value).joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

private fun md5Bytes(value: String): ByteArray =
    MessageDigest.getInstance("MD5").digest(value.toByteArray(StandardCharsets.UTF_8))
