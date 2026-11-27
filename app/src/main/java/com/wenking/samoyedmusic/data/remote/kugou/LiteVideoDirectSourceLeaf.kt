package com.wenking.samoyedmusic.data.remote.kugou

import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Lite 5.2.9 VIDEO-1 wire builder. Synthetic and accepted-real profiles are distinct typed
 * authorities; this class builds requests but never registers a device or grants playback rights.
 */
internal object LiteVideoLeafPolicy {
    const val OFFLINE_ONLY = "R3_SYNTHETIC_OFFLINE_ONLY"
    const val SEARCH_ID_PROOF = "ACCEPTED_SEARCH2_R1_SYNTHETIC_VALUE"
    const val ROLE_PROOF = "SYNTHETIC_ROLE_ONLY"
    const val REAL_529_FOREGROUND = "ACCEPTED_LITE_529_VIDEO_DPS_FOREGROUND_R6"
    const val REAL_SEARCH_ID_PROOF = "ACCEPTED_LITE_SEARCH2_REAL_VIDEO_ID_R6"
    const val REAL_ROLE_PROOF = "PROVIDER_DETAIL_RENDITION_ROLE_R6"
    const val APP = "3116"
    const val VERSION = "11440"
    const val SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    const val SOURCE_KEY_SALT = "185672dd44712f60bb1736df5a377e82"

