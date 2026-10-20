package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestSigner
import com.wenking.samoyedmusic.data.remote.kugou.KugouTrackerBehavior
import com.wenking.samoyedmusic.data.remote.kugou.buildKugouTrackerSourceRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerClient
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal data class KugouDownloadProviderPrivilege(
    val status: Int?,
    val privilege: Int?,
    val failProcess: Int?,
    val payType: Int?,
)

internal data class KugouDownloadRenditionEvidence(
    val capability: DownloadQualityCapability,
    val providerPrivilege: KugouDownloadProviderPrivilege,
    val goods: KugouDownloadGoodsIdentity? = null,
)

/** Real, per-rendition Provider goods identity. Goods ID is NOT AlbumAudioID. */
internal data class KugouDownloadGoodsIdentity(
    val goodsId: Long?,
    val albumId: Long?,
    val albumAudioId: Long?,
)

internal data class KugouDownloadGoodsCandidate(
    val quality: AudioQuality?,
    val renditionHash: String?,
    val access: DownloadAccess,
    val identity: KugouDownloadGoodsIdentity,
)

internal data class KugouDownloadPrivilegeEvidence(
    val renditions: Map<AudioQuality, KugouDownloadRenditionEvidence>,
    /** Keep duplicate goods rows visible: one exact row is required for spending. */
    val goodsCandidates: List<KugouDownloadGoodsCandidate> = emptyList(),
) {
    val capabilities: Map<AudioQuality, DownloadQualityCapability> =
        renditions.mapValues { (_, rendition) -> rendition.capability }

    init {
        require(renditions.all { (quality, rendition) -> quality == rendition.capability.quality }) {
            "Download privilege rendition keys must match their capability quality."
        }
    }
}

internal data class KugouDownloadSourceEvidence(
    val status: Int,
    val errcode: Int?,
    val errorCode: Int?,
    val error: String?,
    val urls: List<String>,
    val backupUrls: List<String>,
    val extName: String?,
    val timeLength: Long?,
    val bitRate: Int?,
    val fileSize: Long?,
    val hash: String?,
    val privilegeStatus: Int?,
    val qualityMarker: String?,
    val failProcess: List<String>,
    val isHashBackup: Int?,
)

internal fun interface KugouDownloadPrivilegeDataSource {
    suspend fun fetch(fileHash: String): RemoteDataResult<KugouDownloadPrivilegeEvidence>
}

internal fun interface KugouDownloadSourceDataSource {
    suspend fun fetch(fileHash: String, requestedQuality: AudioQuality): RemoteDataResult<KugouDownloadSourceEvidence>
}

internal class KugouDownloadPrivilegeRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(fileHash: String): Request {
        val normalizedHash = fileHash.trim().lowercase().takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("Download privilege FileHash must be nonblank.")
        val clientTime = clockSeconds().toString()
        val body = gson.toJson(
            DownloadPrivilegeRequestBody(
                appid = KUGOU_APP_ID.toInt(),
                areaCode = 1,
                behavior = "download",
                clientver = KUGOU_CLIENT_VERSION.toInt(),
                needHashOffset = 1,
                relate = 1,
                supportVerify = 1,
                resource = listOf(
                    DownloadPrivilegeRequestResource(
                        type = "audio",
                        pageId = 0,
                        hash = normalizedHash,
                        albumId = 0,
                    ),
                ),
                qualities = PROVIDER_QUALITIES,
            ),
        )
        val parameters = downloadCommonParameters(context, KUGOU_CLIENT_VERSION, clientTime)
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = "https://gateway.kugou.com/v2/get_res_privilege/lite"
            .toHttpUrl()
            .newBuilder()
            .apply { parameters.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .kugouAndroidHeaders("media.store.kugou.com", context, clientTime)
            .build()
    }
}

internal class KugouDownloadSourceRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(fileHash: String, requestedQuality: AudioQuality): Request =
        buildKugouTrackerSourceRequest(
            context = context,
            token = null,
            fileHash = fileHash,
            requestedQuality = requestedQuality,
            behavior = KugouTrackerBehavior.Download,
            clockSeconds = clockSeconds,
        )
}

internal class KugouDownloadPrivilegeRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouDownloadPrivilegeRequestFactory,
    private val parser: KugouDownloadPrivilegeResponseParser = KugouDownloadPrivilegeResponseParser(),
) : KugouDownloadPrivilegeDataSource {
    override suspend fun fetch(fileHash: String): RemoteDataResult<KugouDownloadPrivilegeEvidence> =
        when (val transport = httpClient.execute(requestFactory.create(fileHash))) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> parseDownloadHttp(transport.value, parser::parse)
        }
}

internal class KugouDownloadSourceRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouDownloadSourceRequestFactory,
    private val parser: KugouDownloadSourceResponseParser = KugouDownloadSourceResponseParser(),
) : KugouDownloadSourceDataSource {
    override suspend fun fetch(
        fileHash: String,
        requestedQuality: AudioQuality,
    ): RemoteDataResult<KugouDownloadSourceEvidence> =
        when (val transport = httpClient.execute(requestFactory.create(fileHash, requestedQuality))) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> parseDownloadHttp(transport.value, parser::parse)
        }
}

