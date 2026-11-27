package com.wenking.samoyedmusic.data.remote.kugou.download

import android.util.Log
import com.wenking.samoyedmusic.BuildConfig
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityRepository
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.data.remote.kugou.auth.standardDownloadPrivilegeRequest
import com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.purchased.KugouPurchasedPlaybackEvidenceSource
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedContentEvidence
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedDownloadEvidenceSource
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedDownloadProbe
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceResult
import com.wenking.samoyedmusic.feature.account.purchased.matchesDownloadProbe
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import java.io.StringReader
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

internal data class StandardDownloadPrivilegeSnapshot(
    val evidence: KugouDownloadPrivilegeEvidence,
    val context: AuthenticatedRequestContext,
    val vipType: Int? = null,
)

internal interface StandardDownloadPrivilegeAuthority {
    suspend fun fetch(query: DownloadCapabilityQuery): RemoteDataResult<StandardDownloadPrivilegeSnapshot>
    fun isCurrent(snapshot: StandardDownloadPrivilegeSnapshot): Boolean
}

/** Coroutine-local Standard download privilege lease. It stores no URL or credential and
 * is valid only for one canonical Song/base hash and one picker operation generation. */
internal class StandardDownloadVerificationContext(
    private val query: DownloadCapabilityQuery,
    val operationGeneration: Long,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<StandardDownloadVerificationContext>

    private val mutex = Mutex()
    private var cached: StandardDownloadPrivilegeSnapshot? = null

    suspend fun fetch(
        authority: StandardDownloadPrivilegeAuthority,
        requested: DownloadCapabilityQuery,
    ): RemoteDataResult<StandardDownloadPrivilegeSnapshot> {
        if (!matches(requested)) return authority.fetch(requested)
        return mutex.withLock {
            cached?.takeIf(authority::isCurrent)?.let { return@withLock RemoteDataResult.Success(it) }
            when (val fresh = authority.fetch(requested)) {
                is RemoteDataResult.Failure -> fresh
                is RemoteDataResult.Success -> {
                    if (authority.isCurrent(fresh.value)) cached = fresh.value
                    fresh
                }
            }
        }
    }

    private fun matches(other: DownloadCapabilityQuery): Boolean =
        query.songRef == other.songRef && query.providerContentHash == other.providerContentHash
}

