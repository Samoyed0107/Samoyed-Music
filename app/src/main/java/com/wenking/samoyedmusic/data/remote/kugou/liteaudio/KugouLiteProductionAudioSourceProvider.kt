package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.remote.isTransientRemoteTransportFailure
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.remote.*
import java.io.IOException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import kotlinx.coroutines.currentCoroutineContext
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics

internal sealed interface LiteAudioSourceExchangeResult {
    data class Response(val httpStatus: Int, val body: ByteArray) : LiteAudioSourceExchangeResult
    data class Transport(val timeout: Boolean, val automaticRecoveryAllowed: Boolean = false) : LiteAudioSourceExchangeResult
    data object InvalidResponse : LiteAudioSourceExchangeResult
}

internal fun interface LiteAudioSourceExchange {
    suspend fun execute(request: Request): LiteAudioSourceExchangeResult
}

internal class KugouLiteProductionAudioSourceProvider(
    private val exchange: LiteAudioSourceExchange = OkHttpLiteAudioSourceExchange(),
    private val elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val sourceUriPolicy: (String) -> Boolean = String::isRestrictedLiteAudioUri,
) : LiteQualifiedAudioSourceProvider {
    override suspend fun resolve(
        request: RemotePlaybackSourceRequest,
        credentials: LiteAudioRegistrationCredentials,
    ): LiteQualifiedAudioSourceProviderResult {
        val diagnosticAttempt = currentCoroutineContext()[PlaybackDiagnosticAttempt]
        fun mark(stage: LiteAudioPlaybackDiagnostics.Stage) = LiteAudioPlaybackDiagnostics.emit(diagnosticAttempt, stage)
        if ((request.requestedQuality ?: AudioQuality.Standard) != AudioQuality.Standard) {
            mark(LiteAudioPlaybackDiagnostics.Stage.REQUEST_REJECTED)
            return failure(RemotePlaybackSourceFailure.Unavailable("Requested Lite audio bitrate is unavailable."))
        }
        val hash = request.fileHash
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }
            ?.lowercase()
            ?: run { mark(LiteAudioPlaybackDiagnostics.Stage.IDENTITY_INVALID); return failure(RemotePlaybackSourceFailure.InvalidSource("Lite source requires a FileHash.")) }
        val identity = runCatching {
            val albumId = request.albumId?.let {
                require(it.matches(Regex("[0-9]+")))
                it.toLong().also { value -> require(value >= 0L) }
            } ?: 0L
            val albumAudioBinding = request.albumAudioId?.let {
                require(it.matches(Regex("[1-9][0-9]*")) && it.toLongOrNull() != null)
                KugouRemoteBinding(
                    KugouBackendProvenance.Known(KugouBackend.LITE),
                    KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, it),
                )
            }
            KugouLiteAudioSourceIdentity(
                fileHashBinding = KugouRemoteBinding(
                    KugouBackendProvenance.Known(KugouBackend.LITE),
                    KugouNativeIdentity(KugouNativeIdentityRole.HASH, hash),
                ),
                rendition = KugouLiteAudioRendition.STANDARD_128,
                albumId = albumId,
                albumAudioBinding = albumAudioBinding,
                isFreePart = false,
            )
        }.getOrElse {
            mark(LiteAudioPlaybackDiagnostics.Stage.IDENTITY_INVALID)
            return failure(RemotePlaybackSourceFailure.InvalidSource("Lite provider-native identity is malformed."))
        }
        val wireRequest = runCatching {
            KugouLiteAudioSourceRequestFactory(credentials.namespace, clockSeconds).create(identity)
        }.getOrElse {
            mark(LiteAudioPlaybackDiagnostics.Stage.REQUEST_REJECTED)
            return failure(RemotePlaybackSourceFailure.InvalidSource("Lite source request construction failed."))
        }
        mark(LiteAudioPlaybackDiagnostics.Stage.REQUEST_BUILT)
        return when (val response = exchange.execute(wireRequest)) {
            is LiteAudioSourceExchangeResult.Transport -> {
                mark(if (response.timeout) LiteAudioPlaybackDiagnostics.Stage.TRANSPORT_TIMEOUT else LiteAudioPlaybackDiagnostics.Stage.TRANSPORT_NETWORK)
                failure(
                RemotePlaybackSourceFailure.Transport(
                    if (response.timeout) RemoteDataError.Timeout else RemoteDataError.Network,
                    automaticRecoveryAllowed = response.automaticRecoveryAllowed,
                ),
                )
            }
            LiteAudioSourceExchangeResult.InvalidResponse -> {
                mark(LiteAudioPlaybackDiagnostics.Stage.RESPONSE_INVALID)
                failure(RemotePlaybackSourceFailure.InvalidResponse)
            }
            is LiteAudioSourceExchangeResult.Response -> {
                LiteAudioPlaybackDiagnostics.emit(diagnosticAttempt, LiteAudioPlaybackDiagnostics.Stage.TRANSPORT_RESPONSE, httpStatus = response.httpStatus)
                val inspection = KugouLiteAudioSourceAdmission.inspect(
                    response.httpStatus,
                    response.body,
                    hash,
                    sourceUriPolicy,
                )
                emitFreeAdmissionInspection(diagnosticAttempt, inspection)
                emitFreeHashIdentityRelations(diagnosticAttempt, request, hash, inspection)
                when (val outcome = inspection.outcome) {
                is KugouLiteAudioSourceOutcome.Playable -> {
                    mark(LiteAudioPlaybackDiagnostics.Stage.URI_ADMITTED)
                    val now = elapsedMs()
                    val expiry = if (now <= Long.MAX_VALUE - SOURCE_LEASE_MS) now + SOURCE_LEASE_MS else Long.MAX_VALUE
                    LiteQualifiedAudioSourceProviderResult.Success(
                        LiteQualifiedAudioSource(
                            identity = request.identity,
                            remoteBinding = requireNotNull(request.remoteBinding),
                            fileHash = hash,
                            registration = credentials.snapshot,
                            uri = outcome.uri,
                            quality = AudioQuality.Standard,
                            expiresAtElapsedMs = expiry,
                        ),
                    )
                }
                KugouLiteAudioSourceOutcome.ResourceRedirect -> {
                    mark(LiteAudioPlaybackDiagnostics.Stage.SOURCE_REJECTED)
                    if (request.hasExactLiteCanonicalMixSongIdBinding()) {
                        failure(RemotePlaybackSourceFailure.ResourceRedirect)
                    } else {
                        failure(RemotePlaybackSourceFailure.InvalidResponse)
                    }
                }
                KugouLiteAudioSourceOutcome.Paywall -> { mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_VIP); failure(RemotePlaybackSourceFailure.VipRequired) }
                KugouLiteAudioSourceOutcome.VerificationRequired ->
                    { mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_VERIFICATION); failure(RemotePlaybackSourceFailure.DeviceValidationRequired) }
                KugouLiteAudioSourceOutcome.Unauthorized ->
                    { mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_RIGHTS); failure(RemotePlaybackSourceFailure.AccessDenied) }
                KugouLiteAudioSourceOutcome.RateLimited ->
                    { mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_UNAVAILABLE); failure(RemotePlaybackSourceFailure.Transport(RemoteDataError.RateLimited)) }
                is KugouLiteAudioSourceOutcome.ProviderHttpFailure ->
                    { mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_UNAVAILABLE); failure(
                        RemotePlaybackSourceFailure.Transport(
                            RemoteDataError.ProviderFailure(outcome.statusCode, "lite_free_http"),
                        ),
                    ) }
                KugouLiteAudioSourceOutcome.SourceMissing ->
                    { mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_MISSING); failure(RemotePlaybackSourceFailure.SourceMissing) }
                KugouLiteAudioSourceOutcome.AuthenticatedFreeListenRequired -> {
                    mark(LiteAudioPlaybackDiagnostics.Stage.SOURCE_REJECTED)
                    if (request.hasExactLiteCanonicalMixSongIdBinding()) {
                        failure(RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired)
                    } else {
                        failure(RemotePlaybackSourceFailure.InvalidResponse)
                    }
                }
                KugouLiteAudioSourceOutcome.InvalidResponse ->
                    { mark(LiteAudioPlaybackDiagnostics.Stage.RESPONSE_INVALID); failure(RemotePlaybackSourceFailure.InvalidResponse) }
                KugouLiteAudioSourceOutcome.Unavailable ->
                    { mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_UNAVAILABLE); failure(RemotePlaybackSourceFailure.Unavailable("Lite source Provider did not return a playable rendition.")) }
                }
            }
        }
    }

    private fun failure(failure: RemotePlaybackSourceFailure) =
        LiteQualifiedAudioSourceProviderResult.Failure(failure)

    companion object {
        /** Conservative source lease independently accepted by R15; the URI itself is never persisted. */
        const val SOURCE_LEASE_MS = 30L * 60_000L
    }
}