internal fun interface KugouAuthenticatedDownloadSourceDataSource {
    suspend fun fetch(
        albumAudioId: String,
        fileHash: String,
        requestedQuality: AudioQuality,
    ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence>

    suspend fun fetchWithIdentity(
        fileHash: String,
        requestedQuality: AudioQuality,
        identityLookup: KugouAudioIdentityLookup,
    ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
        KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
}

internal class KugouAuthenticatedDownloadSourceRemoteDataSource(
    private val client: KugouAuthenticatedTrackerClient,
    private val parser: KugouDownloadSourceResponseParser = KugouDownloadSourceResponseParser(),
) : KugouAuthenticatedDownloadSourceDataSource {
    override suspend fun fetch(
        albumAudioId: String,
        fileHash: String,
        requestedQuality: AudioQuality,
    ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
        fetchInternal(albumAudioId, fileHash, requestedQuality, identityLookup = null)

    override suspend fun fetchWithIdentity(
        fileHash: String,
        requestedQuality: AudioQuality,
        identityLookup: KugouAudioIdentityLookup,
    ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
        fetchInternal("", fileHash, requestedQuality, identityLookup)

    private suspend fun fetchInternal(
        albumAudioId: String,
        fileHash: String,
        requestedQuality: AudioQuality,
        identityLookup: KugouAudioIdentityLookup?,
    ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> = when (
        val result = client.fetch(
            albumAudioId = albumAudioId,
            albumId = null,
            fileHash = fileHash,
            requestedQuality = requestedQuality,
            behavior = KugouTrackerBehavior.Download,
            identityLookup = identityLookup,
        )
    ) {
        is KugouAuthenticatedTrackerDataResult.Failure -> result
        is KugouAuthenticatedTrackerDataResult.Success -> when (val parsed = parser.parse(result.value)) {
            is RemoteDataResult.Success -> KugouAuthenticatedTrackerDataResult.Success(parsed.value)
            is RemoteDataResult.Failure -> KugouAuthenticatedTrackerDataResult.Failure(
                parsed.error.toDownloadAuthenticatedTrackerFailure(),
            )
        }
    }
}

private fun RemoteDataError.toDownloadAuthenticatedTrackerFailure(): KugouAuthenticatedTrackerFailure = when (this) {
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

internal class KugouDownloadPrivilegeResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<KugouDownloadPrivilegeEvidence> {
        val envelope = parseJson(body, DownloadPrivilegeEnvelopeDto::class.java)
            ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val errorCode = envelope.errorCode ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        if (errorCode != 0) {
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(errorCode, envelope.errorMessage?.takeIf(String::isNotBlank)),
            )
        }
        if (envelope.status != 1) return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val resource = envelope.data?.singleOrNull()
            ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val renditions = linkedMapOf<AudioQuality, KugouDownloadRenditionEvidence>()
        addRenditionEvidence(
            destination = renditions,
            providerQuality = resource.quality,
            hash = resource.hash,
            providerPrivilege = KugouDownloadProviderPrivilege(
                status = resource.status,
                privilege = resource.privilege,
                failProcess = resource.failProcess,
                payType = resource.payType,
            ),
        )
        resource.relateGoods.orEmpty().forEach { good ->
            addRenditionEvidence(
                destination = renditions,
                providerQuality = good.quality,
                hash = good.hash,
                goods = KugouDownloadGoodsIdentity(good.id, good.albumId, good.albumAudioId),
                providerPrivilege = KugouDownloadProviderPrivilege(
                    status = good.status,
                    privilege = good.privilege,
                    failProcess = good.failProcess,
                    payType = good.payType,
                ),
            )
        }
        return RemoteDataResult.Success(
            KugouDownloadPrivilegeEvidence(
                renditions = renditions,
                goodsCandidates = resource.relateGoods.orEmpty().map { good ->
                    KugouDownloadGoodsCandidate(
                        quality = downloadProviderQuality(good.quality),
                        renditionHash = good.hash?.trim()?.lowercase(),
                        access = mapDownloadAccess(good.status, good.privilege, good.failProcess, good.payType),
                        identity = KugouDownloadGoodsIdentity(good.id, good.albumId, good.albumAudioId),
                    )
                },
            ),
        )
    }

    private fun <T> parseJson(body: String, type: Class<T>): T? = try {
        gson.fromJson(body, type)
    } catch (_: JsonParseException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

internal class KugouDownloadSourceResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<KugouDownloadSourceEvidence> {
        val dto = try {
            gson.fromJson(body, DownloadSourceEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            null
        } catch (_: RuntimeException) {
            null
        } ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val status = dto.status ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        return RemoteDataResult.Success(
            KugouDownloadSourceEvidence(
                status = status,
                errcode = dto.errcode,
                errorCode = dto.errorCode,
                error = dto.error?.takeIf(String::isNotBlank),
                urls = dto.url.orEmpty(),
                backupUrls = dto.backupUrl.orEmpty() + dto.backupUrlSnake.orEmpty(),
                extName = dto.extName,
                timeLength = dto.timeLength,
                bitRate = dto.bitRate,
                fileSize = dto.fileSize,
                hash = dto.hash,
                privilegeStatus = dto.privilegeStatus,
                qualityMarker = dto.q,
                failProcess = dto.failProcess.orEmpty(),
                isHashBackup = dto.isHashBackup,
            ),
        )
    }
}

internal fun mapDownloadAccess(
    status: Int?,
    privilege: Int?,
    failProcess: Int?,
    payType: Int?,
): DownloadAccess = when {
    status == null || privilege == null || failProcess == null || payType == null -> DownloadAccess.Unresolved
    status == 1 && privilege == 0 && failProcess == 0 && payType == 0 -> DownloadAccess.Free
    status == 0 && privilege == 10 && failProcess == 4 && payType == 3 -> DownloadAccess.VipRequired
    else -> DownloadAccess.Unavailable()
}

internal fun AudioQuality.toDownloadProviderQuality(): String? = when (this) {
    AudioQuality.Standard -> "128"
    AudioQuality.HighQuality -> "320"
    AudioQuality.SuperQuality -> "flac"
    AudioQuality.HiRes -> "high"
    AudioQuality.Unknown -> null
}

internal fun downloadProviderQuality(value: String?): AudioQuality? = when (value?.trim()?.lowercase()) {
    "128" -> AudioQuality.Standard
    "320" -> AudioQuality.HighQuality
    "flac" -> AudioQuality.SuperQuality
    "high" -> AudioQuality.HiRes
    else -> null
}

private fun addRenditionEvidence(
    destination: MutableMap<AudioQuality, KugouDownloadRenditionEvidence>,
    providerQuality: String?,
    hash: String?,
    providerPrivilege: KugouDownloadProviderPrivilege,
    goods: KugouDownloadGoodsIdentity? = null,
) {
    val quality = downloadProviderQuality(providerQuality) ?: return
    val normalizedHash = hash?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: return
    destination[quality] = KugouDownloadRenditionEvidence(
        capability = DownloadQualityCapability(
            quality = quality,
            providerRenditionHash = normalizedHash,
            access = mapDownloadAccess(
                providerPrivilege.status,
                providerPrivilege.privilege,
                providerPrivilege.failProcess,
                providerPrivilege.payType,
            ),
        ),
        providerPrivilege = providerPrivilege,
        goods = goods,
    )
}

private fun <T> parseDownloadHttp(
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

private fun downloadCommonParameters(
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

private data class DownloadPrivilegeRequestBody(
    val appid: Int,
    @SerializedName("area_code") val areaCode: Int,
    val behavior: String,
    val clientver: Int,
    @SerializedName("need_hash_offset") val needHashOffset: Int,
    val relate: Int,
    @SerializedName("support_verify") val supportVerify: Int,
    val resource: List<DownloadPrivilegeRequestResource>,
    val qualities: List<String>,
)

private data class DownloadPrivilegeRequestResource(
    val type: String,
    @SerializedName("page_id") val pageId: Int,
    val hash: String,
    @SerializedName("album_id") val albumId: Int,
)

private data class DownloadPrivilegeEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: List<DownloadPrivilegeResourceDto>?,
)

private data class DownloadPrivilegeResourceDto(
    val hash: String?,
    val quality: String?,
    val status: Int?,
    val privilege: Int?,
    @SerializedName("fail_process") val failProcess: Int?,
    @SerializedName("pay_type") val payType: Int?,
    @SerializedName("relate_goods") val relateGoods: List<DownloadPrivilegeGoodDto>?,
)

private data class DownloadPrivilegeGoodDto(
    val id: Long?,
    @SerializedName("album_id") val albumId: Long?,
    @SerializedName("album_audio_id") val albumAudioId: Long?,
    val quality: String?,
    val hash: String?,
    val status: Int?,
    val privilege: Int?,
    @SerializedName("fail_process") val failProcess: Int?,
    @SerializedName("pay_type") val payType: Int?,
)

private data class DownloadSourceEnvelopeDto(
    val status: Int?,
    val errcode: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    val error: String?,
    val url: List<String>?,
    val backupUrl: List<String>?,
    @SerializedName("backup_url") val backupUrlSnake: List<String>?,
    val extName: String?,
    val timeLength: Long?,
    val bitRate: Int?,
    val fileSize: Long?,
    val hash: String?,
    @SerializedName("priv_status") val privilegeStatus: Int?,
    val q: String?,
    @SerializedName("fail_process") val failProcess: List<String>?,
    @SerializedName("is_hash_backup") val isHashBackup: Int?,
)

private val PROVIDER_QUALITIES = listOf("128", "320", "flac", "high")
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
