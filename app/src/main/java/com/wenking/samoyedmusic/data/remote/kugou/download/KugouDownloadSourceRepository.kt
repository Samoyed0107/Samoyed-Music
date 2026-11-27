package com.wenking.samoyedmusic.data.remote.kugou.download

import android.util.Log
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSourceDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadSourceAuthorityScope
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceRepository
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import com.wenking.samoyedmusic.feature.download.StandardDownloadVerificationScope
import com.wenking.samoyedmusic.core.model.Song
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal class KugouDownloadSourceRepository(
    context: KugouAnonymousContext = KugouAnonymousContext(),
    httpClient: KugouHttpClient = KugouHttpClient(),
    private val privilegeDataSource: KugouDownloadPrivilegeDataSource = KugouDownloadPrivilegeRemoteDataSource(
        httpClient = httpClient,
        requestFactory = KugouDownloadPrivilegeRequestFactory(context),
    ),
    private val sourceDataSource: KugouDownloadSourceDataSource = KugouDownloadSourceRemoteDataSource(
        httpClient = httpClient,
        requestFactory = KugouDownloadSourceRequestFactory(context),
    ),
    private val authenticatedSourceDataSource: KugouAuthenticatedDownloadSourceDataSource? = null,
    private val standardPrivilegeAuthority: StandardDownloadPrivilegeAuthority? = null,
    private val liteDownloadAuthority: LiteDownloadAuthority? = null,
) : DownloadSourceRepository, StandardDownloadVerificationScope {
    override suspend fun <T> withVerificationContext(
        song: Song,
        operationGeneration: Long,
        block: suspend () -> T,
    ): T {
        val query = DownloadCapabilityQuery.fromSong(song) ?: return block()
        return withContext(StandardDownloadVerificationContext(query, operationGeneration)) { block() }
    }

    override suspend fun resolve(request: DownloadRequestIdentity): DownloadSourceResult {
        coroutineContext.ensureActive()
        if (request.nativeAlbum == null && (request.songRef?.provider != RemoteCatalogProvider.Kugou ||
            request.songRef.entityKind != RemoteCatalogEntityKind.Song)
        ) {
            return DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource("Unsupported remote catalog identity."),
            )
        }

        val contentKey = request.providerContentKey.trim().lowercase()
        val isLiteRequest =
            request.backendProvenance == KugouBackendProvenance.Known(KugouBackend.LITE)
        if (isLiteRequest && liteDownloadAuthority != null) {
            return liteDownloadAuthority.resolve(request)
        }
        val accountAuthority = standardPrivilegeAuthority
        val accountSnapshot = if (!isLiteRequest) {
            if (request.backendProvenance != KugouBackendProvenance.Known(KugouBackend.STANDARD) || accountAuthority == null) {
                return DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))
            }
            val query = DownloadCapabilityQuery(request.songRef, contentKey)
            when (val result = coroutineContext[StandardDownloadVerificationContext]?.fetch(accountAuthority, query)
                ?: accountAuthority.fetch(query)) {
                is RemoteDataResult.Failure -> return DownloadSourceResult.Failure(result.error.toDownloadFailure())
                is RemoteDataResult.Success -> result.value
            }
        } else null
        fun authorityCurrent(): Boolean = accountSnapshot == null || accountAuthority?.isCurrent(accountSnapshot) == true
        fun stale() = DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))
        if (!authorityCurrent()) return stale()
        val privilege = accountSnapshot?.evidence ?: when (val result = privilegeDataSource.fetch(contentKey)) {
            is RemoteDataResult.Failure -> return DownloadSourceResult.Failure(result.error.toDownloadFailure())
            is RemoteDataResult.Success -> result.value
        }
        val requestedCapability = privilege.capabilities[request.requestedQuality]
        if (!isLiteRequest && requestedCapability == null) {
            return DownloadSourceResult.Failure(DownloadSourceFailure.InvalidSource("Requested Download rendition is not advertised."))
        }
        val requestedAccess = requestedCapability?.access
        if (isLiteRequest) {
            if (requestedCapability == null ||
                request.requestedQuality != AudioQuality.Standard ||
                !requestedCapability.providerRenditionHash.equals(contentKey, ignoreCase = true)
            ) {
                return DownloadSourceResult.Failure(
                    DownloadSourceFailure.InvalidSource(
                        "Lite Standard rendition is not verified by Download privilege.",
                    ),
                )
            }
            if (requestedAccess != DownloadAccess.Free) {
                return DownloadSourceResult.Failure(
                    DownloadSourceFailure.AccessRestricted(requestedAccess ?: DownloadAccess.Unresolved),
                )
            }
        }
        val useAuthenticatedSource = !isLiteRequest && (
            requestedAccess == DownloadAccess.VipRequired ||
                requestedAccess == DownloadAccess.AuthRequired ||
                requestedAccess == DownloadAccess.ExactSourceCandidate ||
                requestedAccess == DownloadAccess.Unresolved
            )
        if (requestedAccess is DownloadAccess.Unavailable) {
            return DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(requestedAccess))
        }

        coroutineContext.ensureActive()
        if (!authorityCurrent()) return stale()
        val sourceHash = requestedCapability?.providerRenditionHash ?: contentKey
        val source = if (useAuthenticatedSource) {
            val authenticated = authenticatedSourceDataSource
                ?: return DownloadSourceResult.Failure(
                    DownloadSourceFailure.AccessRestricted(requireNotNull(requestedAccess)),
                )
            val songRef = requireNotNull(request.songRef)
            val identityLookup = KugouAudioIdentityLookup(
                mixSongId = songRef.nativeId,
                expectedStandardHash = privilege.capabilities[AudioQuality.Standard]?.providerRenditionHash,
                knownAlbumId = null,
                expectedQualityHashes = mapOf(request.requestedQuality to sourceHash),
                strictQualityHashes = true,
            )
            when (val result = authenticated.fetchWithIdentity(
                fileHash = sourceHash,
                requestedQuality = request.requestedQuality,
                identityLookup = identityLookup,
            )) {
                is KugouAuthenticatedTrackerDataResult.Failure ->
                    return DownloadSourceResult.Failure(result.failure.toDownloadFailure())
                is KugouAuthenticatedTrackerDataResult.Success -> result.value
            }
        } else {
            when (val result = sourceDataSource.fetch(sourceHash, request.requestedQuality)) {
                is RemoteDataResult.Failure -> return DownloadSourceResult.Failure(result.error.toDownloadFailure())
                is RemoteDataResult.Success -> result.value
            }
        }
        coroutineContext.ensureActive()
        if (!authorityCurrent()) return stale()
        if (requestedAccess == DownloadAccess.ExactSourceCandidate) {
            // Diagnostic metadata only. Never emit signed URLs, credentials, or bodies.
            runCatching {
                Log.i("R41SourceProbe", "quality=${request.requestedQuality} requestedHash=$sourceHash " +
                    "status=${source.status} errcode=${source.errcode} errorCode=${source.errorCode} " +
                    "fail=${source.failProcess} returnedHash=${source.hash} marker=${source.qualityMarker} " +
                    "extension=${source.extName} fallback=${source.isHashBackup} current=${authorityCurrent()}")
            }
        }
        providerFailure(source)?.let { return DownloadSourceResult.Failure(it) }
        if (source.status != 1) {
            return DownloadSourceResult.Failure(
                DownloadSourceFailure.ProviderFailure(source.error ?: "Kugou Download source status ${source.status}"),
            )
        }

        val renditionHash = source.hash?.trim()?.lowercase()?.takeIf { it.matches(HASH_PATTERN) }
            ?: return DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource("Provider Download rendition hash is missing or malformed."),
            )
        if (isLiteRequest && renditionHash != contentKey) {
            return DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource("Lite source changed the verified Standard rendition."),
            )
        }
        val rawCandidates = source.urls + source.backupUrls
        if (rawCandidates.isEmpty()) {
            return DownloadSourceResult.Failure(DownloadSourceFailure.InvalidResponse)
        }
        val candidates = normalizeCandidates(rawCandidates)
        if (candidates.isEmpty()) {
            return DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource(
                    "Provider Download source candidates are missing, malformed, or rejected by URL policy.",
                ),
            )
        }
        val extension = source.extName?.trim()?.lowercase()?.removePrefix(".")?.takeIf(String::isNotEmpty)
            ?: inferAudioExtensionFromCandidates(candidates)
            ?: ""

        val resolvedCapability = privilege.capabilities.values.firstOrNull { capability ->
            capability.providerRenditionHash.equals(renditionHash, ignoreCase = true)
        } ?: return DownloadSourceResult.Failure(
            DownloadSourceFailure.InvalidSource(
                "Resolved provider rendition is not advertised by Download privilege.",
            ),
        )
        val resolvedQuality = resolvedCapability.quality
        if (!isLiteRequest && (resolvedQuality != request.requestedQuality ||
                !renditionHash.equals(sourceHash, true))
        ) {
            return DownloadSourceResult.Failure(DownloadSourceFailure.InvalidSource("Standard source changed the requested rendition."))
        }
        if (isLiteRequest &&
            (resolvedQuality != AudioQuality.Standard || resolvedCapability.access != DownloadAccess.Free)
        ) {
            return DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource("Lite source no longer matches verified free Standard authority."),
            )
        }
        when (val resolvedAccess = resolvedCapability.access) {
            DownloadAccess.Free -> Unit
            DownloadAccess.VipRequired,
            DownloadAccess.AuthRequired,
            DownloadAccess.ExactSourceCandidate,
            DownloadAccess.Unresolved,
            -> if (!useAuthenticatedSource) {
                return DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(resolvedAccess))
            }
            is DownloadAccess.Unavailable,
            -> return DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(resolvedAccess))
        }
        val container = when (extension) {
            "mp3" -> DownloadContainerFamily.Mp3
            "flac" -> DownloadContainerFamily.Flac
            in PROVIDER_ORIGINAL_AUDIO_EXTENSIONS -> DownloadContainerFamily.ProviderOriginal
            else -> DownloadContainerFamily.Unknown
        }
        if (requestedAccess == DownloadAccess.ExactSourceCandidate || requestedAccess == DownloadAccess.Unresolved) {
            val rawQualityMarker = source.qualityMarker?.trim()?.lowercase()
            val declaredQuality = downloadProviderQuality(rawQualityMarker)
            val hasConflictingQualityMarker = when (rawQualityMarker) {
                null, "", "0" -> false
                else -> declaredQuality != request.requestedQuality
            }
            if (hasConflictingQualityMarker) {
                return DownloadSourceResult.Failure(
                    DownloadSourceFailure.InvalidSource("VIP candidate source quality marker mismatch."),
                )
            }
        }
        val fallback = resolvedQuality != request.requestedQuality ||
            (source.isHashBackup == 1 && !renditionHash.equals(sourceHash, true))
        coroutineContext.ensureActive()
        if (!authorityCurrent()) return stale()
        return DownloadSourceResult.Success(
            DownloadSourceDescriptor(
                requestIdentity = request,
                requestedQuality = request.requestedQuality,
                resolvedQuality = resolvedQuality,
                providerRenditionHash = renditionHash,
                containerFamily = container,
                extension = extension,
                bitrate = source.bitRate?.takeIf { it >= 0 },
                expectedFileSize = source.fileSize?.takeIf { it >= 0L },
                durationMs = source.timeLength?.takeIf { it >= 0L },
                sourceCandidates = candidates,
                providerFallback = fallback,
                authorityScope = if (accountSnapshot != null) {
                    DownloadSourceAuthorityScope.CurrentAccountSession
                } else {
                    DownloadSourceAuthorityScope.PublicSource
                },
                providerHashIsVerifiedChecksum = false,
            ),
        )
    }
}