private fun RemotePlaybackSourceRequest.hasExactLiteCanonicalMixSongIdBinding(): Boolean {
    val identity = identity as? RemotePlaybackSourceIdentity.CanonicalCatalog ?: return false
    if (identity.catalogRef.provider != RemoteCatalogProvider.Kugou ||
        identity.catalogRef.entityKind != RemoteCatalogEntityKind.Song
    ) return false
    val binding = remoteBinding ?: return false
    return binding.provenance == KugouBackendProvenance.Known(KugouBackend.LITE) &&
        binding.nativeIdentity.role == KugouNativeIdentityRole.MIX_SONG_ID &&
        binding.nativeIdentity.value == identity.catalogRef.nativeId
}

private fun emitFreeAdmissionInspection(
    attempt: PlaybackDiagnosticAttempt?,
    inspection: KugouLiteAudioAdmissionInspection,
) {
    listOf(
        LiteAudioPlaybackDiagnostics.Stage.FREE_HTTP_STATUS_CLASS to inspection.httpStatusClass,
        LiteAudioPlaybackDiagnostics.Stage.FREE_JSON_ROOT_VALIDITY to inspection.jsonRootValidity,
        LiteAudioPlaybackDiagnostics.Stage.FREE_STATUS_CLASS to inspection.statusClass,
        LiteAudioPlaybackDiagnostics.Stage.FREE_ERROR_CODE_CLASS to inspection.errorCodeClass,
        LiteAudioPlaybackDiagnostics.Stage.FREE_URL_FIELD_SHAPE to inspection.urlFieldShape,
        LiteAudioPlaybackDiagnostics.Stage.FREE_URL_CARDINALITY to inspection.urlCardinality,
        LiteAudioPlaybackDiagnostics.Stage.FREE_FAIL_PROCESS_SHAPE to inspection.failProcessShape,
        LiteAudioPlaybackDiagnostics.Stage.FREE_FAIL_PROCESS_CATEGORY to inspection.failProcessCategory,
        LiteAudioPlaybackDiagnostics.Stage.FREE_PRIV_STATUS_CLASS to inspection.privStatusClass,
        LiteAudioPlaybackDiagnostics.Stage.FREE_HASH_PRESENCE to inspection.hashPresence,
        LiteAudioPlaybackDiagnostics.Stage.FREE_HASH_MATCH_CLASS to inspection.hashMatchClass,
        LiteAudioPlaybackDiagnostics.Stage.FREE_STD_HASH_PRESENCE to inspection.standardHashPresence,
        LiteAudioPlaybackDiagnostics.Stage.FREE_STD_HASH_MATCH_CLASS to inspection.standardHashMatchClass,
        LiteAudioPlaybackDiagnostics.Stage.FREE_EXT_CLASS to inspection.extClass,
        LiteAudioPlaybackDiagnostics.Stage.FREE_BITRATE_CLASS to inspection.bitRateClass,
        LiteAudioPlaybackDiagnostics.Stage.FREE_RESOURCE_RIGHTS_CATEGORY to inspection.resourceRightsCategory,
        LiteAudioPlaybackDiagnostics.Stage.FREE_FINAL_ADMISSION_REASON to inspection.finalAdmissionReason,
    ).forEach { (stage, category) ->
        LiteAudioPlaybackDiagnostics.emit(attempt, stage, detail = category.name)
    }
}

