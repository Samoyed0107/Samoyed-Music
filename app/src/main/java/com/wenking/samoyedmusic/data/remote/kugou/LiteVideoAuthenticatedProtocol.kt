package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipEntitlementParseResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipEntitlementParser
import com.wenking.samoyedmusic.feature.account.auth.*
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

internal val LITE_VIDEO_AUTHENTICATED_PURPOSE = AuthenticatedRequestPurpose("lite-video-direct")
internal const val LITE_VIDEO_AUTHENTICATED_ENDPOINT = "https://gateway.kugou.com/v1/video"

internal enum class LiteVideoAuthenticatedOperation {
    DETAIL, PLAY_PRIVILEGE, DOWNLOAD_PRIVILEGE, PLAY_SOURCE, DOWNLOAD_SOURCE,
}

internal fun liteVideoAuthenticatedRequest(
    operation: LiteVideoAuthenticatedOperation,
    id: String,
    hash: String? = null,
    vip: Int? = null,
    filename: String = "",
) = AuthenticatedRequest(
    backend = KugouBackend.LITE,
    purpose = LITE_VIDEO_AUTHENTICATED_PURPOSE,
    endpoint = LITE_VIDEO_AUTHENTICATED_ENDPOINT,
    method = "POST",
    query = buildMap {
        put("operation", operation.name)
        put("id", id)
        hash?.let { put("hash", it) }
        vip?.let { put("vip", it.toString()) }
        put("filename", filename)
    },
)

/** The existing Auth runtime supplies credentials and generation-bound transport admission. */
internal class LiteVideoAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override val backend = KugouBackend.LITE

    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        require(request.backend == backend && request.purpose == LITE_VIDEO_AUTHENTICATED_PURPOSE)
        require(request.endpoint == LITE_VIDEO_AUTHENTICATED_ENDPOINT && request.method == "POST")
        require(request.body == null && request.binaryBody == null)
        require(request.query.keys.all { it in setOf("operation", "id", "hash", "vip", "filename") })
        require(credential.protocolProfile == LITE_CREDENTIAL_PROFILE && credential.accountIdentity.provider == AccountProvider.KUGOU)
        val operation = LiteVideoAuthenticatedOperation.valueOf(request.query.getValue("operation"))
        val id = if (operation in setOf(LiteVideoAuthenticatedOperation.PLAY_SOURCE, LiteVideoAuthenticatedOperation.DOWNLOAD_SOURCE)) null
            else LiteSearchMvId(LiteVideoBackend.LITE, LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF, request.query.getValue("id"))
        val vip = request.query["vip"]?.let { it.toInt().also { value -> require(value >= 0) } }
        val account = LiteVideoAccountWire(credential.accountIdentity.nativeUserId, credential.token, vip)
        val dfid = device.dfid?.takeIf(String::isNotBlank) ?: "-"
        val ctx = LiteVideoDeviceContext(
            LiteVideoBackend.LITE,
            if (dfid == "-") LiteVideoContextKind.ANONYMOUS_LITE_529 else LiteVideoContextKind.REGISTERED_LITE_529,
            LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND, device.mid, dfid,
        )
        val leaf = LiteVideoDirectSourceLeaf(account, clockSeconds)
        fun rendition() = LiteVideoQualifiedHash.Rendition(LiteVideoBackend.LITE, request.query.getValue("hash"), ctx.endpointProfile, LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION)
        fun privilege() = LiteVideoQualifiedHash.Privilege(LiteVideoBackend.LITE, request.query.getValue("hash"), ctx.endpointProfile, LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION)
        val prepared = when (operation) {
            LiteVideoAuthenticatedOperation.DETAIL -> leaf.detail(ctx, requireNotNull(id))
            LiteVideoAuthenticatedOperation.PLAY_PRIVILEGE -> leaf.privilege(ctx, privilege(), requireNotNull(id), request.query["filename"].orEmpty())
            LiteVideoAuthenticatedOperation.DOWNLOAD_PRIVILEGE -> leaf.downloadPrivilege(ctx, privilege(), requireNotNull(id))
            LiteVideoAuthenticatedOperation.PLAY_SOURCE -> leaf.source(ctx, rendition())
            LiteVideoAuthenticatedOperation.DOWNLOAD_SOURCE -> leaf.downloadSource(ctx, rendition())
        }
        return KugouPreparedAuthenticatedRequest(prepared.request.taggedNoReplay())
    }

    private fun okhttp3.Request.taggedNoReplay() = newBuilder()
        .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay).build()
}