internal fun resolveDownloadQuality(
    source: KugouDownloadSourceEvidence,
    privilege: KugouDownloadPrivilegeEvidence,
): AudioQuality {
    val sourceHash = source.hash?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
    if (sourceHash != null) {
        privilege.capabilities.entries.firstOrNull { (_, capability) ->
            capability.providerRenditionHash.equals(sourceHash, ignoreCase = true)
        }?.let { return it.key }
    }
    val extension = source.extName?.trim()?.lowercase()?.removePrefix(".")
    return when {
        extension == "mp3" && source.bitRate in 120_000..136_000 -> AudioQuality.Standard
        extension == "mp3" && source.bitRate in 300_000..340_000 -> AudioQuality.HighQuality
        else -> AudioQuality.Unknown
    }
}

private fun providerFailure(source: KugouDownloadSourceEvidence): DownloadSourceFailure? {
    if (source.errorCode == 35104 || source.errcode == 40002) return DownloadSourceFailure.SourceMissing
    if (source.status == 2 && source.errcode == 20028) {
        return DownloadSourceFailure.RiskVerificationRequired
    }
    if (source.error?.contains("illegal key", ignoreCase = true) == true || source.errcode == 20006) {
        return DownloadSourceFailure.ProviderFailure(source.error ?: "Invalid Download source signature/key.")
    }
    if (source.status == 2 && source.failProcess.any { it == "pkg" || it == "buy" }) {
        return DownloadSourceFailure.AccessRestricted(DownloadAccess.Unavailable(source.error))
    }
    return null
}