private fun emitFreeHashIdentityRelations(
    attempt: PlaybackDiagnosticAttempt?,
    request: RemotePlaybackSourceRequest,
    requestHash: String,
    inspection: KugouLiteAudioAdmissionInspection,
) {
    val identity = request.identity as? RemotePlaybackSourceIdentity.CanonicalCatalog ?: return
    if (identity.catalogRef.provider != RemoteCatalogProvider.Kugou ||
        identity.catalogRef.entityKind != RemoteCatalogEntityKind.Song
    ) return
    val binding = request.remoteBinding ?: return
    if (binding.provenance != KugouBackendProvenance.Known(KugouBackend.LITE) ||
        binding.nativeIdentity.role != KugouNativeIdentityRole.MIX_SONG_ID ||
        binding.nativeIdentity.value != identity.catalogRef.nativeId
    ) return
    LiteHashIdentityCorrelationDiagnostics.relations(
        mixSongId = identity.catalogRef.nativeId,
        requestHash = requestHash,
        returnedHash = inspection.returnedHashForCorrelation,
        returnedStandardHash = inspection.returnedStandardHashForCorrelation,
    ).forEach { relation ->
        LiteAudioPlaybackDiagnostics.emit(
            attempt,
            LiteAudioPlaybackDiagnostics.Stage.FREE_HASH_IDENTITY_RELATION,
            relation.name,
        )
    }
}

