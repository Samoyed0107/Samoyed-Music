package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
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
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPurchaseScope
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import java.io.StringReader
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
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
        val albumId = identity.albumId ?: return invalid()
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
        if (userInfo.strictInt("vip_type") != vip || userInfo.has("userid") &&
            userInfo.get("userid").asString != context.accountIdentity.nativeUserId) return invalid()
        val resource = runCatching { root.getAsJsonArray("data").single().asJsonObject }.getOrNull() ?: return invalid()
        // Resource identities are Provider values hydrated in this same current context.
        if (resource.get("hash")?.asString?.equals(query.providerContentHash, true) != true ||
            resource.get("album_id")?.asString != albumId || resource.get("album_audio_id")?.asString != identity.albumAudioId ||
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
            if (row.has("album_id") && row.get("album_id").asString != albumId ||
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
                        goods.albumId?.toString() == albumId &&
                        goods.albumAudioId?.toString() == identity.albumAudioId
                } == true)
            ) rendition.copy(capability = rendition.capability.copy(access = DownloadAccess.ExactSourceCandidate))
            else rendition
        }) else withStandard

        val purchaseAware = if (vip == 0 && purchasedEvidenceSource != null) {
            val albumAudioId = identity.albumAudioId.toLongOrNull()?.takeIf { it > 0L } ?: return invalid()
            val currentAlbumId = albumId.toLongOrNull()?.takeIf { it > 0L } ?: return invalid()
            val updated = interpreted.renditions.toMutableMap()
            for ((quality, rendition) in interpreted.renditions) {
                if (rendition.providerPrivilege != KugouDownloadProviderPrivilege(0, 2, 4, 1) ||
                    rendition.capability.access !is DownloadAccess.Unavailable ||
                    !rendition.capability.providerRenditionHash.matches(Regex("[0-9a-f]{32}")) ||
                    (quality != AudioQuality.Standard && rendition.goods?.let { goods ->
                        goods.goodsId != null && goods.goodsId > 0 &&
                            goods.albumId == currentAlbumId &&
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
                        if (purchased.evidence.matchesStandardPurchasedDownloadProbe(context, probe)) {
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

        coroutineContext.ensureActive()
        if (!isContextCurrent(context)) return authRequired()
        return RemoteDataResult.Success(StandardDownloadPrivilegeSnapshot(purchaseAware, context, vip))
    }
}

internal class KugouStandardDownloadQualityCapabilityRepository(
    private val authority: StandardDownloadPrivilegeAuthority,
) : DownloadQualityCapabilityRepository {
    override suspend fun query(request: DownloadCapabilityQuery): DownloadCapabilityResult = when (val result = authority.fetch(request)) {
        is RemoteDataResult.Failure -> DownloadCapabilityResult.Failure(result.error)
        is RemoteDataResult.Success -> if (authority.isCurrent(result.value)) {
            DownloadCapabilityResult.Success(result.value.evidence.capabilities.values.toList())
        } else DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
    }
}

private fun PurchasedContentEvidence.matchesStandardPurchasedDownloadProbe(
    context: AuthenticatedRequestContext,
    probe: PurchasedDownloadProbe,
): Boolean {
    if (backendNamespace != KugouSessionNamespace.STANDARD || !authority().matches(context)) {
        return false
    }
    val stored = trackIdentity.normalized()
    if (stored.albumAudioId != probe.albumAudioId) return false
    if (stored.albumId != null && probe.albumId != null && stored.albumId != probe.albumId) {
        return false
    }
    return when (val scope = purchaseScope) {
        PurchasedPurchaseScope.Single -> true
        is PurchasedPurchaseScope.AlbumChild -> {
            val purchasedAlbumId = scope.purchasedAlbum.nativeId.toLongOrNull() ?: return false
            probe.albumId != null &&
                probe.albumId == purchasedAlbumId &&
                stored.albumId == purchasedAlbumId
        }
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