    fun md5(value: String) = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

internal enum class LiteVideoBackend { LITE, STANDARD }
internal enum class LiteVideoEndpointProfile(
    val evidenceId: String,
    val providerDispatchAllowed: Boolean,
) {
    SYNTHETIC_OFFLINE_TEST(LiteVideoLeafPolicy.OFFLINE_ONLY, false),
    ACCEPTED_LITE_529_FOREGROUND(LiteVideoLeafPolicy.REAL_529_FOREGROUND, true);

    companion object {
        fun fromEvidenceId(value: String): LiteVideoEndpointProfile =
            entries.singleOrNull { it.evidenceId == value }
                ?: throw IllegalArgumentException("Unknown Lite video endpoint profile")
    }
}

internal enum class LiteVideoContextKind {
    SYNTHETIC_OFFLINE_TEST,
    LEGITIMATE_UNPROVEN,
    REGISTERED_UNPROVEN,
    ANONYMOUS_LITE_529,
    REGISTERED_LITE_529,
}

private val LITE_VIDEO_DFID_FORBIDDEN_TYPES = setOf(
    Character.CONTROL.toInt(),
    Character.FORMAT.toInt(),
    Character.SURROGATE.toInt(),
    Character.PRIVATE_USE.toInt(),
    Character.UNASSIGNED.toInt(),
)

internal data class LiteVideoDeviceContext(
    val backend: LiteVideoBackend,
    val kind: LiteVideoContextKind,
    val endpointProfile: LiteVideoEndpointProfile,
    val mid: String,
    val dfid: String,
    val authenticatedContext: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext? = null,
) {
    constructor(
        backend: LiteVideoBackend,
        kind: LiteVideoContextKind,
        provenance: String,
        mid: String,
        dfid: String,
    ) : this(backend, kind, LiteVideoEndpointProfile.fromEvidenceId(provenance), mid, dfid)

    val provenance: String get() = endpointProfile.evidenceId

    // Runtime publication can replace the executor wrapper without changing the session.
    // Only the existing account/generation/device identity retires an in-flight operation.
    private fun accountIdentity() = authenticatedContext?.let {
        listOf(it.accountIdentity, it.provider, it.sessionNamespace, it.sessionGeneration, it.deviceContext)
    }

    override fun equals(other: Any?): Boolean = other is LiteVideoDeviceContext &&
        backend == other.backend && kind == other.kind && endpointProfile == other.endpointProfile &&
        mid == other.mid && dfid == other.dfid && accountIdentity() == other.accountIdentity()

    override fun hashCode(): Int = listOf(backend, kind, endpointProfile, mid, dfid, accountIdentity()).hashCode()

    init {
        require(backend == LiteVideoBackend.LITE) { "Provider context is not Lite-qualified" }
        when (kind) {
            LiteVideoContextKind.SYNTHETIC_OFFLINE_TEST ->
                require(endpointProfile == LiteVideoEndpointProfile.SYNTHETIC_OFFLINE_TEST) {
                    "Synthetic context cannot carry real Provider authority"
                }
            LiteVideoContextKind.REGISTERED_LITE_529 ->
                require(endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND) {
                    "Registered Lite 5.2.9 context requires accepted real VIDEO-1 authority"
                }
            LiteVideoContextKind.ANONYMOUS_LITE_529 ->
                require(endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND) {
                    "Anonymous Lite 5.2.9 context requires accepted real VIDEO-1 authority"
                }
            LiteVideoContextKind.LEGITIMATE_UNPROVEN,
            LiteVideoContextKind.REGISTERED_UNPROVEN ->
                throw IllegalArgumentException("Unproven Provider context is not qualified")
        }
        when (kind) {
            LiteVideoContextKind.SYNTHETIC_OFFLINE_TEST -> require(
                mid.matches(Regex("[A-Za-z0-9_-]{8,96}")) &&
                    dfid.matches(Regex("[A-Za-z0-9_-]{8,96}")) &&
                    listOf(mid, dfid).none {
                        Regex("undefined|null|unknown", RegexOption.IGNORE_CASE).containsMatchIn(it)
                    },
            ) { "Malformed synthetic Lite video device context" }
            LiteVideoContextKind.REGISTERED_LITE_529 -> {
                require(mid.isNotEmpty() && mid.all(Char::isDigit)) {
                    "Registered Lite video MID must be the source-verified decimal MID"
                }
                require(
                    dfid.isNotEmpty() && dfid.length <= 256 && dfid != "-" &&
                        dfid.none { character ->
                            character.isWhitespace() ||
                                Character.getType(character) in LITE_VIDEO_DFID_FORBIDDEN_TYPES
                        },
                ) { "Registered Lite video DFID must match accepted Samoyed registration rules" }
            }
            LiteVideoContextKind.ANONYMOUS_LITE_529 -> {
                require(mid.isNotEmpty() && mid.all(Char::isDigit)) {
                    "Anonymous Lite video MID must be the source-verified decimal MID"
                }
                require(dfid == "-") {
                    "Anonymous Lite 5.2.9 Detail authority uses only the original missing-DFID '-' fallback"
                }
            }
            LiteVideoContextKind.LEGITIMATE_UNPROVEN,
            LiteVideoContextKind.REGISTERED_UNPROVEN -> error("Unreachable unproven context")
        }
    }
}

internal data class LiteSearchMvId(
    val backend: LiteVideoBackend,
    val provenance: String,
    val value: String,
) {
    init {
        require(
            backend == LiteVideoBackend.LITE &&
                provenance in setOf(
                    LiteVideoLeafPolicy.SEARCH_ID_PROOF,
                    LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF,
                ),
        )
        require(value.matches(Regex("[1-9][0-9]*")) &&
            value.toLongOrNull()?.let { it <= 9007199254740991L } == true) { "Noncanonical MvID" }
    }

    companion object {
        fun fromNumber(value: Long, backend: LiteVideoBackend, provenance: String) =
            LiteSearchMvId(backend, provenance, value.toString())
    }
}

internal data class LiteSearchMvHash(val backend: LiteVideoBackend, val value: String)

internal enum class LiteVideoHashQualification(val evidenceId: String) {
    SYNTHETIC_ROLE_ONLY(LiteVideoLeafPolicy.ROLE_PROOF),
    PROVIDER_DETAIL_RENDITION(LiteVideoLeafPolicy.REAL_ROLE_PROOF);