internal class OkHttpLiteAudioSourceExchange(
    private val client: OkHttpClient = newKugouLiteAudioSourceHttpClient(),
) : LiteAudioSourceExchange {
    override suspend fun execute(request: Request): LiteAudioSourceExchangeResult =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            val callStartedNanos = System.nanoTime()
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    continuation.resume(
                        LiteAudioSourceExchangeResult.Transport(
                            e is SocketTimeoutException ||
                                e.message?.contains("timeout", ignoreCase = true) == true,
                            automaticRecoveryAllowed = e.isTransientRemoteTransportFailure(call.timeout().timeoutNanos(), System.nanoTime() - callStartedNanos),
                        ),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { reply ->
                        if (!continuation.isActive) return
                        // Non-success HTTP status is authoritative protocol evidence. Do not let
                        // an oversized, truncated, or unreadable error body rewrite 401/403/429/400
                        // into InvalidResponse/Network and accidentally change fallback policy.
                        if (reply.code !in 200..299) {
                            continuation.resume(
                                LiteAudioSourceExchangeResult.Response(reply.code, ByteArray(0)),
                            )
                            return
                        }
                        val body = reply.body
                        if (body.contentLength() > KugouLiteAudioSourceAdmission.RESPONSE_CAP_BYTES) {
                            continuation.resume(LiteAudioSourceExchangeResult.InvalidResponse)
                            return
                        }
                        try {
                            val buffer = Buffer()
                            val source = body.source()
                            while (true) {
                                val remaining = KugouLiteAudioSourceAdmission.RESPONSE_CAP_BYTES + 1L - buffer.size
                                if (remaining <= 0L) {
                                    continuation.resume(LiteAudioSourceExchangeResult.InvalidResponse)
                                    return
                                }
                                val count = source.read(buffer, minOf(8192L, remaining))
                                if (count == -1L) break
                                if (buffer.size > KugouLiteAudioSourceAdmission.RESPONSE_CAP_BYTES) {
                                    continuation.resume(LiteAudioSourceExchangeResult.InvalidResponse)
                                    return
                                }
                            }
                            if (continuation.isActive) {
                                continuation.resume(
                                    LiteAudioSourceExchangeResult.Response(reply.code, buffer.readByteArray()),
                                )
                            }
                        } catch (error: IOException) {
                            if (continuation.isActive) {
                                continuation.resume(LiteAudioSourceExchangeResult.Transport(timeout = false,
                                    automaticRecoveryAllowed = error.isTransientRemoteTransportFailure(call.timeout().timeoutNanos(), System.nanoTime() - callStartedNanos)))
                            }
                        }
                    }
                }
            })
        }
}

private fun newKugouLiteAudioSourceHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .callTimeout(20, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .cookieJar(CookieJar.NO_COOKIES)
    .authenticator(Authenticator.NONE)
    .proxy(Proxy.NO_PROXY)
    .build()