/** An ephemeral dispatch binding, never a durable credential store or a media grant. */
internal data class LiteVideoAuthenticatedExchange(
    val context: AuthenticatedRequestContext,
    val request: AuthenticatedRequest,
) {
    fun execute(): LiteVideoProviderHttpResponse = runBlocking {
        require(context.sessionNamespace == KugouSessionNamespace.LITE)
        var logical = request
        if (logical.query["operation"] == "DOWNLOAD_PRIVILEGE") {
            when (val hint = resolveSessionVipHint()) {
                is VipHintLookupResult.AuthUnauthorized ->
                    return@runBlocking LiteVideoProviderHttpResponse(401, hint.body)
                is VipHintLookupResult.Available ->
                    logical = logical.copy(query = logical.query + ("vip" to hint.vipType.toString()))
                VipHintLookupResult.Unavailable -> Unit
            }
        }
        val response = context.executor.execute(logical)
        LiteVideoProviderHttpResponse(response.statusCode, response.body)
    }

    private suspend fun resolveSessionVipHint(): VipHintLookupResult {
        val nowMillis = System.currentTimeMillis()
        val key = VipHintCacheKey(context.accountIdentity, context.sessionGeneration)
        cachedVipType(context.executor, key, nowMillis)?.let {
            return VipHintLookupResult.Available(it)
        }
        val reply = try {
            context.executor.execute(liteVipEntitlementRequest())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return VipHintLookupResult.Unavailable
        }
        if (reply.statusCode == 401) {
            evictVipHint(context.executor, key)
            return VipHintLookupResult.AuthUnauthorized(reply.body)
        }
        if (reply.statusCode !in 200..299) {
            return VipHintLookupResult.Unavailable
        }
        val entitlement = try {
            LiteVipEntitlementParser().parse(
                reply.body, context.accountIdentity, context.sessionGeneration,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return VipHintLookupResult.Unavailable
        }
        return if (entitlement is LiteVipEntitlementParseResult.Success) {
            val vipType = entitlement.entitlement.providerVipType
            cacheVipType(context.executor, key, vipType, System.currentTimeMillis())
            VipHintLookupResult.Available(vipType)
        } else {
            VipHintLookupResult.Unavailable
        }
    }

    private sealed interface VipHintLookupResult {
        data class Available(val vipType: Int) : VipHintLookupResult
        data class AuthUnauthorized(val body: String) : VipHintLookupResult
        data object Unavailable : VipHintLookupResult
    }

    private data class VipHintCacheKey(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration,
    )

    private data class CachedVipHint(
        val vipType: Int,
        val cachedAtMillis: Long,
    )

    private companion object {
        const val VIP_HINT_TTL_MS = 60_000L
        val cacheLock = Any()
        val executorSessionHints = WeakHashMap<AuthenticatedRequestExecutor, ConcurrentHashMap<VipHintCacheKey, CachedVipHint>>()

        fun cachedVipType(
            executor: AuthenticatedRequestExecutor,
            key: VipHintCacheKey,
            nowMillis: Long,
        ): Int? = synchronized(cacheLock) {
            val map = executorSessionHints[executor] ?: return@synchronized null
            val cached = map[key] ?: return@synchronized null
            if (nowMillis >= cached.cachedAtMillis && nowMillis - cached.cachedAtMillis <= VIP_HINT_TTL_MS) {
                cached.vipType
            } else {
                map.remove(key)
                null
            }
        }

        fun cacheVipType(
            executor: AuthenticatedRequestExecutor,
            key: VipHintCacheKey,
            vipType: Int,
            nowMillis: Long,
        ) {
            synchronized(cacheLock) {
                val map = executorSessionHints.getOrPut(executor) { ConcurrentHashMap() }
                if (map.size >= 16) map.clear()
                map[key] = CachedVipHint(vipType, nowMillis)
            }
        }

        fun evictVipHint(executor: AuthenticatedRequestExecutor, key: VipHintCacheKey) {
            synchronized(cacheLock) {
                executorSessionHints[executor]?.remove(key)
            }
        }
    }
}

/** Reuses the existing VIDEO-1 authority fields to retire old account/session results. */
internal fun LiteVideoRealPlaybackAuthority.withLiteAccount(
    context: AuthenticatedRequestContext?,
    anonymousSessionRevision: String = "",
): LiteVideoRealPlaybackAuthority {
    if (context == null) return if (anonymousSessionRevision.isEmpty()) this else copy(namespace = "$namespace:auth:$anonymousSessionRevision")
    require(context.sessionNamespace == KugouSessionNamespace.LITE)
    val generation = context.sessionGeneration
    return copy(
        deviceContext = deviceContext.copy(authenticatedContext = context),
        namespace = "$namespace:lite-account:${context.accountIdentity.nativeUserId}:${generation.runtimeIncarnation.value}:${generation.value}",
        credentialSubject = "lite-account:${context.accountIdentity.nativeUserId}",
        credentialEpoch = generation.value,
    )
}
