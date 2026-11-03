package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerClient
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedResolutionBinding
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAccess
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackDeviceRegisteredState
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticFailureClass
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticRecords
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticSourceKind
import com.wenking.samoyedmusic.diagnostics.PlaybackPrivilegeBackend
import com.wenking.samoyedmusic.diagnostics.privilegeFailProcessTupleCategory
import com.wenking.samoyedmusic.diagnostics.privilegePayTypeCategory
import com.wenking.samoyedmusic.diagnostics.privilegeProviderQualityCategory
import com.wenking.samoyedmusic.diagnostics.privilegeStatusCategory
import com.wenking.samoyedmusic.diagnostics.privilegeValueCategory
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.diagnostics.privilegeFailProcessCategories
import kotlin.coroutines.coroutineContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl

internal object KugouSourceKeySigner {
    private const val SOURCE_KEY_SALT = "57ae12eb6890223e355ccfcb74edf70d"

    fun sign(
        fileHash: String,
        mid: String,
        appId: String = KUGOU_APP_ID,
        userId: String = "0",
    ): String {
        val normalizedHash = fileHash.trim().lowercase()
        require(normalizedHash.isNotBlank()) { "Source FileHash must be nonblank." }
        return md5Hex("$normalizedHash$SOURCE_KEY_SALT$appId$mid$userId")
    }
}

internal fun AudioQuality.toKugouQuality(): String? = when (this) {
    AudioQuality.Standard -> "128"
    AudioQuality.HighQuality -> "320"
    AudioQuality.SuperQuality -> "flac"
    AudioQuality.HiRes -> "high"
    AudioQuality.Unknown -> null
}

internal fun kugouAudioQuality(value: String?): AudioQuality? = when (value?.lowercase()) {
    "128" -> AudioQuality.Standard
    "320" -> AudioQuality.HighQuality
    "flac" -> AudioQuality.SuperQuality
    "high" -> AudioQuality.HiRes
    else -> null
}

internal enum class KugouTrackerBehavior(val wireValue: String) {
    Play("play"),
    Download("download"),
}

internal class KugouPrivilegeRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(fileHash: String): Request = createBatch(listOf(fileHash))

    fun createBatch(fileHashes: List<String>): Request {
        val hashes = fileHashes.map { value ->
            value.trim().lowercase().takeIf { it.matches(Regex("[0-9a-f]{32}")) }
                ?: throw IllegalArgumentException("Privilege FileHash must be a 32-character provider hash.")
        }
        require(hashes.isNotEmpty() && hashes.size <= 50 && hashes.distinct().size == hashes.size) {
            "Privilege batch must contain 1..50 distinct hashes."
        }
        val clientTime = clockSeconds().toString()
        val body = gson.toJson(
            KugouPrivilegeRequestBody(
                appid = KUGOU_APP_ID.toInt(),
                areaCode = 1,
                behavior = "play",
                clientver = KUGOU_CLIENT_VERSION.toInt(),
                needHashOffset = 1,
                relate = 1,
                supportVerify = 1,
                resource = hashes.map { hash ->
                    KugouPrivilegeRequestResource(
                        type = "audio",
                        pageId = 0,
                        hash = hash,
                        albumId = 0,
                    )
                },
                qualities = listOf("128", "320", "flac", "high"),
            ),
        )
        val parameters = commonParameters(
            context = context,
            clientVersion = KUGOU_CLIENT_VERSION,
            clientTime = clientTime,
        )
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = "https://gateway.kugou.com/v2/get_res_privilege/lite"
            .toHttpUrl()
            .newBuilder()
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()

        return Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .kugouAndroidHeaders("media.store.kugou.com", context, clientTime)
            .build()
    }
}

internal class KugouSourceRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(fileHash: String, requestedQuality: AudioQuality?): Request =
        buildKugouTrackerSourceRequest(
            context = context,
            token = null,
            fileHash = fileHash,
            requestedQuality = requestedQuality,
            behavior = KugouTrackerBehavior.Play,
            clockSeconds = clockSeconds,
        )
}

