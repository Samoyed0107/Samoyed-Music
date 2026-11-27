package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipEntitlementParseResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipEntitlementParser
import com.wenking.samoyedmusic.feature.account.auth.*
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
            // Query the existing account endpoint. Missing/unavailable VIP hints do not invent
            // membership or prevent the Provider from evaluating the actual token/account.
            val reply = context.executor.execute(liteVipEntitlementRequest())
            val entitlement = if (reply.statusCode in 200..299) LiteVipEntitlementParser().parse(
                reply.body, context.accountIdentity, context.sessionGeneration,
            ) else null
            if (entitlement is LiteVipEntitlementParseResult.Success) {
                logical = logical.copy(query = logical.query + ("vip" to entitlement.entitlement.providerVipType.toString()))
            }
        }
        val response = context.executor.execute(logical)
        LiteVideoProviderHttpResponse(response.statusCode, response.body)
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
