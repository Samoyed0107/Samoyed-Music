package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata

internal data class KugouPrivilegeRequestBody(
    val appid: Int,
    @SerializedName("area_code") val areaCode: Int,
    val behavior: String,
    val clientver: Int,
    @SerializedName("need_hash_offset") val needHashOffset: Int,
    val relate: Int,
    @SerializedName("support_verify") val supportVerify: Int,
    val resource: List<KugouPrivilegeRequestResource>,
    val qualities: List<String>,
)

internal data class KugouPrivilegeRequestResource(
    val type: String,
    @SerializedName("page_id") val pageId: Int,
    val hash: String,
    @SerializedName("album_id") val albumId: Int,
)

internal data class KugouPrivilegeEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: List<KugouPrivilegeResourceDto>?,
)

internal data class KugouPrivilegeResourceDto(
    val hash: String?,
    val quality: String?,
    val status: Int?,
    val privilege: Int?,
    @SerializedName("fail_process") val failProcess: Int?,
    @SerializedName("pay_type") val payType: Int?,
    @SerializedName("relate_goods") val relateGoods: List<KugouPrivilegeGoodDto>?,
    val info: KugouPrivilegeRenditionInfoDto? = null,
)

internal data class KugouPrivilegeGoodDto(
    val quality: String?,
    val hash: String?,
    val status: Int?,
    val privilege: Int?,
    @SerializedName("fail_process") val failProcess: Int?,
    @SerializedName("pay_type") val payType: Int?,
    val info: KugouPrivilegeRenditionInfoDto? = null,
)

internal data class KugouPrivilegeRenditionInfoDto(
    val filesize: Long?,
    val duration: Long?,
    val bitrate: Int?,
)

internal data class KugouPrivilegeEvidence(
    val playbackAccess: PlaybackAccess,
    val qualityHashes: Map<AudioQuality, String>,
    val qualityPlaybackAccesses: List<KugouQualityPlaybackAccessEvidence> = emptyList(),
    val topRenditionEvidence: KugouQualityPlaybackAccessEvidence? = null,
    val writeMetadataByQuality: Map<AudioQuality, RemoteFavoriteWriteMetadata> = emptyMap(),
)

internal data class KugouQualityPlaybackAccessEvidence(
    val quality: AudioQuality,
    val playbackAccess: PlaybackAccess,
    val hash: String? = null,
)

internal fun KugouPrivilegeEvidence.effectivePlaybackAccess(requestedQuality: AudioQuality?): PlaybackAccess =
    requestedQuality
        ?.let { quality -> qualityPlaybackAccesses.firstOrNull { it.quality == quality }?.playbackAccess }
        ?: playbackAccess

internal data class KugouPrivilegeDiagnosticTuple(
    val quality: String?,
    val status: Int?,
    val privilege: Int?,
    val failProcess: Int?,
    val payType: Int?,
)

internal data class KugouPrivilegeDiagnosticObservation(
    val providerStatus: Int?,
    val providerErrorCode: Int?,
    val failProcess: Int?,
    val tuples: List<KugouPrivilegeDiagnosticTuple> = emptyList(),
)

internal class KugouPrivilegeDiagnosticParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): KugouPrivilegeDiagnosticObservation? {
        val envelope = parseJson(gson, body, KugouPrivilegeEnvelopeDto::class.java) ?: return null
        val resource = envelope.data?.singleOrNull()
        val tuples = buildList {
            resource?.let { top ->
                add(
                    KugouPrivilegeDiagnosticTuple(
                        quality = top.quality,
                        status = top.status,
                        privilege = top.privilege,
                        failProcess = top.failProcess,
                        payType = top.payType,
                    ),
                )
                top.relateGoods.orEmpty().forEach { child ->
                    add(
                        KugouPrivilegeDiagnosticTuple(
                            quality = child.quality,
                            status = child.status,
                            privilege = child.privilege,
                            failProcess = child.failProcess,
                            payType = child.payType,
                        ),
                    )
                }
            }
        }
        return KugouPrivilegeDiagnosticObservation(
            providerStatus = envelope.status,
            providerErrorCode = envelope.errorCode,
            failProcess = resource?.failProcess,
            tuples = tuples,
        )
    }
}