private fun RemoteDataError.toDownloadFailure(): DownloadSourceFailure = when (this) {
    RemoteDataError.AuthRequired -> DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)
    RemoteDataError.AccessDenied -> DownloadSourceFailure.AccessRestricted(DownloadAccess.Unavailable("Access denied."))
    RemoteDataError.InvalidResponse -> DownloadSourceFailure.InvalidResponse
    RemoteDataError.NotFound -> DownloadSourceFailure.SourceMissing
    is RemoteDataError.ProviderFailure -> DownloadSourceFailure.ProviderFailure(message)
    else -> DownloadSourceFailure.Transport(this)
}

private fun KugouAuthenticatedTrackerFailure.toDownloadFailure(): DownloadSourceFailure = when (this) {
    KugouAuthenticatedTrackerFailure.HydrationUnauthorized,
    KugouAuthenticatedTrackerFailure.Restoring,
    KugouAuthenticatedTrackerFailure.LoggedOut,
    is KugouAuthenticatedTrackerFailure.ReAuthRequired,
    KugouAuthenticatedTrackerFailure.StaleSession,
    -> DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)
    KugouAuthenticatedTrackerFailure.AccessDenied ->
        DownloadSourceFailure.AccessRestricted(DownloadAccess.Unavailable("Access denied."))
    KugouAuthenticatedTrackerFailure.RateLimited -> DownloadSourceFailure.Transport(RemoteDataError.RateLimited)
    KugouAuthenticatedTrackerFailure.SourceMissing -> DownloadSourceFailure.SourceMissing
    is KugouAuthenticatedTrackerFailure.PreFinalSourceMissing -> DownloadSourceFailure.InvalidResponse
    KugouAuthenticatedTrackerFailure.IdentityHydrationSourceMissing -> DownloadSourceFailure.InvalidResponse
    KugouAuthenticatedTrackerFailure.InvalidResponse -> DownloadSourceFailure.InvalidResponse
    KugouAuthenticatedTrackerFailure.Transport -> DownloadSourceFailure.Transport(RemoteDataError.Network)
    is KugouAuthenticatedTrackerFailure.ProviderFailure ->
        DownloadSourceFailure.ProviderFailure("Authenticated tracker provider status ${statusCode ?: "unknown"}.")
    is KugouAuthenticatedTrackerFailure.TransientAuthFailure -> when (error) {
        AuthFailure.Network -> DownloadSourceFailure.Transport(RemoteDataError.Network)
        AuthFailure.Timeout -> DownloadSourceFailure.Transport(RemoteDataError.Timeout)
        AuthFailure.RateLimited -> DownloadSourceFailure.Transport(RemoteDataError.RateLimited)
        AuthFailure.InvalidResponse -> DownloadSourceFailure.InvalidResponse
        is AuthFailure.ProviderFailure -> DownloadSourceFailure.ProviderFailure(error.message)
        AuthFailure.AccessDenied -> DownloadSourceFailure.AccessRestricted(DownloadAccess.Unavailable("Access denied."))
        else -> DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)
    }
}

