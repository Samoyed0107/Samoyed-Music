package com.wenking.samoyedmusic.data.remote.kugou.download

import android.app.Application
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.download.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * R31's proven Samoyed-owned Standard preparation request, generalized from live
 * privilege goods. No identity is guessed from a MixSongID or AlbumAudioID.
 * Dispatch occurs ONLY through R29's explicit-confirmation, reserve-before-send seam.
 */
internal class StandardVipProviderPreparationPort(
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
    private val privilege: StandardDownloadPrivilegeAuthority,
    private val loadCredential: () -> AccountCredentialEnvelope?,
    private val loadDevice: () -> InstallDeviceIdentity?,
    private val dispatchAdmission: (AuthenticatedRequestContext) -> AuthenticatedDispatchAdmission?,
    private val transport: KugouAuthTransport = OkHttpKugouAuthTransport(),
) : StandardVipPreparationPort {
    constructor(
        application: Application,
        runtime: ProductionAuthRuntime = ProductionAuthRuntime.production(application),
        privilege: StandardDownloadPrivilegeAuthority = KugouStandardDownloadPrivilegeAuthority(runtime),
    ) : this(
        { runtime.authenticatedRequestContext },
        { runtime.isCurrent(it) && runtime.isCurrentSessionGeneration(it.sessionGeneration) },
        privilege,
        { KeystoreAccountCredentialStore(application).load(KugouSessionNamespace.STANDARD) },
        { NoBackupInstallDeviceIdentityStore(application).load() },
        runtime::dispatchAdmissionIfCurrent,
    )
    override val supported: Boolean = true

    override fun isPreparationRequired(
        binding: VipPreparationBinding,
        failure: DownloadSourceFailure,
    ): Boolean = failure is DownloadSourceFailure.ProviderFailure &&
        failure.detail == "Kugou Download source status 2" &&
        binding.target.displayName != null &&
        binding.target.request.requestedQuality in listOf(
            com.wenking.samoyedmusic.core.model.AudioQuality.HighQuality,
            com.wenking.samoyedmusic.core.model.AudioQuality.SuperQuality,
            com.wenking.samoyedmusic.core.model.AudioQuality.HiRes,
        )

    override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult =
        when (val outcome = prepareWithDispatchProof(binding)) {
            VipPreparationDispatchOutcome.ProvenNotDispatched -> VipPreparationOperationResult.Unknown
            is VipPreparationDispatchOutcome.Attempted -> outcome.result
        }

    override suspend fun prepareWithDispatchProof(binding: VipPreparationBinding): VipPreparationDispatchOutcome {
        currentCoroutineContext().ensureActive()
        val context = currentContext()
            ?.takeIf { isContextCurrent(it) && VipPreparationAuthority.from(it) == binding.authority }
            ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        val target = binding.target
        val name = target.displayName?.takeIf { it.length in 1..256 && it.none(Char::isISOControl) }
            ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        // Read-only privilege request, before a side-effecting dispatch, to recover actual goods ID.
        val snapshot = (privilege.fetch(DownloadCapabilityQuery(target.request.songRef,
            target.request.providerContentKey)) as? RemoteDataResult.Success)
            ?.value ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        if (!privilege.isCurrent(snapshot) || !isContextCurrent(context) ||
            snapshot.context.accountIdentity != context.accountIdentity ||
            snapshot.context.sessionGeneration != context.sessionGeneration ||
            snapshot.context.deviceContext != context.deviceContext ||
            VipPreparationAuthority.from(snapshot.context) != binding.authority
        ) return VipPreparationDispatchOutcome.ProvenNotDispatched
        val evidence = snapshot.evidence
        val vip = snapshot.vipType?.takeIf { it > 0 } ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        val rendition = evidence.renditions[target.request.requestedQuality]
            ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        if (!rendition.capability.providerRenditionHash.equals(target.resourceHash, true) ||
            rendition.capability.access != DownloadAccess.VipRequired
        ) return VipPreparationDispatchOutcome.ProvenNotDispatched
        val matchingGoods = evidence.goodsCandidates.singleOrNull {
            it.quality == target.request.requestedQuality &&
                it.renditionHash.equals(target.resourceHash, true)
        } ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        if (matchingGoods.access != DownloadAccess.VipRequired) return VipPreparationDispatchOutcome.ProvenNotDispatched
        val goods = matchingGoods.identity
        val goodsId = goods.goodsId?.takeIf { it > 0 } ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        val albumId = goods.albumId?.takeIf { it > 0 } ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        val albumAudioId = goods.albumAudioId?.takeIf { it > 0 } ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        if (albumAudioId.toString() != target.albumAudioId ||
            (target.albumId != null && albumId.toString() != target.albumId)
        ) return VipPreparationDispatchOutcome.ProvenNotDispatched

        // The authority has already validated profile/userinfo VIP and hydrated resource identity
        // in this captured context. Never substitute an anonymous goods or account snapshot.
        val credential = loadCredential() ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        val device = loadDevice() ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        if (credential.accountIdentity != context.accountIdentity ||
            device.authenticatedDeviceContext() != context.deviceContext ||
            VipPreparationAuthority.from(context) != binding.authority
        ) return VipPreparationDispatchOutcome.ProvenNotDispatched

        val policy = KugouAuthenticatedRequestPolicy { logical, cred, install ->
            require(logical.backend == KugouBackend.STANDARD &&
                logical.purpose == PURPOSE &&
                logical.endpoint == "/v1/buy_res_vip" && logical.method == "POST")
            require(cred.protocolProfile == AuthPlatformProfile.repositoryStandardEvidenceBacked().id &&
                cred.accountIdentity == context.accountIdentity && install == device &&
                isContextCurrent(context) && VipPreparationAuthority.from(context) == binding.authority)
            val now = System.currentTimeMillis() / 1000L
            val effectiveDfid = install.dfid?.trim()?.takeIf(String::isNotEmpty) ?: "-"
            val body = Gson().toJson(linkedMapOf<String, Any>(
                "msg" to "", "clientver" to KUGOU_CLIENT_VERSION, "vip" to vip, "time" to now,
                "token" to cred.token, "userid" to cred.accountIdentity.nativeUserId.toLong(),
                "num" to 1, "appid" to KUGOU_APP_ID.toInt(),
                "lists" to listOf(linkedMapOf<String, Any>(
                    "id" to goodsId, "type" to "audio", "hash" to target.resourceHash,
                    "name" to name, "album_id" to albumId, "album_audio_id" to albumAudioId,
                )),
            ))
            val query = linkedMapOf(
                "dfid" to effectiveDfid, "appid" to KUGOU_APP_ID,
                "mid" to install.mid, "clientver" to KUGOU_CLIENT_VERSION,
                "clienttime" to now.toString(), "uuid" to install.uuid,
                "userid" to cred.accountIdentity.nativeUserId, "token" to cred.token,
            )
            query["signature"] = standardAndroidSignature(query, body)
            val url = "https://gateway.kugou.com/v1/buy_res_vip".toHttpUrl()
                .newBuilder().apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
            val delegate = body.toRequestBody("application/x-www-form-urlencoded; charset=UTF-8".toMediaType())
            val oneShot = object : RequestBody() {
                override fun contentType() = delegate.contentType()
                override fun contentLength() = delegate.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
            }
            KugouPreparedAuthenticatedRequest(Request.Builder().url(url).post(oneShot)
                .header("x-router", "goodsmstore.kugou.com")
                .header("User-Agent", "SamoyedMusic/R32-download")
                .tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay).build())
        }
        val transportInvoked = java.util.concurrent.atomic.AtomicBoolean(false)
        val trackedTransport = object : KugouAuthTransport, GenerationAwareKugouAuthTransport {
            override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
                transportInvoked.set(true)
                return transport.execute(request)
            }

            override suspend fun executeAuthenticated(
                request: Request,
                admission: AuthenticatedDispatchAdmission,
            ): AuthGatewayResult<KugouAuthHttpResponse> {
                transportInvoked.set(true)
                return if (transport is GenerationAwareKugouAuthTransport) {
                    transport.executeAuthenticated(request, admission)
                } else {
                    transport.execute(request)
                }
            }
        }
        val crypto = JcaKugouAuthCrypto()
        val gateway = KugouAuthProviderGateway(
            KugouAuthRequestFactory(crypto), crypto, transport = trackedTransport,
            authenticatedRequestPolicies = mapOf(PURPOSE to policy),
        )
        currentCoroutineContext().ensureActive()
        if (!isContextCurrent(context)) return VipPreparationDispatchOutcome.ProvenNotDispatched
        val admission = dispatchAdmission(context) ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        // There is exactly one application-layer operation; HTTP must not replay a one-shot body.
        val executor = gateway.authenticatedExecutor(credential, device) as? DispatchAwareAuthenticatedExecutor
            ?: return VipPreparationDispatchOutcome.ProvenNotDispatched
        val response = try {
            executor.executeBound(AuthenticatedRequest(
                backend = KugouBackend.STANDARD, purpose = PURPOSE,
                endpoint = "/v1/buy_res_vip", method = "POST",
            ), admission)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return if (!transportInvoked.get()) {
                VipPreparationDispatchOutcome.ProvenNotDispatched
            } else {
                VipPreparationDispatchOutcome.Attempted(VipPreparationOperationResult.Unknown)
            }
        }
        if (!transportInvoked.get() ||
            response.failureCategory == AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT ||
            (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS &&
                response.transportFailure == null &&
                response.safeProviderHeaders.isEmpty() &&
                response.body == "Authenticated session generation is stale.")
        ) {
            return VipPreparationDispatchOutcome.ProvenNotDispatched
        }
        currentCoroutineContext().ensureActive()
        if (!isContextCurrent(context)) return VipPreparationDispatchOutcome.Attempted(VipPreparationOperationResult.Unknown)
        val root = runCatching { JsonParser.parseString(response.body).asJsonObject }.getOrNull()
        val status = runCatching { root?.get("status")?.asString }.getOrNull()
        val error = runCatching {
            root?.get("error_code")?.asString ?: root?.get("errcode")?.asString
        }.getOrNull()
        val opResult = when {
            response.statusCode !in 200..299 || root == null -> VipPreparationOperationResult.Unknown
            status == "1" && error == "0" -> VipPreparationOperationResult.SuccessReported
            status == "0" && error != null && error != "0" -> VipPreparationOperationResult.Rejected
            else -> VipPreparationOperationResult.Unknown
        }
        return VipPreparationDispatchOutcome.Attempted(opResult)
    }

    private companion object {
        val PURPOSE = AuthenticatedRequestPurpose("r32-standard-vip-confirmed-download")
    }
}