internal fun buildKugouTrackerSourceRequest(
    context: KugouAnonymousContext,
    token: String?,
    fileHash: String,
    requestedQuality: AudioQuality?,
    behavior: KugouTrackerBehavior,
    clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
): Request {
    val normalizedHash = fileHash.trim().lowercase().takeIf(String::isNotEmpty)
        ?: throw IllegalArgumentException("Source FileHash must be nonblank.")
    val providerQuality = when (requestedQuality) {
        null -> requireNotNull(AudioQuality.Standard.toKugouQuality())
        else -> requestedQuality.toKugouQuality()
            ?: throw IllegalArgumentException("Unknown audio quality is not a Kugou request tier.")
    }
    val clientTime = clockSeconds().toString()
    val parameters = commonParameters(
        context = context,
        clientVersion = KUGOU_SOURCE_CLIENT_VERSION,
        clientTime = clientTime,
    ).apply {
        put("album_id", "0")
        put("area_code", "1")
        put("hash", normalizedHash)
        put("ssa_flag", "is_fromtrack")
        put("version", KUGOU_SOURCE_CLIENT_VERSION)
        put("page_id", "151369488")
        put("quality", providerQuality)
        put("album_audio_id", "0")
        put("behavior", behavior.wireValue)
        put("pid", "2")
        put("cmd", "26")
        put("pidversion", "3001")
        put("IsFreePart", "0")
        put("ppage_id", "463467626,350369493,788954147")
        put("cdnBackup", "1")
        put("module", "")
        token?.takeIf(String::isNotBlank)?.let { put("token", it) }
    }
    parameters["key"] = KugouSourceKeySigner.sign(
        fileHash = normalizedHash,
        mid = context.mid,
        appId = KUGOU_APP_ID,
        userId = context.userId,
    )
    parameters["signature"] = KugouRequestSigner.sign(parameters)
    val url = "https://gateway.kugou.com/v5/url"
        .toHttpUrl()
        .newBuilder()
        .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
        .build()

    return Request.Builder()
        .url(url)
        .get()
        .kugouAndroidHeaders("trackercdn.kugou.com", context, clientTime)
        .build()
}

internal fun interface KugouPrivilegeDataSource {
    suspend fun fetch(fileHash: String): RemoteDataResult<KugouPrivilegeEvidence>
}

internal fun interface KugouSourceDataSource {
    suspend fun fetch(fileHash: String, requestedQuality: AudioQuality?): RemoteDataResult<KugouSourceEvidence>
}

