package com.wenking.samoyedmusic.data.remote.kugou

import android.content.Context
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Current, Samoyed-owned Lite VIDEO-1 authority. It is deliberately independent from Standard
 * login/device state and carries the exact namespace/credential epochs that fence one foreground
 * selection. Construction never performs registration; callers may publish only separately
 * qualified Lite 5.2.9 MID/DFID state.
 */
internal data class LiteVideoRealPlaybackAuthority(
    val deviceContext: LiteVideoDeviceContext,
    val namespace: String,
    val namespaceEpoch: Long,
    val credentialSubject: String,
    val credentialEpoch: Long,
) {
    init {
        require(deviceContext.backend == LiteVideoBackend.LITE)
        require(
            deviceContext.kind == LiteVideoContextKind.REGISTERED_LITE_529 ||
                deviceContext.kind == LiteVideoContextKind.ANONYMOUS_LITE_529,
        )
        require(deviceContext.endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND)
        require(namespace.isNotBlank() && credentialSubject.isNotBlank())
        require(namespaceEpoch >= 0L && credentialEpoch >= 0L)
    }

    fun matches(selection: LiteVideoMvSelection): Boolean =
        selection.endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND &&
            selection.mvId.provenance == LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF &&
            selection.namespace == namespace &&
            selection.namespaceEpoch == namespaceEpoch &&
            selection.credentialSubject == credentialSubject &&
            selection.credentialEpoch == credentialEpoch
}

internal fun interface LiteVideoRealPlaybackAuthorityProvider {
    fun current(): LiteVideoRealPlaybackAuthority?
}

/**
 * Process-scoped binding point for the separately qualified Lite registration/runtime owner.
 * Nothing is synthesized here and no Standard identity can be converted into Lite authority.
 */
internal object LiteVideoProductionAuthorityRegistry : LiteVideoRealPlaybackAuthorityProvider {
    @Volatile
    private var provider: LiteVideoRealPlaybackAuthorityProvider? = null

    override fun current(): LiteVideoRealPlaybackAuthority? = provider?.current()

    fun bindRegisteredStore(context: Context) {
        provider = LiteVideoRegisteredAuthorityStore(context.applicationContext)
    }

    fun clear() {
        provider = null
    }
}

internal data class LiteVideoProviderHttpResponse(
    val statusCode: Int,
    val body: String,
)

internal fun interface LiteVideoProviderHttpExecutor {
    @Throws(IOException::class)
    fun execute(request: Request): LiteVideoProviderHttpResponse
}

/**
 * Production D/P/S HTTP execution. Retry and redirect behavior are disabled at the client itself;
 * request construction remains owned by [LiteVideoDirectSourceLeaf].
 */
internal class OkHttpLiteVideoProviderHttpExecutor(
    private val client: OkHttpClient = defaultLiteVideoProviderClient(),
) : LiteVideoProviderHttpExecutor {
    override fun execute(request: Request): LiteVideoProviderHttpResponse {
        request.tag(LiteVideoAuthenticatedExchange::class.java)?.let { return it.execute() }
        val acceptedGateway =
            request.url.scheme == "https" && request.url.host == "gateway.kugou.com" &&
                request.url.encodedPath in setOf(
                    "/v1/video",
                    "/v1/get_video_privilege",
                    "/v2/interface/index",
                    "/goodsmstore/v1/get_video_privilege",
                )
        val acceptedAnonymousDetail =
            request.url.scheme == "http" && request.url.host == "kmr.service.kugou.com" &&
                request.url.encodedPath == "/v1/video"
        val acceptedAnonymousSource =
            request.url.scheme == "http" && request.url.host == "trackermv.kugou.com" &&
                request.url.encodedPath == "/interface/index"
        require(acceptedGateway || acceptedAnonymousDetail || acceptedAnonymousSource) {
            "Lite VIDEO-1 Provider dispatch target is not an accepted Lite 5.2.9 authority"
        }
        require(request.header("Authorization") == null && request.header("Cookie") == null &&
            request.header("Proxy-Authorization") == null) {
            "Lite VIDEO-1 Provider dispatch must not forward credentials"
        }
        return client.newCall(request).execute().use { response ->
            LiteVideoProviderHttpResponse(
                statusCode = response.code,
                body = response.body?.string().orEmpty(),
            )
        }
    }
}

internal fun defaultLiteVideoProviderClient(): OkHttpClient =
    OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

private object LiteVideoProviderDispatchExecutor : Executor {
    private val delegate = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "samoyed-lite-video-provider").apply { isDaemon = true }
    }

    override fun execute(command: Runnable) = delegate.execute(command)
}

