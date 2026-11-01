package com.wenking.samoyedmusic.data.remote.kugou

import android.app.Application
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedSessionSideEffectResult
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntimes
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSessionSideEffectLease
import com.wenking.samoyedmusic.feature.download.DownloadSessionSideEffectResult
import com.wenking.samoyedmusic.feature.download.DownloadSourceAuthorityScope
import com.wenking.samoyedmusic.feature.download.DownloadSourceDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceRepository
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceFailure
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRepository
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceResult
import com.wenking.samoyedmusic.playback.PlaybackSourceContext

internal class KugouCloudDownloadSourceRepository(
    private val currentContext: (KugouBackend) -> AuthenticatedRequestContext?,
    private val isCurrent: (KugouBackend, AuthenticatedRequestContext) -> Boolean,
    private val leaseFor: (KugouBackend, AuthenticatedRequestContext) -> DownloadSessionSideEffectLease,
    private val playbackSources: CloudPlaybackSourceRepository,
) : DownloadSourceRepository {
    override suspend fun resolve(request: DownloadRequestIdentity): DownloadSourceResult {
        val native = request.nativeCloud
            ?: return DownloadSourceResult.Failure(DownloadSourceFailure.InvalidSource("Not a Cloud-native request."))
        val context = currentContext(native.backend)
            ?: return DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))
        if (
            context.accountIdentity != native.accountIdentity ||
            context.sessionNamespace != native.sessionNamespace ||
            context.sessionGeneration != native.sessionGeneration ||
            !isCurrent(native.backend, context)
        ) {
            return DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))
        }
        val sourceContext = PlaybackSourceContext.PrivateMusicCloudResolution(
            membershipId = com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId(
                accountIdentity = native.accountIdentity,
                providerKvId = native.providerKvId,
                sessionNamespace = native.sessionNamespace,
            ),
            sourceRef = CloudPlaybackSourceRef(
                providerHash = native.normalizedProviderHash,
                audioId = native.audioId,
                albumAudioId = native.albumAudioId,
                fileName = native.fileName,
            ),
        )
        return when (val resolved = playbackSources.resolve(context, sourceContext)) {
            is CloudPlaybackSourceResult.Failure -> DownloadSourceResult.Failure(resolved.failure.toDownloadFailure())
            is CloudPlaybackSourceResult.Success -> {
                if (!isCurrent(native.backend, context)) {
                    DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))
                } else {
                    val extension = native.fileName
                        ?.substringAfterLast('.', "")
                        ?.trim()
                        ?.lowercase()
                        ?.takeIf { it.matches(Regex("[a-z0-9]{1,8}")) }
                        ?: extensionFromUri(resolved.source.uri)
                    val container = when (extension) {
                        "mp3" -> DownloadContainerFamily.Mp3
                        "flac" -> DownloadContainerFamily.Flac
                        "m4a", "aac", "ogg", "oga", "opus", "wav", "wma" ->
                            DownloadContainerFamily.ProviderOriginal
                        else -> DownloadContainerFamily.Unknown
                    }
                    DownloadSourceResult.Success(
                        DownloadSourceDescriptor(
                            requestIdentity = request,
                            requestedQuality = AudioQuality.Unknown,
                            resolvedQuality = AudioQuality.Unknown,
                            providerRenditionHash = native.normalizedProviderHash,
                            containerFamily = container,
                            extension = extension ?: "bin",
                            bitrate = native.bitrate,
                            expectedFileSize = native.expectedFileSize,
                            durationMs = native.durationMs,
                            sourceCandidates = listOf(resolved.source.uri),
                            providerFallback = true,
                            authorityScope = DownloadSourceAuthorityScope.CurrentAccountSession,
                            providerHashIsVerifiedChecksum = false,
                            transferSessionCurrent = { isCurrent(native.backend, context) },
                            transferSessionLease = leaseFor(native.backend, context),
                        ),
                    )
                }
            }
        }
    }

    private fun extensionFromUri(uri: String): String? =
        runCatching { java.net.URI(uri).path.substringAfterLast('.', "").lowercase() }
            .getOrNull()
            ?.takeIf { it.matches(Regex("[a-z0-9]{1,8}")) }

    companion object {
        fun production(application: Application): KugouCloudDownloadSourceRepository {
            val runtimes = ProductionAuthRuntimes.production(application)
            fun runtime(backend: KugouBackend) = when (backend) {
                KugouBackend.STANDARD -> runtimes.standard
                KugouBackend.LITE -> runtimes.lite
            }
            val sources = BackendCloudPlaybackSourceRepository(
                standard = KugouCloudPlaybackSourceRepository(
                    expectedNamespace = KugouSessionNamespace.STANDARD,
                    requestFactory = ::cloudPlaybackRequest,
                    isCurrent = runtimes.standard::isCurrent,
                ),
                lite = KugouCloudPlaybackSourceRepository(
                    expectedNamespace = KugouSessionNamespace.LITE,
                    requestFactory = ::liteCloudPlaybackRequest,
                    isCurrent = runtimes.lite::isCurrent,
                ),
            )
            return KugouCloudDownloadSourceRepository(
                currentContext = { runtime(it).authenticatedRequestContext },
                isCurrent = { backend, context -> runtime(backend).isCurrent(context) },
                leaseFor = { backend, context ->
                    val authRuntime = runtime(backend)
                    object : DownloadSessionSideEffectLease {
                        override fun isCurrent(): Boolean = authRuntime.isCurrent(context)
                        override fun <T> runIfCurrent(action: () -> T): DownloadSessionSideEffectResult<T> =
                            when (val result = authRuntime.runSessionSideEffectIfCurrent(context, action)) {
                                is AuthenticatedSessionSideEffectResult.Current ->
                                    DownloadSessionSideEffectResult.Current(result.value)
                                AuthenticatedSessionSideEffectResult.Stale ->
                                    DownloadSessionSideEffectResult.Stale
                            }
                    }
                },
                playbackSources = sources,
            )
        }
    }
}

private fun CloudPlaybackSourceFailure.toDownloadFailure(): DownloadSourceFailure = when (this) {
    CloudPlaybackSourceFailure.StaleSession,
    CloudPlaybackSourceFailure.AuthRequired,
    -> DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)
    CloudPlaybackSourceFailure.Network -> DownloadSourceFailure.Transport(RemoteDataError.Network)
    CloudPlaybackSourceFailure.Timeout -> DownloadSourceFailure.Transport(RemoteDataError.Timeout)
    CloudPlaybackSourceFailure.RateLimited -> DownloadSourceFailure.Transport(RemoteDataError.RateLimited)
    CloudPlaybackSourceFailure.SourceMissing -> DownloadSourceFailure.SourceMissing
    CloudPlaybackSourceFailure.InvalidResponse -> DownloadSourceFailure.InvalidResponse
    CloudPlaybackSourceFailure.MediaSourceFailed -> DownloadSourceFailure.SourceMissing
    is CloudPlaybackSourceFailure.ProviderFailure ->
        DownloadSourceFailure.ProviderFailure(code?.let { "HTTP/provider $it" })
}