internal fun interface KugouAuthenticatedSourceDataSource {
    suspend fun fetch(
        albumAudioId: String,
        albumId: String?,
        fileHash: String,
        requestedQuality: AudioQuality?,
    ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence>

    // Captured once per logical Standard quality resolution; synthetic sources may opt out.
    fun captureResolutionBinding(): KugouAuthenticatedResolutionBinding? = null

    suspend fun fetchBound(
        albumAudioId: String,
        albumId: String?,
        fileHash: String,
        requestedQuality: AudioQuality?,
        binding: KugouAuthenticatedResolutionBinding,
    ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> =
        fetch(albumAudioId, albumId, fileHash, requestedQuality)

    suspend fun fetchHydratedBound(
        lookup: KugouAudioIdentityLookup,
        fileHash: String,
        requestedQuality: AudioQuality?,
        binding: KugouAuthenticatedResolutionBinding,
    ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> =
        fetchHydrated(lookup, fileHash, requestedQuality)

    suspend fun fetchHydrated(
        lookup: KugouAudioIdentityLookup,
        fileHash: String,
        requestedQuality: AudioQuality?,
    ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> =
        KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
}

internal class KugouAuthenticatedSourceRemoteDataSource(
    private val client: KugouAuthenticatedTrackerClient,
    private val parser: KugouSourceResponseParser = KugouSourceResponseParser(),
) : KugouAuthenticatedSourceDataSource {
    override fun captureResolutionBinding(): KugouAuthenticatedResolutionBinding = client.captureResolutionBinding()

    override suspend fun fetchBound(
        albumAudioId: String,
        albumId: String?,
        fileHash: String,
        requestedQuality: AudioQuality?,
        binding: KugouAuthenticatedResolutionBinding,
    ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> = parseSource(
        client.fetch(albumAudioId, albumId, fileHash, requestedQuality, KugouTrackerBehavior.Play, binding = binding),
    )

    override suspend fun fetchHydratedBound(
        lookup: KugouAudioIdentityLookup,
        fileHash: String,
        requestedQuality: AudioQuality?,
        binding: KugouAuthenticatedResolutionBinding,
    ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> = parseSource(
        client.fetch("", lookup.knownAlbumId, fileHash, requestedQuality,
            KugouTrackerBehavior.Play, identityLookup = lookup, binding = binding),
    )

    override suspend fun fetchHydrated(
        lookup: KugouAudioIdentityLookup,
        fileHash: String,
        requestedQuality: AudioQuality?,
    ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> = parseSource(
        client.fetch(
            albumAudioId = "",
            albumId = lookup.knownAlbumId,
            fileHash = fileHash,
            requestedQuality = requestedQuality,
            behavior = KugouTrackerBehavior.Play,
            identityLookup = lookup,
        ),
    )

    override suspend fun fetch(
        albumAudioId: String,
        albumId: String?,
        fileHash: String,
        requestedQuality: AudioQuality?,
    ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> = parseSource(
        client.fetch(
            albumAudioId = albumAudioId,
            albumId = albumId,
            fileHash = fileHash,
            requestedQuality = requestedQuality,
            behavior = KugouTrackerBehavior.Play,
        ),
    )

    private fun parseSource(result: KugouAuthenticatedTrackerDataResult<String>): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> = when (result) {
        is KugouAuthenticatedTrackerDataResult.Failure -> result
        is KugouAuthenticatedTrackerDataResult.Success -> when (val parsed = parser.parse(result.value)) {
            is RemoteDataResult.Success -> KugouAuthenticatedTrackerDataResult.Success(parsed.value)
            is RemoteDataResult.Failure -> KugouAuthenticatedTrackerDataResult.Failure(
                parsed.error.toAuthenticatedTrackerFailure(),
            )
        }
    }
}

internal class KugouPrivilegeRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouPrivilegeRequestFactory,
    private val parser: KugouPrivilegeResponseParser = KugouPrivilegeResponseParser(),
    private val diagnosticParser: KugouPrivilegeDiagnosticParser = KugouPrivilegeDiagnosticParser(),
) : KugouPrivilegeDataSource {
    override suspend fun fetch(fileHash: String): RemoteDataResult<KugouPrivilegeEvidence> {
        val attempt = coroutineContext[PlaybackDiagnosticAttempt]
        val transport = httpClient.execute(requestFactory.create(fileHash))
        val result = when (transport) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> parseHttp(transport.value, parser::parse)
        }
        attempt?.let { diagnostic ->
            val http = (transport as? RemoteDataResult.Success)?.value
            val envelope = http?.body?.safeProviderStatus()
            val evidence = (result as? RemoteDataResult.Success)?.value
            val observation = http?.body?.let(diagnosticParser::parse)
            if (diagnostic.sourceKind != PlaybackDiagnosticSourceKind.RANK) {
                diagnostic.sourceKind = when (evidence?.playbackAccess) {
                    PlaybackAccess.Free -> PlaybackDiagnosticSourceKind.SEARCH_FREE
                    PlaybackAccess.VipRequired -> PlaybackDiagnosticSourceKind.SEARCH_RESTRICTED
                    else -> diagnostic.sourceKind
                }
            }
            PlaybackVipRankDiagnostics.emit(
                PlaybackDiagnosticRecords.privilege(
                    attempt = diagnostic,
                    attempted = true,
                    httpStatus = http?.statusCode,
                    providerStatus = observation?.providerStatus ?: envelope?.first,
                    providerErrorCode = observation?.providerErrorCode ?: envelope?.second,
                    access = evidence?.playbackAccess.toDiagnosticAccess(),
                    failProcess = privilegeFailProcessCategories(observation?.failProcess),
                    failureClass = (result as? RemoteDataResult.Failure)?.error.toDiagnosticFailureClass(),
                ),
            )
            if (BuildConfig.DEBUG) {
                observation?.tuples.orEmpty().forEach { tuple ->
                    PlaybackVipRankDiagnostics.emit(
                        PlaybackDiagnosticRecords.privilegeTuple(
                            attempt = diagnostic,
                            backend = PlaybackPrivilegeBackend.STANDARD,
                            quality = privilegeProviderQualityCategory(tuple.quality),
                            status = privilegeStatusCategory(tuple.status),
                            privilege = privilegeValueCategory(tuple.privilege),
                            failProcess = privilegeFailProcessTupleCategory(tuple.failProcess),
                            payType = privilegePayTypeCategory(tuple.payType),
                        ),
                    )
                }
            }
            diagnostic.privilegeEmitted = true
        }
        return result
    }

    suspend fun fetchBatch(
        fileHashes: List<String>,
    ): RemoteDataResult<Map<String, KugouPrivilegeEvidence>> {
        val normalized = fileHashes.map { it.trim().lowercase() }
        if (normalized.isEmpty() || normalized.size > 50 || normalized.distinct().size != normalized.size) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }
        val transport = httpClient.execute(requestFactory.createBatch(normalized))
        return when (transport) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> parseHttp(transport.value) { body ->
                parser.parseBatch(body, normalized)
            }
        }
    }
}

internal class KugouSourceRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouSourceRequestFactory,
    private val parser: KugouSourceResponseParser = KugouSourceResponseParser(),
) : KugouSourceDataSource {
    override suspend fun fetch(
        fileHash: String,
        requestedQuality: AudioQuality?,
    ): RemoteDataResult<KugouSourceEvidence> {
        val attempt = coroutineContext[PlaybackDiagnosticAttempt]
        attempt?.finalAttempted = true
        val request = requestFactory.create(fileHash, requestedQuality)
        val transport = httpClient.execute(request) {
            attempt?.finalNetworkStarted = true
        }
        val result = when (transport) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> parseHttp(transport.value, parser::parse)
        }
        attempt?.let { diagnostic ->
            val http = (transport as? RemoteDataResult.Success)?.value
            val envelope = http?.body?.safeProviderStatus()
            val evidence = (result as? RemoteDataResult.Success)?.value
            diagnostic.finalHttpStatus = http?.statusCode
            diagnostic.finalProviderStatus = evidence?.status ?: envelope?.first
            diagnostic.finalProviderErrorCode = evidence?.errorCode ?: evidence?.errcode ?: envelope?.second
            if (diagnostic.finalProviderErrorCode == 20028) {
                PlaybackVipRankDiagnostics.emit(
                    PlaybackDiagnosticRecords.deviceState(diagnostic, PlaybackDeviceRegisteredState.CHALLENGED),
                )
            }
        }
        return result
    }
}

private fun <T> parseHttp(
    response: KugouHttpResponse,
    parser: (String) -> RemoteDataResult<T>,
): RemoteDataResult<T> = when (response.statusCode) {
    in 200..299 -> parser(response.body)
    401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
    403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
    404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
    429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
    else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
}

private fun RemoteDataError.toAuthenticatedTrackerFailure(): KugouAuthenticatedTrackerFailure = when (this) {
    RemoteDataError.AuthRequired -> KugouAuthenticatedTrackerFailure.ReAuthRequired(
        com.wenking.samoyedmusic.feature.account.auth.AuthFailure.ReAuthRequired,
    )
    RemoteDataError.AccessDenied -> KugouAuthenticatedTrackerFailure.AccessDenied
    RemoteDataError.NotFound -> KugouAuthenticatedTrackerFailure.SourceMissing
    RemoteDataError.RateLimited -> KugouAuthenticatedTrackerFailure.RateLimited
    RemoteDataError.InvalidResponse -> KugouAuthenticatedTrackerFailure.InvalidResponse
    RemoteDataError.Network,
    RemoteDataError.Timeout,
    -> KugouAuthenticatedTrackerFailure.Transport
    is RemoteDataError.ProviderFailure -> KugouAuthenticatedTrackerFailure.ProviderFailure(code)
    is RemoteDataError.Unknown -> KugouAuthenticatedTrackerFailure.InvalidResponse
}

private fun PlaybackAccess?.toDiagnosticAccess(): PlaybackDiagnosticAccess = when (this) {
    PlaybackAccess.Free -> PlaybackDiagnosticAccess.FREE
    PlaybackAccess.VipRequired -> PlaybackDiagnosticAccess.VIP_REQUIRED
    is PlaybackAccess.Unavailable -> PlaybackDiagnosticAccess.UNAVAILABLE
    PlaybackAccess.Unresolved, null -> PlaybackDiagnosticAccess.UNRESOLVED
}

private fun RemoteDataError?.toDiagnosticFailureClass(): PlaybackDiagnosticFailureClass = when (this) {
    null -> PlaybackDiagnosticFailureClass.NONE
    RemoteDataError.AuthRequired -> PlaybackDiagnosticFailureClass.AUTH_REQUIRED
    RemoteDataError.AccessDenied -> PlaybackDiagnosticFailureClass.ACCESS_DENIED
    RemoteDataError.RateLimited -> PlaybackDiagnosticFailureClass.RATE_LIMITED
    RemoteDataError.InvalidResponse -> PlaybackDiagnosticFailureClass.INVALID_RESPONSE
    RemoteDataError.NotFound -> PlaybackDiagnosticFailureClass.SOURCE_MISSING
    RemoteDataError.Network, RemoteDataError.Timeout -> PlaybackDiagnosticFailureClass.TRANSPORT
    is RemoteDataError.ProviderFailure -> PlaybackDiagnosticFailureClass.PROVIDER
    is RemoteDataError.Unknown -> PlaybackDiagnosticFailureClass.UNKNOWN
}

private fun String.safeProviderStatus(): Pair<Int?, Int?>? = try {
    val root = JsonParser.parseString(this).takeIf { it.isJsonObject }?.asJsonObject ?: return null
    val status = root.get("status")?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()
    val error = (root.get("error_code") ?: root.get("errcode"))
        ?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()
    status to error
} catch (_: RuntimeException) {
    null
}

private fun commonParameters(
    context: KugouAnonymousContext,
    clientVersion: String,
    clientTime: String,
): LinkedHashMap<String, String> = linkedMapOf(
    "appid" to KUGOU_APP_ID,
    "clientver" to clientVersion,
    "clienttime" to clientTime,
    "mid" to context.mid,
    "dfid" to context.dfid,
    "uuid" to context.uuid,
    "userid" to context.userId,
)

private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