/**
 * Actual Lite VIDEO-1 transport. Every phase re-reads current authority, builds the accepted
 * original 5.2.9 request, performs exactly one HTTP exchange, rechecks authority, then returns the
 * body under the Owner-generated exchange id. It has no Standard/generic fallback.
 */
internal class LiteVideoRealDispatcher(
    private val authorityProvider: LiteVideoRealPlaybackAuthorityProvider,
    private val http: LiteVideoProviderHttpExecutor = OkHttpLiteVideoProviderHttpExecutor(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val executor: Executor = LiteVideoProviderDispatchExecutor,
) : LiteVideoMvTransport {
    override fun dispatch(request: LiteVideoMvRequest, complete: (LiteVideoMvReply) -> Unit) {
        executor.execute {
            try {
                dispatchBlocking(request, complete)
            } catch (failure: DispatcherFailureException) {
                complete(
                    LiteVideoMvReply(
                        exchangeId = request.exchangeId,
                        body = "",
                        failure = failure.error,
                    ),
                )
            } catch (_: SocketTimeoutException) {
                complete(
                    LiteVideoMvReply(
                        exchangeId = request.exchangeId,
                        body = "",
                        failure = RemoteDataError.Timeout,
                    ),
                )
            } catch (_: Exception) {
                complete(
                    LiteVideoMvReply(
                        exchangeId = request.exchangeId,
                        body = "",
                        failure = RemoteDataError.Network,
                    ),
                )
            }
        }
    }

    private fun dispatchBlocking(
        request: LiteVideoMvRequest,
        complete: (LiteVideoMvReply) -> Unit,
    ) {
        val authority = authorityProvider.current()
            ?: throw DispatcherFailureException(RemoteDataError.AuthRequired)
        require(authority.matches(request.selection)) {
            "Current Lite VIDEO-1 authority does not match the selected operation"
        }

        val leaf = LiteVideoDirectSourceLeaf(clockSeconds)
        val prepared = when (request.phase) {
            LiteVideoMvPhase.DETAIL ->
                leaf.detail(
                    authority.deviceContext,
                    request.selection.mvId,
                    request.selection.searchMkvHash,
                )
            LiteVideoMvPhase.PRIVILEGE -> {
                val hash = request.renditionHash
                    ?: throw IOException("Privilege dispatch requires the Detail-qualified rendition hash")
                leaf.privilege(
                    authority.deviceContext,
                    LiteVideoQualifiedHash.Privilege(
                        backend = LiteVideoBackend.LITE,
                        value = hash,
                        endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                        qualification = LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION,
                    ),
                    request.selection.mvId,
                )
            }
            LiteVideoMvPhase.SOURCE -> {
                val hash = request.renditionHash
                    ?: throw IOException("Source dispatch requires the Detail-qualified rendition hash")
                leaf.source(
                    authority.deviceContext,
                    LiteVideoQualifiedHash.Rendition(
                        backend = LiteVideoBackend.LITE,
                        value = hash,
                        endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                        qualification = LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION,
                    ),
                )
            }
        }
        check(prepared.providerDispatchAllowed &&
            prepared.endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND) {
            "Synthetic/offline Lite request cannot reach Provider dispatch"
        }

        val response = http.execute(prepared.request)
        if (response.statusCode !in 200..299) {
            val mapped = when (response.statusCode) {
                401 -> RemoteDataError.AuthRequired
                403 -> RemoteDataError.AccessDenied
                404 -> RemoteDataError.NotFound
                429 -> RemoteDataError.RateLimited
                599 -> if (response.body.contains("Timeout", ignoreCase = true)) {
                    RemoteDataError.Timeout
                } else {
                    RemoteDataError.Network
                }
                else -> RemoteDataError.ProviderFailure(response.statusCode, null)
            }
            throw DispatcherFailureException(mapped)
        }

        val after = authorityProvider.current()
        if (after != authority || !after.matches(request.selection)) {
            complete(
                LiteVideoMvReply(
                    exchangeId = request.exchangeId,
                    body = "",
                    failure = RemoteDataError.AuthRequired,
                ),
            )
            return
        }
        complete(
            LiteVideoMvReply(
                exchangeId = request.exchangeId,
                body = response.body,
                sourceResponseProfile = when {
                    authority.deviceContext.authenticatedContext != null ->
                        LiteVideoSourceResponseProfile.R6_REGISTERED_SOURCE
                    authority.deviceContext.kind == LiteVideoContextKind.ANONYMOUS_LITE_529 ->
                        LiteVideoSourceResponseProfile.ORIGINAL_LITE_529_ANONYMOUS_FOREGROUND
                    else -> LiteVideoSourceResponseProfile.R6_REGISTERED_SOURCE
                },
            ),
        )
    }

    private class DispatcherFailureException(val error: RemoteDataError) : RuntimeException()
}