    companion object {
        fun fromEvidenceId(value: String): LiteVideoHashQualification =
            entries.singleOrNull { it.evidenceId == value }
                ?: throw IllegalArgumentException("Unknown Lite video hash qualification")
    }
}

internal sealed class LiteVideoQualifiedHash(
    val backend: LiteVideoBackend,
    val value: String,
    val endpointProfile: LiteVideoEndpointProfile,
    val qualification: LiteVideoHashQualification,
) {
    val provenance: String get() = endpointProfile.evidenceId

    init {
        require(backend == LiteVideoBackend.LITE && value.matches(Regex("[a-fA-F0-9]{32}"))) {
            "Video hash role is not qualified"
        }
        require(
            (endpointProfile == LiteVideoEndpointProfile.SYNTHETIC_OFFLINE_TEST &&
                qualification == LiteVideoHashQualification.SYNTHETIC_ROLE_ONLY) ||
                (endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND &&
                    qualification == LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION),
        ) { "Video hash authority/profile mismatch" }
    }

    class Rendition(
        backend: LiteVideoBackend,
        value: String,
        endpointProfile: LiteVideoEndpointProfile,
        qualification: LiteVideoHashQualification,
    ) : LiteVideoQualifiedHash(backend, value, endpointProfile, qualification) {
        constructor(backend: LiteVideoBackend, value: String, provenance: String, qualification: String) :
            this(
                backend,
                value,
                LiteVideoEndpointProfile.fromEvidenceId(provenance),
                LiteVideoHashQualification.fromEvidenceId(qualification),
            )
    }

    class Privilege(
        backend: LiteVideoBackend,
        value: String,
        endpointProfile: LiteVideoEndpointProfile,
        qualification: LiteVideoHashQualification,
    ) : LiteVideoQualifiedHash(backend, value, endpointProfile, qualification) {
        constructor(backend: LiteVideoBackend, value: String, provenance: String, qualification: String) :
            this(
                backend,
                value,
                LiteVideoEndpointProfile.fromEvidenceId(provenance),
                LiteVideoHashQualification.fromEvidenceId(qualification),
            )
    }
}

internal enum class LiteVideoPreparedRequestAuthority {
    SYNTHETIC_TEST_ONLY,
    ACCEPTED_REAL_PROVIDER,
}

/** A built request carries an explicit authority class; construction alone never grants entitlement. */
internal data class LiteVideoPreparedRequest(
    val request: Request,
    val endpointProfile: LiteVideoEndpointProfile,
    val authority: LiteVideoPreparedRequestAuthority,
) {
    val providerDispatchAllowed: Boolean
        get() = authority == LiteVideoPreparedRequestAuthority.ACCEPTED_REAL_PROVIDER &&
            endpointProfile.providerDispatchAllowed

    init {
        require(
            (endpointProfile == LiteVideoEndpointProfile.SYNTHETIC_OFFLINE_TEST &&
                authority == LiteVideoPreparedRequestAuthority.SYNTHETIC_TEST_ONLY) ||
                (endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND &&
                    authority == LiteVideoPreparedRequestAuthority.ACCEPTED_REAL_PROVIDER),
        ) { "Lite video prepared-request authority/profile mismatch" }
    }
}

internal data class LiteVideoAccountWire(val userId: String, val token: String, val vip: Int?) {
    init {
        require(userId.matches(Regex("[1-9][0-9]*")) && userId.toLongOrNull() != null)
        require(token.isNotBlank())
        require(vip == null || vip >= 0)
    }
}

internal class LiteVideoDirectSourceLeaf(
    private val account: LiteVideoAccountWire?,
    private val epochSeconds: () -> Long,
) {
    constructor(epochSeconds: () -> Long) : this(null, epochSeconds)
    private fun authenticated(
        ctx: LiteVideoDeviceContext,
        operation: LiteVideoAuthenticatedOperation,
        id: String,
        hash: String? = null,
        filename: String = "",
    ): LiteVideoPreparedRequest? {
        val context = ctx.authenticatedContext ?: return null
        return prepared(ctx, Request.Builder().url(LITE_VIDEO_AUTHENTICATED_ENDPOINT)
            .tag(LiteVideoAuthenticatedExchange::class.java, LiteVideoAuthenticatedExchange(
                context, liteVideoAuthenticatedRequest(operation, id, hash, filename = filename),
            )).build())
    }
    private fun prepared(ctx: LiteVideoDeviceContext, request: Request) = LiteVideoPreparedRequest(
        request = request,
        endpointProfile = ctx.endpointProfile,
        authority = if (ctx.endpointProfile.providerDispatchAllowed) {
            LiteVideoPreparedRequestAuthority.ACCEPTED_REAL_PROVIDER
        } else {
            LiteVideoPreparedRequestAuthority.SYNTHETIC_TEST_ONLY
        },
    )

    private fun time(): String = epochSeconds().toString().also {
        require(it.matches(Regex("[0-9]{10}"))) { "Invalid Lite video timestamp" }
    }

    private fun common(ctx: LiteVideoDeviceContext, time: String) = linkedMapOf(
        "dfid" to ctx.dfid, "mid" to ctx.mid, "uuid" to "-",
        "appid" to LiteVideoLeafPolicy.APP, "clientver" to LiteVideoLeafPolicy.VERSION,
        "clienttime" to time,
    ).apply {
        account?.let { put("token", it.token); put("userid", it.userId) }
    }

    private fun accountJson(): String = account?.let {
        "\"token\":\"${jsonEscape(it.token)}\",\"userid\":${it.userId}" +
            (it.vip?.let { vip -> ",\"vip\":$vip" } ?: "")
    } ?: "\"token\":\"\",\"userid\":0,\"vip\":0"

    private fun headers(builder: Request.Builder, ctx: LiteVideoDeviceContext, router: String, time: String?) =
        builder.header("User-Agent", KugouLiteVideoSearchProfile.USER_AGENT)
            .header("x-router", router)
            .header("dfid", ctx.dfid).header("mid", ctx.mid)
            .header("kg-rc", "1").header("kg-thash", "5d816a0")
            .header("kg-rec", "1").header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .apply { if (time != null) header("clienttime", time) }

    private fun url(path: String, query: Map<String, String>) =
        ("https://gateway.kugou.com" + path).toHttpUrl().newBuilder()
            .apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()

    private fun directUrl(base: String, query: Map<String, String> = emptyMap()) =
        base.toHttpUrl().newBuilder()
            .apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()

    private fun jsonBody(value: String) = value.toRequestBody("application/json".toMediaType())

    fun detail(
        ctx: LiteVideoDeviceContext,
        id: LiteSearchMvId,
        searchMvHash: LiteSearchMvHash? = null,
        filename: String = "",
    ): LiteVideoPreparedRequest {
        require(
            (ctx.endpointProfile == LiteVideoEndpointProfile.SYNTHETIC_OFFLINE_TEST &&
                id.provenance == LiteVideoLeafPolicy.SEARCH_ID_PROOF) ||
                (ctx.endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND &&
                    id.provenance == LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF),
        ) { "Lite video ID provenance/profile mismatch" }
        authenticated(ctx, LiteVideoAuthenticatedOperation.DETAIL, id.value, searchMvHash?.value, filename)?.let { return it }
        val now = time()
        if (ctx.kind == LiteVideoContextKind.ANONYMOUS_LITE_529 && account == null) {
            val hash = requireNotNull(searchMvHash) {
                "Anonymous Lite 5.2.9 Detail requires the Search-backed MV hash"
            }
            require(hash.backend == LiteVideoBackend.LITE && hash.value.matches(Regex("[a-fA-F0-9]{32}"))) {
                "Anonymous Lite Detail search hash is not qualified"
            }
            require(filename.length <= 1024 && filename.none { it == '\u0000' }) {
                "Anonymous Lite Detail filename is malformed"
            }
            val key = LiteVideoLeafPolicy.md5(
                LiteVideoLeafPolicy.APP + LiteVideoLeafPolicy.SALT +
                    LiteVideoLeafPolicy.VERSION + now,
            )
            val body = """{"appid":3116,"clientver":11440,"mid":"${ctx.mid}","clienttime":"$now","key":"$key","dfid":"-","plat":1,"show_tag":1,"is_publish":"","data":[{"video_id":${id.value},"video_hash":"${hash.value}","filename":"${jsonEscape(filename)}"}]}"""
            val request = Request.Builder()
                .header("User-Agent", KugouLiteVideoSearchProfile.USER_AGENT)
                .url(directUrl("http://kmr.service.kugou.com/v1/video"))
                .post(jsonBody(body))
                .build()
            return prepared(ctx, request)
        }
        val uuid = LiteVideoLeafPolicy.md5(ctx.dfid + ctx.mid)
        val key = LiteVideoLeafPolicy.md5(LiteVideoLeafPolicy.APP + LiteVideoLeafPolicy.SALT +
            LiteVideoLeafPolicy.VERSION + now)
        val body = """{"appid":3116,"clientver":11440,"clienttime":$now,"mid":"${ctx.mid}","uuid":"$uuid","dfid":"${ctx.dfid}","token":"${jsonEscape(account?.token.orEmpty())}","key":"$key","show_resolution":1,"data":[{"video_id":"${id.value}"}]}"""
        val signature = KugouSigningProfile.LITE_ANDROID.sign(emptyMap(), body)
        val request = headers(Request.Builder(), ctx, "kmr.service.kugou.com", null)
            .url(url("/v1/video", linkedMapOf("signature" to signature)))
            .post(jsonBody(body)).build()
        return prepared(ctx, request)
    }

    fun source(ctx: LiteVideoDeviceContext, hash: LiteVideoQualifiedHash.Rendition): LiteVideoPreparedRequest {
        require(hash.endpointProfile == ctx.endpointProfile) { "Source hash authority/profile mismatch" }
        authenticated(ctx, LiteVideoAuthenticatedOperation.PLAY_SOURCE, "", hash.value)?.let { return it }
        if (ctx.kind == LiteVideoContextKind.ANONYMOUS_LITE_529 && account == null) {
            val query = linkedMapOf(
                "cmd" to "104",
                "pid" to "2",
                "ext" to "mp4",
                "hash" to hash.value,
                "jump" to "0",
                "key" to LiteVideoLeafPolicy.md5(hash.value + "kugoumvcloud"),
                "backupdomain" to "1",
            )
            return prepared(
                ctx,
                Request.Builder()
                    .header("User-Agent", KugouLiteVideoSearchProfile.USER_AGENT)
                    .url(directUrl("http://trackermv.kugou.com/interface/index", query))
                    .get()
                    .build(),
            )
        }
        return signedSource(ctx, hash)
    }

    /** R3 full-file download contract always uses cmd=123, including missing-DFID contexts. */
    fun downloadSource(ctx: LiteVideoDeviceContext, hash: LiteVideoQualifiedHash.Rendition): LiteVideoPreparedRequest {
        require(ctx.endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND)
        require(hash.endpointProfile == ctx.endpointProfile)
        authenticated(ctx, LiteVideoAuthenticatedOperation.DOWNLOAD_SOURCE, "", hash.value)?.let { return it }
        return signedSource(ctx, hash)
    }

    private fun signedSource(ctx: LiteVideoDeviceContext, hash: LiteVideoQualifiedHash.Rendition): LiteVideoPreparedRequest {
        val now = time()
        val query = common(ctx, now).apply {
            put("backupdomain", "1"); put("cmd", "123"); put("ext", "mp4")
            put("ismp3", "0"); put("hash", hash.value); put("pid", "1"); put("type", "1")
            // F01: use the *caller-bound* MID, not literal undefined, when signing.
            put("key", LiteVideoLeafPolicy.md5(hash.value + LiteVideoLeafPolicy.SOURCE_KEY_SALT +
                LiteVideoLeafPolicy.APP + ctx.mid + (account?.userId ?: "0")))
        }
        query["signature"] = KugouSigningProfile.LITE_ANDROID.sign(query)
        return prepared(
            ctx,
            headers(Request.Builder(), ctx, "trackermv.kugou.com", now)
                .url(url("/v2/interface/index", query)).get().build(),
        )
    }

    /** Separate request type/entry point: foreground play permission never admits a download. */
    fun downloadPrivilege(
        ctx: LiteVideoDeviceContext,
        hash: LiteVideoQualifiedHash.Privilege,
        mvId: LiteSearchMvId,
    ): LiteVideoPreparedRequest {
        require(ctx.endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND)
        require(hash.endpointProfile == ctx.endpointProfile)
        require(mvId.provenance == LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF)
        authenticated(ctx, LiteVideoAuthenticatedOperation.DOWNLOAD_PRIVILEGE, mvId.value, hash.value)?.let { return it }
        val now = time()
        // The accepted R3 signed lookup is hash-addressed (id=0); response admission requires
        // the exact canonical MvID and Detail rendition rather than trusting that request field.
        val body = """{"appid":3116,"area_code":1,"behavior":"download","clientver":11440,"dfid":"${ctx.dfid}","mid":"${ctx.mid}","resource":[{"hash":"${hash.value}","id":0,"name":""}],${accountJson()}}"""
        val query = common(ctx, now)
        query["signature"] = KugouSigningProfile.LITE_ANDROID.sign(query, body)
        return prepared(ctx, headers(Request.Builder(), ctx, "media.store.kugou.com", now)
            .url(url("/v1/get_video_privilege", query)).post(jsonBody(body)).build())
    }

    fun privilege(
        ctx: LiteVideoDeviceContext,
        hash: LiteVideoQualifiedHash.Privilege,
        mvId: LiteSearchMvId? = null,
        filename: String = "",
    ): LiteVideoPreparedRequest {
        require(hash.endpointProfile == ctx.endpointProfile) { "Privilege hash authority/profile mismatch" }
        if (ctx.authenticatedContext != null) {
            authenticated(ctx, LiteVideoAuthenticatedOperation.PLAY_PRIVILEGE, requireNotNull(mvId).value, hash.value, filename)?.let { return it }
        }
        if (ctx.kind == LiteVideoContextKind.ANONYMOUS_LITE_529 && account == null) {
            val id = requireNotNull(mvId) {
                "Anonymous Lite 5.2.9 Privilege requires the Search-backed MV id"
            }
            require(id.provenance == LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF)
            require(filename.length <= 1024 && filename.none { it == '\u0000' })
            val body = """{"appid":3116,"clientver":"11440","userid":0,"token":"","vip":0,"behavior":"play","area_code":1,"need_audio_info":1,"resource":[{"id":${id.value},"hash":"${hash.value}","name":"${jsonEscape(filename)}"}]}"""
            return prepared(
                ctx,
                Request.Builder()
                    .header("User-Agent", KugouLiteVideoSearchProfile.USER_AGENT)
                    .url(directUrl("https://gateway.kugou.com/goodsmstore/v1/get_video_privilege"))
                    .post(
                        body.toRequestBody(
                            "application/x-www-form-urlencoded; charset=UTF-8".toMediaType(),
                        ),
                    )
                    .build(),
            )
        }
        val now = time()
        val body = """{"appid":3116,"area_code":1,"behavior":"play","clientver":11440,"dfid":"${ctx.dfid}","mid":"${ctx.mid}","resource":[{"hash":"${hash.value}","id":0,"name":""}],${accountJson()}}"""
        val query = common(ctx, now)
        query["signature"] = KugouSigningProfile.LITE_ANDROID.sign(query, body)
        return prepared(
            ctx,
            headers(Request.Builder(), ctx, "media.store.kugou.com", now)
                .url(url("/v1/get_video_privilege", query)).post(jsonBody(body)).build(),
        )
    }

    private fun jsonEscape(value: String): String = buildString(value.length) {
        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) append("\\u%04x".format(char.code)) else append(char)
            }
        }
    }
}