internal class KugouPrivilegeResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<KugouPrivilegeEvidence> {
        val envelope = when (val decoded = parseEnvelope(body)) {
            is RemoteDataResult.Failure -> return decoded
            is RemoteDataResult.Success -> decoded.value
        }
        val resource = envelope.data?.singleOrNull() ?: return invalidPrivilege()
        return RemoteDataResult.Success(resource.toPrivilegeEvidence())
    }

    fun parseBatch(
        body: String,
        expectedBaseHashes: List<String>,
    ): RemoteDataResult<Map<String, KugouPrivilegeEvidence>> {
        val expected = expectedBaseHashes.mapNotNull(::normalizedRenditionHash)
        if (
            expected.isEmpty() ||
            expected.size != expectedBaseHashes.size ||
            expected.distinct().size != expected.size
        ) return invalidPrivilege()

        val envelope = when (val decoded = parseEnvelope(body)) {
            is RemoteDataResult.Failure -> return decoded
            is RemoteDataResult.Success -> decoded.value
        }
        val resources = envelope.data ?: return invalidPrivilege()
        if (resources.size != expected.size) return invalidPrivilege()
        val expectedSet = expected.toSet()
        val mapped = linkedMapOf<String, KugouPrivilegeEvidence>()
        resources.forEach { resource ->
            val baseHash = normalizedRenditionHash(resource.hash) ?: return invalidPrivilege()
            if (baseHash !in expectedSet || mapped.containsKey(baseHash)) return invalidPrivilege()
            mapped[baseHash] = resource.toPrivilegeEvidence()
        }
        if (mapped.keys != expectedSet) return invalidPrivilege()
        return RemoteDataResult.Success(mapped)
    }

    private fun parseEnvelope(body: String): RemoteDataResult<KugouPrivilegeEnvelopeDto> {
        val envelope = parseJson(gson, body, KugouPrivilegeEnvelopeDto::class.java)
            ?: return invalidPrivilege()
        val errorCode = envelope.errorCode ?: return invalidPrivilege()
        if (errorCode != 0) {
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(errorCode, envelope.errorMessage?.takeIf(String::isNotBlank)),
            )
        }
        if (envelope.status != 1) return invalidPrivilege()
        return RemoteDataResult.Success(envelope)
    }

    private fun KugouPrivilegeResourceDto.toPrivilegeEvidence(): KugouPrivilegeEvidence {
        val access = mapPlaybackAccess(status, privilege, failProcess, payType)
        val qualityHashes = linkedMapOf<AudioQuality, String>()
        val qualityPlaybackAccesses = relateGoods.orEmpty().mapNotNull { good ->
            addQualityHash(qualityHashes, good.quality, good.hash)
            val tier = kugouAudioQuality(good.quality) ?: return@mapNotNull null
            KugouQualityPlaybackAccessEvidence(
                quality = tier,
                playbackAccess = mapPlaybackAccess(good.status, good.privilege, good.failProcess, good.payType),
                hash = normalizedRenditionHash(good.hash),
            )
        }
        addQualityHash(qualityHashes, quality, hash)
        val direct = listOf(Triple(quality, hash, info))
        val related = relateGoods.orEmpty().map { good ->
            Triple(good.quality, good.hash, good.info)
        }
        val writeMetadata = (direct + related)
            .mapNotNull { (qualityName, providerHash, renditionInfo) ->
                val tier = kugouAudioQuality(qualityName) ?: return@mapNotNull null
                val normalizedHash = providerHash?.trim()?.lowercase()
                    ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) } ?: return@mapNotNull null
                val duration = renditionInfo?.duration?.takeIf { it in 1L..86_400_000L }
                    ?: return@mapNotNull null
                val size = renditionInfo.filesize?.takeIf { it > 0L } ?: return@mapNotNull null
                val bitrate = renditionInfo.bitrate?.takeIf { it in 1..10_000_000 }
                    ?: return@mapNotNull null
                tier to RemoteFavoriteWriteMetadata(
                    providerHash = normalizedHash,
                    timelenMs = duration,
                    sizeBytes = size,
                    providerBitrate = bitrate,
                )
            }.groupBy({ it.first }, { it.second })
            .mapNotNull { (tier, candidates) ->
                // Multiple candidates for one tier are only safe if identical.
                candidates.distinct().singleOrNull()?.let { tier to it }
            }.toMap()
        return KugouPrivilegeEvidence(
            playbackAccess = access,
            qualityHashes = qualityHashes,
            qualityPlaybackAccesses = qualityPlaybackAccesses,
            topRenditionEvidence = kugouAudioQuality(quality)?.let { tier ->
                KugouQualityPlaybackAccessEvidence(tier, access, normalizedRenditionHash(hash))
            },
            writeMetadataByQuality = writeMetadata,
        )
    }

    private fun invalidPrivilege(): RemoteDataResult.Failure =
        RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
}

internal fun mapPlaybackAccess(
    status: Int?,
    privilege: Int?,
    failProcess: Int?,
    payType: Int?,
): PlaybackAccess = when {
    status == 1 && privilege == 0 && failProcess == 0 && payType == 0 -> PlaybackAccess.Free
    status == 0 && privilege == 10 && failProcess == 12 && (payType == 1 || payType == 3) -> PlaybackAccess.VipRequired
    else -> PlaybackAccess.Unresolved
}

internal data class KugouSourceEnvelopeDto(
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
    @SerializedName("hash_offset") val hashOffset: JsonElement?,
)

internal data class KugouSourceEvidence(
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
    val hasHashOffset: Boolean = false,
)

internal class KugouSourceResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<KugouSourceEvidence> {
        val dto = parseJson(gson, body, KugouSourceEnvelopeDto::class.java)
            ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val status = dto.status ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        return RemoteDataResult.Success(
            KugouSourceEvidence(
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
                hasHashOffset = dto.hashOffset?.let { offset ->
                    !offset.isJsonNull && (!offset.isJsonObject || offset.asJsonObject.size() > 0)
                } == true,
            ),
        )
    }
}

private fun addQualityHash(
    destination: MutableMap<AudioQuality, String>,
    providerQuality: String?,
    hash: String?,
) {
    val quality = kugouAudioQuality(providerQuality) ?: return
    val normalizedHash = normalizedRenditionHash(hash) ?: return
    destination.putIfAbsent(quality, normalizedHash)
}

internal fun normalizedRenditionHash(hash: String?): String? =
    hash?.trim()?.lowercase()?.takeIf(String::isNotEmpty)

private fun <T> parseJson(gson: Gson, body: String, type: Class<T>): T? = try {
    gson.fromJson(body, type)
} catch (_: JsonParseException) {
    null
} catch (_: RuntimeException) {
    null
}