private fun normalizeCandidates(rawCandidates: List<String>): List<String> = rawCandidates
    .mapNotNull(::normalizeDownloadCandidate)
    .distinct()

private fun normalizeDownloadCandidate(raw: String): String? {
    val candidate = raw.trim().takeIf(String::isNotEmpty) ?: return null
    val parsed = try {
        URI(candidate)
    } catch (_: URISyntaxException) {
        return null
    }
    val host = parsed.host?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
    if (parsed.userInfo != null || parsed.fragment != null) return null
    return when (parsed.scheme?.lowercase()) {
        "https" -> if (parsed.port in setOf(-1, 443)) parsed.toASCIIString() else null
        "http" -> if (host in TRUSTED_KUGOU_DOWNLOAD_HTTP_HOSTS && parsed.port in setOf(-1, 80)) {
            parsed.toASCIIString()
        } else {
            null
        }
        else -> null
    }
}

private fun inferAudioExtensionFromCandidates(candidates: List<String>): String? {
    candidates.forEach { candidate ->
        val path = runCatching { URI(candidate).path }.getOrNull().orEmpty()
        val ext = path.substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
        if (ext in KNOWN_DOWNLOAD_AUDIO_EXTENSIONS) return ext
    }
    return null
}

private val PROVIDER_ORIGINAL_AUDIO_EXTENSIONS = setOf("m4a", "aac", "ogg", "oga", "opus", "wav", "wma")
private val KNOWN_DOWNLOAD_AUDIO_EXTENSIONS = setOf("mp3", "flac") + PROVIDER_ORIGINAL_AUDIO_EXTENSIONS

private val TRUSTED_KUGOU_DOWNLOAD_HTTP_HOSTS = setOf(
    "fsandroid.kugou.com",
    "fsmobile.tx.kugou.com",
    "fsandroid.tx.kugou.com",
    "fsmobile.kugou.com",
    "fs.youthandroid2.kugou.com",
    "fs.youthandroid.kugou.com",
)
private val HASH_PATTERN = Regex("[0-9a-f]{32}")