/** A short-lived result lease, never a credential or entitlement cache. */
internal class KugouStandardDownloadPrivilegeAuthority(
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
    private val invalidateUnauthorized: (AuthenticatedRequestContext) -> Unit = {},
    private val purchasedEvidenceSource: PurchasedDownloadEvidenceSource? = null,
) : StandardDownloadPrivilegeAuthority {
    constructor(runtime: ProductionAuthRuntime) : this(
        { runtime.authenticatedRequestContext },
        { runtime.isCurrent(it) && runtime.isCurrentSessionGeneration(it.sessionGeneration) },
        { runtime.invalidateProviderSessionIfCurrent(it, ProviderSessionInvalidation.Revoked) },
        KugouPurchasedPlaybackEvidenceSource(runtime),
    )

    override fun isCurrent(snapshot: StandardDownloadPrivilegeSnapshot): Boolean = isContextCurrent(snapshot.context)

    override suspend fun fetch(query: DownloadCapabilityQuery): RemoteDataResult<StandardDownloadPrivilegeSnapshot> {
        return try {
            fetchCurrent(query)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }
    }

    private suspend fun fetchCurrent(query: DownloadCapabilityQuery): RemoteDataResult<StandardDownloadPrivilegeSnapshot> {
        fun invalid() = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        fun authRequired() = RemoteDataResult.Failure(RemoteDataError.AuthRequired)
        coroutineContext.ensureActive()
        val diagnosticId = coroutineContext[StandardDownloadVerificationContext]?.operationGeneration
        val context = currentContext()?.takeIf {
            it.sessionNamespace == KugouSessionNamespace.STANDARD && it.sessionGeneration.namespace == KugouSessionNamespace.STANDARD &&
                it.provider == AccountProvider.KUGOU && it.accountIdentity.provider == AccountProvider.KUGOU && isContextCurrent(it)
        } ?: return authRequired()
        val songRef = query.songRef ?: return invalid()
        if (!query.providerContentHash.matches(Regex("[0-9a-f]{32}"))) return invalid()
        val lookup = KugouAudioIdentityLookup(songRef.nativeId, query.providerContentHash, null)
        val identity = when (val result = KugouAudioIdentityRepository().hydrate(lookup, context, isContextCurrent)) {
            is KugouAuthenticatedTrackerDataResult.Success -> result.value
            is KugouAuthenticatedTrackerDataResult.Failure -> {
                if (result.failure == KugouAuthenticatedTrackerFailure.HydrationUnauthorized) invalidateUnauthorized(context)
                return RemoteDataResult.Failure(when (result.failure) {
                    KugouAuthenticatedTrackerFailure.Transport -> RemoteDataError.Network
                    KugouAuthenticatedTrackerFailure.RateLimited -> RemoteDataError.RateLimited
                    KugouAuthenticatedTrackerFailure.InvalidResponse -> RemoteDataError.InvalidResponse
                    else -> RemoteDataError.AuthRequired
                })
            }
        }
        val albumId = identity.albumId ?: "0"
        diagnosticId?.let { FourIssuePadDiagnostics.standardDownloadStage(it, "D2", result = "SUCCESS", requestCount = 1) }
        suspend fun execute(request: AuthenticatedRequest): RemoteDataResult<AuthenticatedResponse> {
            coroutineContext.ensureActive()
            if (!isContextCurrent(context)) return authRequired()
            val response = context.executor.execute(request)
            coroutineContext.ensureActive()
            if (!isContextCurrent(context)) return authRequired()
            return when (response.statusCode) {
                in 200..299 -> RemoteDataResult.Success(response)
                401 -> { invalidateUnauthorized(context); authRequired() }
                AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> authRequired()
                403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
                429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
                599 -> RemoteDataResult.Failure(RemoteDataError.Network)
                else -> RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            }
        }
        val profile = when (val result = execute(KugouProfileProtocol.logicalReadRequest())) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> strictDownloadAuthorityObject(result.value.body) ?: return invalid()
        }
        if (profile.strictInt("status") != 1 || profile.has("error_code") && profile.strictInt("error_code") != 0 ||
            profile.has("errcode") && profile.strictInt("errcode") != 0
        ) return invalid()
        val data = profile.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: return invalid()
        if (data.has("userid") && data.get("userid").asString != context.accountIdentity.nativeUserId) return invalid()
        val vip = data.strictInt("vip_type")?.takeIf { it >= 0 } ?: return invalid()
        diagnosticId?.let { FourIssuePadDiagnostics.standardDownloadStage(it, "D3", result = "SUCCESS", requestCount = 2) }
        val response = when (val result = execute(standardDownloadPrivilegeRequest(
            query.providerContentHash, albumId, identity.albumAudioId, vip,
        ))) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        val root = strictDownloadAuthorityObject(response.body) ?: return invalid()
        if (root.strictInt("status") != 1 || root.strictInt("error_code") != 0) return invalid()
        if (root.has("userid") && root.get("userid").asString != context.accountIdentity.nativeUserId) return invalid()
        val userInfo = root.get("userinfo")?.takeIf { it.isJsonObject }?.asJsonObject ?: return invalid()
        if (userInfo.has("userid") &&
            userInfo.get("userid").asString != context.accountIdentity.nativeUserId) return invalid()
        val resource = runCatching { root.getAsJsonArray("data").single().asJsonObject }.getOrNull() ?: return invalid()
        // Resource identities are Provider values hydrated in this same current context.
        val resourceAlbumId = resource.get("album_id")?.asString
        if (resource.get("hash")?.asString?.equals(query.providerContentHash, true) != true ||
            (albumId != "0" && resourceAlbumId != null && resourceAlbumId != "0" && resourceAlbumId != albumId) ||
            resource.get("album_audio_id")?.asString != identity.albumAudioId ||
            downloadProviderQuality(resource.get("quality")?.asString) != AudioQuality.Standard
        ) return invalid()
        val rows = listOf(resource) + runCatching {
            resource.getAsJsonArray("relate_goods")?.map { it.asJsonObject }.orEmpty()
        }.getOrElse { return invalid() }
        val seen = mutableMapOf<AudioQuality, Pair<String, List<Int>>>()
        for (row in rows) {
            val quality = downloadProviderQuality(row.get("quality")?.asString) ?: continue
            val hash = row.get("hash")?.asString?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{32}")) } ?: return invalid()
            val tuple = listOf("status", "privilege", "fail_process", "pay_type").map { row.strictInt(it) ?: return invalid() }
            val rowAlbumId = if (row.has("album_id")) row.get("album_id").asString else null
            if (albumId != "0" && rowAlbumId != null && rowAlbumId != "0" && rowAlbumId != albumId ||
                row.has("album_audio_id") && row.get("album_audio_id").asString != identity.albumAudioId
            ) return invalid()
            val previous = seen.put(quality, hash to tuple)
            if (previous != null && previous != (hash to tuple)) return invalid()
        }
        val parsed = when (val result = KugouDownloadPrivilegeResponseParser().parse(response.body)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        // The anonymous parser intentionally treats 0/8/4/3 as unavailable.  Only a
        // fully validated CURRENT Standard VIP response may carry this exact raw
        // candidate forward for source-side verification; this is not authorization.
        // A successful exact authenticated source is still required to admit it.
        val standard = parsed.renditions[AudioQuality.Standard]
        val withStandard = if (vip > 0 && standard != null &&
            standard.providerPrivilege == KugouDownloadProviderPrivilege(0, 8, 4, 3) &&
            standard.capability.access is DownloadAccess.Unavailable
        ) {
            parsed.copy(renditions = parsed.renditions + (AudioQuality.Standard to standard.copy(
                capability = standard.capability.copy(access = DownloadAccess.VipRequired),
            )))
        } else parsed
        // Preserve all raw tuples/goods. Only this current-account, profile-verified
        // snapshot may admit a read-only exact source probe. No global parser overlay.
        val interpreted = if (vip > 0) withStandard.copy(renditions = withStandard.renditions.mapValues { (quality, rendition) ->
            if (rendition.providerPrivilege == KugouDownloadProviderPrivilege(2, 10, 0, 0) &&
                rendition.capability.access is DownloadAccess.Unavailable &&
                rendition.capability.providerRenditionHash.matches(Regex("[0-9a-f]{32}")) &&
                (quality == AudioQuality.Standard || rendition.goods?.let { goods ->
                    goods.goodsId != null && goods.goodsId > 0 &&
                        (albumId == "0" || goods.albumId == null || goods.albumId == 0L || goods.albumId.toString() == albumId) &&
                        goods.albumAudioId?.toString() == identity.albumAudioId
                } == true)
            ) rendition.copy(capability = rendition.capability.copy(access = DownloadAccess.ExactSourceCandidate))
            else rendition
        }) else withStandard

        if (BuildConfig.DEBUG) {
            for ((quality, rendition) in interpreted.renditions) {
                val tuple = rendition.providerPrivilege
                runCatching {
                    Log.d(
                        "FourIssuePadDiag",
                        "event=STANDARD_DOWNLOAD_AUTHORITY " +
                            "quality=${quality.name} " +
                            "status=${tuple.status} " +
                            "privilege=${tuple.privilege} " +
                            "fail_process=${tuple.failProcess} " +
                            "pay_type=${tuple.payType} " +
                            "access=${when (rendition.capability.access) {
                                DownloadAccess.Free -> "FREE"
                                DownloadAccess.VipRequired -> "VIP_REQUIRED"
                                DownloadAccess.AuthRequired -> "AUTH_REQUIRED"
                                DownloadAccess.ExactSourceCandidate -> "EXACT_SOURCE_CANDIDATE"
                                DownloadAccess.Unresolved -> "UNRESOLVED"
                                is DownloadAccess.Unavailable -> "UNAVAILABLE"
                            }} " +
                            "vip_positive=${vip > 0} " +
                            "purchased_source_present=${purchasedEvidenceSource != null}",
                    )
                }
            }
            runCatching {
                Log.d(
                    "FourIssuePadDiag",
                    "event=STANDARD_PURCHASE_OVERLAY_GATE " +
                        "vip_positive=${vip > 0} " +
                        "purchased_source_present=${purchasedEvidenceSource != null} " +
                        "overlay_entered=${purchasedEvidenceSource != null}",
                )
            }
        }

        val purchaseAware = if (purchasedEvidenceSource != null) {
            val albumAudioId = identity.albumAudioId.toLongOrNull()?.takeIf { it > 0L } ?: return invalid()
            val currentAlbumId = if (albumId == "0") null
            else albumId.toLongOrNull()?.takeIf { it > 0L } ?: return invalid()
            val updated = interpreted.renditions.toMutableMap()
            for ((quality, rendition) in interpreted.renditions) {
                val purchasedCandidateTuple =
                    rendition.providerPrivilege == KugouDownloadProviderPrivilege(0, 2, 4, 1) ||
                        rendition.providerPrivilege == KugouDownloadProviderPrivilege(4, 10, 0, 0)
                if (!purchasedCandidateTuple ||
                    rendition.capability.access !is DownloadAccess.Unavailable ||
                    !rendition.capability.providerRenditionHash.matches(Regex("[0-9a-f]{32}")) ||
                    (quality != AudioQuality.Standard && rendition.goods?.let { goods ->
                        val albumMatches = if (currentAlbumId != null) {
                            goods.albumId == currentAlbumId
                        } else {
                            goods.albumId == null || goods.albumId == 0L
                        }
                        goods.goodsId != null && goods.goodsId > 0 &&
                            albumMatches &&
                            goods.albumAudioId == albumAudioId
                    } != true)
                ) {
                    continue
                }

                val probe = PurchasedDownloadProbe(
                    albumAudioId = albumAudioId,
                    albumId = currentAlbumId,
                    requestedQuality = quality,
                    providerContentHash = rendition.capability.providerRenditionHash,
                )
                val purchased = purchasedEvidenceSource.lookup(context, probe)
                coroutineContext.ensureActive()
                if (!isContextCurrent(context)) return authRequired()
                when (purchased) {
                    PurchasedPlaybackEvidenceResult.Stale -> return authRequired()
                    is PurchasedPlaybackEvidenceResult.Unavailable -> Unit
                    PurchasedPlaybackEvidenceResult.InvalidIdentity ->
                        return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                    is PurchasedPlaybackEvidenceResult.Current -> {
                        if (purchased.evidence.matchesDownloadProbe(
                                context,
                                probe,
                                KugouSessionNamespace.STANDARD,
                            )
                        ) {
                            updated[quality] = rendition.copy(
                                capability = rendition.capability.copy(
                                    access = DownloadAccess.ExactSourceCandidate,
                                ),
                            )
                        }
                    }
                    PurchasedPlaybackEvidenceResult.NotPurchased -> Unit
                }
            }
            interpreted.copy(renditions = updated)
        } else {
            interpreted
        }

        // The current-account authority has already strictly bound account, session, Song identity,
        // AlbumID/AlbumAudioID and exact rendition hashes above. Do not turn a merely unrecognized
        // Provider tuple into a local denial: carry it as Unresolved to the read-only authenticated
        // Download Source, which remains final authority. Known explicit unavailable shapes stay
        // fail-closed, and the anonymous/global parser remains unchanged.
        val providerFirst = purchaseAware.copy(renditions = purchaseAware.renditions.mapValues { (quality, rendition) ->
            val tuple = rendition.providerPrivilege
            val knownExplicitUnavailable = tuple == KugouDownloadProviderPrivilege(0, 0, 0, 0) ||
                tuple == KugouDownloadProviderPrivilege(0, 2, 4, 1) ||
                tuple == KugouDownloadProviderPrivilege(0, 8, 4, 3) ||
                tuple == KugouDownloadProviderPrivilege(2, 10, 0, 0)
            val identityBound = rendition.capability.providerRenditionHash.matches(Regex("[0-9a-f]{32}")) &&
                (quality == AudioQuality.Standard || rendition.goods?.let { goods ->
                    goods.goodsId != null && goods.goodsId > 0 &&
                        (albumId == "0" || goods.albumId == null || goods.albumId == 0L || goods.albumId.toString() == albumId) &&
                        goods.albumAudioId?.toString() == identity.albumAudioId
                } == true)
            if (rendition.capability.access is DownloadAccess.Unavailable &&
                !knownExplicitUnavailable &&
                identityBound
            ) {
                rendition.copy(
                    capability = rendition.capability.copy(access = DownloadAccess.Unresolved),
                )
            } else {
                rendition
            }
        })

        coroutineContext.ensureActive()
        if (!isContextCurrent(context)) return authRequired()
        diagnosticId?.let { FourIssuePadDiagnostics.standardDownloadStage(it, "D4", result = "SUCCESS", requestCount = 3) }
        return RemoteDataResult.Success(StandardDownloadPrivilegeSnapshot(providerFirst, context, vip))
    }
}

internal class KugouStandardDownloadQualityCapabilityRepository(
    private val authority: StandardDownloadPrivilegeAuthority,
) : DownloadQualityCapabilityRepository {
    override suspend fun query(request: DownloadCapabilityQuery): DownloadCapabilityResult = when (
        val result = coroutineContext[StandardDownloadVerificationContext]?.fetch(authority, request)
            ?: authority.fetch(request)
    ) {
        is RemoteDataResult.Failure -> DownloadCapabilityResult.Failure(result.error)
        is RemoteDataResult.Success -> if (authority.isCurrent(result.value)) {
            DownloadCapabilityResult.Success(result.value.evidence.capabilities.values.toList())
        } else DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
    }
}

private fun JsonObject.strictInt(name: String): Int? = get(name)?.takeIf {
    it.isJsonPrimitive && it.asJsonPrimitive.isNumber && it.asString.matches(Regex("0|-?[1-9][0-9]*"))
}?.asString?.toIntOrNull()

/** Strict JSON plus duplicate-field rejection before Gson's DTO coercion/last-value behavior. */
private fun strictDownloadAuthorityObject(body: String): JsonObject? = runCatching {
    JsonReader(StringReader(body)).use { reader ->
        reader.strictness = Strictness.STRICT
        fun value() {
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    val names = mutableSetOf<String>()
                    while (reader.hasNext()) { require(names.add(reader.nextName())); value() }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> { reader.beginArray(); while (reader.hasNext()) value(); reader.endArray() }
                JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NULL -> reader.nextNull()
                else -> error("Invalid download authority JSON.")
            }
        }
        value()
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }
    JsonParser.parseString(body).asJsonObject
}.getOrNull()
