package com.wenking.samoyedmusic.feature.account.purchased

import android.util.Log
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumLeafRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumRealResponse
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumParsed
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import com.wenking.samoyedmusic.data.remote.kugou.newKugouLiteAlbumAnonymousContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import java.util.UUID
import okhttp3.Request

/**
 * Exact, provider-backed item/rendition facts established by the playback owner before Purchased
 * authority is consulted. This is capability evidence, not VIP entitlement and not a source URL.
 */
internal data class PurchasedPlaybackProbe(
    val albumAudioId: Long,
    val albumId: Long?,
    val baseHash: String,
    val renditionQuality: AudioQuality,
    val renditionHash: String,
) {
    init {
        require(albumAudioId > 0L)
        require(albumId == null || albumId > 0L)
        require(renditionQuality.isProviderRequestable)
        require(PLAYBACK_HASH.matches(baseHash))
        require(PLAYBACK_HASH.matches(renditionHash))
    }

    fun trackIdentity(): PurchasedTrackIdentity = PurchasedTrackIdentity(
        providerCatalogRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            albumAudioId.toString(),
        ),
        baseHash = baseHash.lowercase(),
        renditionHashes = mapOf(renditionQuality to renditionHash.lowercase()),
        albumAudioId = albumAudioId,
        albumId = albumId,
    )
}

internal sealed interface PurchasedPlaybackEvidenceResult {
    data class Current(val evidence: PurchasedContentEvidence) : PurchasedPlaybackEvidenceResult
    data object NotPurchased : PurchasedPlaybackEvidenceResult
    data object Stale : PurchasedPlaybackEvidenceResult
    data class Unavailable(val failure: PurchasedReadFailure) : PurchasedPlaybackEvidenceResult
    data object InvalidIdentity : PurchasedPlaybackEvidenceResult
}

internal fun interface PurchasedPlaybackEvidenceSource {
    suspend fun lookup(
        context: AuthenticatedRequestContext,
        probe: PurchasedPlaybackProbe,
    ): PurchasedPlaybackEvidenceResult
}

/**
 * Download-specific use of current Purchased content evidence.
 *
 * The Provider Download privilege/source remains final authority. The hash carried here is the
 * fresh Download rendition being verified; Purchased catalog hash aliases are deliberately not
 * used as a local veto for the candidate lookup.
 */
internal data class PurchasedDownloadProbe(
    val albumAudioId: Long,
    val albumId: Long?,
    val requestedQuality: AudioQuality,
    val providerContentHash: String,
) {
    init {
        require(albumAudioId > 0L)
        require(albumId == null || albumId > 0L)
        require(requestedQuality.isProviderRequestable)
        require(PLAYBACK_HASH.matches(providerContentHash))
    }
}

internal fun interface PurchasedDownloadEvidenceSource {
    suspend fun lookup(
        context: AuthenticatedRequestContext,
        probe: PurchasedDownloadProbe,
    ): PurchasedPlaybackEvidenceResult
}

internal fun PurchasedContentEvidence.matchesDownloadProbe(
    context: AuthenticatedRequestContext,
    probe: PurchasedDownloadProbe,
    expectedNamespace: KugouSessionNamespace,
): Boolean {
    if (backendNamespace != expectedNamespace || !authority().matches(context)) return false
    val stored = trackIdentity.normalized()
    if (stored.albumAudioId != probe.albumAudioId) return false
    if (stored.albumId != null && probe.albumId != null && stored.albumId != probe.albumId) return false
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

internal sealed interface PurchasedAlbumMembershipResult {
    data object NotMember : PurchasedAlbumMembershipResult
    data object InvalidIdentity : PurchasedAlbumMembershipResult
    data class Unavailable(val failure: PurchasedReadFailure) : PurchasedAlbumMembershipResult
    data class Current(
        val albumId: Long,
        val albumAudioId: Long,
    ) : PurchasedAlbumMembershipResult
}

internal fun interface PurchasedAlbumMembershipVerifier {
    suspend fun verify(
        album: PurchasedAlbumRecord,
        probe: PurchasedPlaybackProbe,
    ): PurchasedAlbumMembershipResult
}

internal class KugouPurchasedAlbumMembershipVerifier(
    private val execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse> = KugouHttpClient()::execute,
    private val contextSeed: () -> String = { UUID.randomUUID().toString() },
    private val pageSize: Int = 100,
    private val maxPages: Int = 10,
) : PurchasedAlbumMembershipVerifier {
    init {
        require(pageSize in 1..100)
        require(maxPages in 1..100)
    }

    override suspend fun verify(
        album: PurchasedAlbumRecord,
        probe: PurchasedPlaybackProbe,
    ): PurchasedAlbumMembershipResult {
        if (probe.albumId != album.identity.albumId) return PurchasedAlbumMembershipResult.InvalidIdentity
        val albumId = LiteAlbumId.of(album.identity.albumId)
        val requests = runCatching {
            KugouLiteAlbumLeafRequestFactory(newKugouLiteAlbumAnonymousContext(contextSeed()))
        }.getOrElse {
            return PurchasedAlbumMembershipResult.Unavailable(PurchasedReadFailure.Transport)
        }
        val seenAlbumAudioIds = linkedSetOf<Long>()
        var matched: LiteAlbumSongMember? = null
        var expectedTotal: Long? = null
        var fetched = 0L

        for (page in 1..maxPages) {
            val response = when (val result = execute(requests.songs(albumId, page, pageSize))) {
                is RemoteDataResult.Failure ->
                    return PurchasedAlbumMembershipResult.Unavailable(PurchasedReadFailure.Transport)
                is RemoteDataResult.Success -> result.value
            }
            val parsed = KugouLiteAlbumRealResponse.songs(
                albumId,
                page,
                pageSize,
                response.statusCode,
                response.body,
            )
            val songPage = when (parsed) {
                is LiteAlbumParsed.Success -> parsed.value
                is LiteAlbumParsed.HttpError ->
                    return PurchasedAlbumMembershipResult.Unavailable(
                        PurchasedReadFailure.ProviderFailure(parsed.statusCode, "HTTP " + parsed.statusCode),
                    )
                is LiteAlbumParsed.ProviderBusinessError ->
                    return PurchasedAlbumMembershipResult.Unavailable(
                        PurchasedReadFailure.ProviderFailure(parsed.errorCode, parsed.message),
                    )
                is LiteAlbumParsed.TransportError ->
                    return PurchasedAlbumMembershipResult.Unavailable(PurchasedReadFailure.Transport)
                is LiteAlbumParsed.IdentityMismatch,
                is LiteAlbumParsed.MalformedNativeIdentity ->
                    return PurchasedAlbumMembershipResult.InvalidIdentity
                is LiteAlbumParsed.SchemaMismatch,
                is LiteAlbumParsed.Unavailable ->
                    return PurchasedAlbumMembershipResult.Unavailable(PurchasedReadFailure.InvalidResponse)
            }

            val declaredTotals = listOfNotNull(songPage.rootTotal, songPage.dataTotal).distinct()
            if (declaredTotals.size > 1) {
                return PurchasedAlbumMembershipResult.Unavailable(PurchasedReadFailure.InvalidResponse)
            }
            val pageTotal = declaredTotals.singleOrNull()
            if (expectedTotal == null) expectedTotal = pageTotal
            else if (pageTotal != null && expectedTotal != pageTotal) {
                return PurchasedAlbumMembershipResult.Unavailable(PurchasedReadFailure.InvalidResponse)
            }

            for (member in songPage.members) {
                if (!seenAlbumAudioIds.add(member.nativeAlbumAudioId)) {
                    return PurchasedAlbumMembershipResult.InvalidIdentity
                }
                if (member.nativeAlbumAudioId == probe.albumAudioId) {
                    if (matched != null) return PurchasedAlbumMembershipResult.InvalidIdentity
                    matched = member
                }
            }
            fetched += songPage.members.size
            val total = expectedTotal
            if (total != null) {
                if (fetched > total) {
                    return PurchasedAlbumMembershipResult.Unavailable(PurchasedReadFailure.InvalidResponse)
                }
                if (fetched == total) break
                if (songPage.members.size < pageSize) {
                    return PurchasedAlbumMembershipResult.Unavailable(PurchasedReadFailure.InvalidResponse)
                }
            } else if (songPage.members.size < pageSize) {
                break
            }
        }

        val member = matched ?: return PurchasedAlbumMembershipResult.NotMember
        return PurchasedAlbumMembershipResult.Current(
            albumId = album.identity.albumId,
            albumAudioId = member.nativeAlbumAudioId,
        )
    }
}

/**
 * Session-scoped production adapter over the existing Purchased provider read.
 *
 * Only complete, valid catalog snapshots are cached. The cache is authority-partitioned by
 * account + session generation + backend namespace through [PurchasedAuthority].
 */
internal class KugouPurchasedPlaybackEvidenceSource(
    private val runtime: ProductionAuthRuntime,
    private val repository: KugouPurchasedReadRepository = KugouPurchasedReadRepository(),
    private val albumMembershipVerifier: PurchasedAlbumMembershipVerifier = KugouPurchasedAlbumMembershipVerifier(),
) : PurchasedPlaybackEvidenceSource, PurchasedDownloadEvidenceSource {
    @Volatile
    private var cachedSnapshot: PurchasedCatalogSnapshot? = null

    override suspend fun lookup(
        context: AuthenticatedRequestContext,
        probe: PurchasedPlaybackProbe,
    ): PurchasedPlaybackEvidenceResult {
        purchasedPlaybackDiag(
            "PURCHASED_LOOKUP_START",
            "backend" to context.sessionNamespace.name,
            "session_current" to runtime.isCurrent(context).toString(),
            "album_id_present" to (probe.albumId != null).toString(),
        )
        if (context.sessionNamespace != runtime.sessionNamespace || !runtime.isCurrent(context)) {
            discardCache()
            purchasedPlaybackDiag(
                "PURCHASED_LOOKUP_RESULT",
                "backend" to context.sessionNamespace.name,
                "result" to "STALE",
            )
            return PurchasedPlaybackEvidenceResult.Stale
        }

        val authority = PurchasedAuthority.from(context)
        cachedSnapshot?.takeUnless { it.matches(authority) }?.let { discardCache() }
        val snapshot = cachedSnapshot
            ?.takeIf { it.matches(authority) }
            ?: when (val result = repository.readCatalog(context)) {
                is PurchasedReadResult.Failure -> {
                    if (!runtime.isCurrent(context)) return PurchasedPlaybackEvidenceResult.Stale
                    purchasedPlaybackDiag(
                        "PURCHASED_CATALOG_RESULT",
                        "backend" to context.sessionNamespace.name,
                        "result" to purchasedReadFailureCategory(result.failure),
                    )
                    return when (result.failure) {
                        PurchasedReadFailure.StaleSession -> PurchasedPlaybackEvidenceResult.Stale
                        PurchasedReadFailure.InvalidIdentity -> PurchasedPlaybackEvidenceResult.InvalidIdentity
                        else -> PurchasedPlaybackEvidenceResult.Unavailable(result.failure)
                    }
                }
                is PurchasedReadResult.Success -> {
                    if (!runtime.isCurrent(context) || !result.value.matches(authority)) {
                        return PurchasedPlaybackEvidenceResult.Stale
                    }
                    synchronized(this) {
                        if (runtime.isCurrent(context)) cachedSnapshot = result.value
                    }
                    purchasedPlaybackDiag(
                        "PURCHASED_CATALOG_RESULT",
                        "backend" to context.sessionNamespace.name,
                        "result" to "SUCCESS",
                    )
                    result.value
                }
            }

        if (!runtime.isCurrent(context) || !snapshot.matches(authority)) {
            return PurchasedPlaybackEvidenceResult.Stale
        }

        val songAlbumAudioMatch = snapshot.songs.any {
            it.evidence.trackIdentity.albumAudioId == probe.albumAudioId
        }
        val songAlbumIdMatch = probe.albumId != null && snapshot.songs.any {
            it.evidence.trackIdentity.albumId == probe.albumId
        }
        val albumRecordMatch = probe.albumId != null && snapshot.albums.any {
            it.identity.albumId == probe.albumId
        }
        purchasedPlaybackDiag(
            "PURCHASED_CATALOG_MATCH",
            "backend" to context.sessionNamespace.name,
            "songs_count" to snapshot.songs.size.coerceAtMost(9999).toString(),
            "albums_count" to snapshot.albums.size.coerceAtMost(9999).toString(),
            "song_album_audio_match" to songAlbumAudioMatch.toString(),
            "song_album_id_match" to songAlbumIdMatch.toString(),
            "album_record_match" to albumRecordMatch.toString(),
        )

        return when (val evidence = snapshot.evidenceFor(probe.trackIdentity())) {
            is PurchasedEvidenceState.CurrentPurchased -> {
                if (evidence.evidence.authority() == authority) {
                    purchasedPlaybackDiag(
                        "PURCHASED_LOOKUP_RESULT",
                        "backend" to context.sessionNamespace.name,
                        "result" to "CURRENT",
                    )
                    PurchasedPlaybackEvidenceResult.Current(evidence.evidence)
                } else {
                    purchasedPlaybackDiag(
                        "PURCHASED_LOOKUP_RESULT",
                        "backend" to context.sessionNamespace.name,
                        "result" to "STALE",
                    )
                    PurchasedPlaybackEvidenceResult.Stale
                }
            }
            PurchasedEvidenceState.NotPurchased -> {
                resolvePurchasedAlbumChild(context, authority, snapshot, probe)
            }
            PurchasedEvidenceState.InvalidIdentity -> {
                purchasedPlaybackDiag(
                    "PURCHASED_LOOKUP_RESULT",
                    "backend" to context.sessionNamespace.name,
                    "result" to "INVALID_IDENTITY",
                )
                PurchasedPlaybackEvidenceResult.InvalidIdentity
            }
            PurchasedEvidenceState.Stale -> {
                purchasedPlaybackDiag(
                    "PURCHASED_LOOKUP_RESULT",
                    "backend" to context.sessionNamespace.name,
                    "result" to "STALE",
                )
                PurchasedPlaybackEvidenceResult.Stale
            }
            PurchasedEvidenceState.Unknown -> {
                purchasedPlaybackDiag(
                    "PURCHASED_LOOKUP_RESULT",
                    "backend" to context.sessionNamespace.name,
                    "result" to "UNAVAILABLE_INVALID_RESPONSE",
                )
                PurchasedPlaybackEvidenceResult.Unavailable(PurchasedReadFailure.InvalidResponse)
            }
            is PurchasedEvidenceState.Unavailable -> {
                val failure = evidence.reason ?: PurchasedReadFailure.InvalidResponse
                purchasedPlaybackDiag(
                    "PURCHASED_LOOKUP_RESULT",
                    "backend" to context.sessionNamespace.name,
                    "result" to "UNAVAILABLE_" + purchasedReadFailureCategory(failure),
                )
                PurchasedPlaybackEvidenceResult.Unavailable(failure)
            }
        }
    }

    override suspend fun lookup(
        context: AuthenticatedRequestContext,
        probe: PurchasedDownloadProbe,
    ): PurchasedPlaybackEvidenceResult {
        if (context.sessionNamespace != runtime.sessionNamespace || !runtime.isCurrent(context)) {
            discardCache()
            return PurchasedPlaybackEvidenceResult.Stale
        }

        val authority = PurchasedAuthority.from(context)
        cachedSnapshot?.takeUnless { it.matches(authority) }?.let { discardCache() }
        val snapshot = cachedSnapshot
            ?.takeIf { it.matches(authority) }
            ?: when (val result = repository.readCatalog(context)) {
                is PurchasedReadResult.Failure -> {
                    if (!runtime.isCurrent(context)) return PurchasedPlaybackEvidenceResult.Stale
                    return when (result.failure) {
                        PurchasedReadFailure.StaleSession -> PurchasedPlaybackEvidenceResult.Stale
                        PurchasedReadFailure.InvalidIdentity -> PurchasedPlaybackEvidenceResult.InvalidIdentity
                        else -> PurchasedPlaybackEvidenceResult.Unavailable(result.failure)
                    }
                }
                is PurchasedReadResult.Success -> {
                    if (!runtime.isCurrent(context) || !result.value.matches(authority)) {
                        return PurchasedPlaybackEvidenceResult.Stale
                    }
                    synchronized(this) {
                        if (runtime.isCurrent(context)) cachedSnapshot = result.value
                    }
                    result.value
                }
            }

        if (!runtime.isCurrent(context) || !snapshot.matches(authority)) {
            return PurchasedPlaybackEvidenceResult.Stale
        }

        val sameNativeItem = snapshot.songs.filter {
            it.evidence.trackIdentity.albumAudioId == probe.albumAudioId
        }
        val compatibleSingles = sameNativeItem.filter {
            val purchasedAlbumId = it.evidence.trackIdentity.albumId
            purchasedAlbumId == null || probe.albumId == null || purchasedAlbumId == probe.albumId
        }
        if (sameNativeItem.isNotEmpty() && compatibleSingles.isEmpty()) {
            return PurchasedPlaybackEvidenceResult.InvalidIdentity
        }
        compatibleSingles.firstOrNull()?.evidence?.let { evidence ->
            return if (evidence.authority() == authority) {
                PurchasedPlaybackEvidenceResult.Current(evidence)
            } else {
                PurchasedPlaybackEvidenceResult.Stale
            }
        }

        val albumId = probe.albumId ?: return purchasedNotPurchased(context)
        val matchingAlbums = snapshot.albums.filter { it.identity.albumId == albumId }
        if (matchingAlbums.size > 1) return PurchasedPlaybackEvidenceResult.InvalidIdentity
        val album = matchingAlbums.singleOrNull() ?: return purchasedNotPurchased(context)
        if (album.authority() != authority || !runtime.isCurrent(context)) {
            return PurchasedPlaybackEvidenceResult.Stale
        }

        val membershipProbe = PurchasedPlaybackProbe(
            albumAudioId = probe.albumAudioId,
            albumId = albumId,
            baseHash = probe.providerContentHash,
            renditionQuality = probe.requestedQuality,
            renditionHash = probe.providerContentHash,
        )
        return when (val membership = albumMembershipVerifier.verify(album, membershipProbe)) {
            PurchasedAlbumMembershipResult.NotMember -> purchasedNotPurchased(context)
            PurchasedAlbumMembershipResult.InvalidIdentity ->
                PurchasedPlaybackEvidenceResult.InvalidIdentity
            is PurchasedAlbumMembershipResult.Unavailable ->
                currentAlbumChildEvidence(
                    context = context,
                    authority = authority,
                    album = album,
                    probe = membershipProbe,
                    membershipResult = "DOWNLOAD_DEFERRED_TO_SOURCE",
                )
            is PurchasedAlbumMembershipResult.Current -> {
                if (membership.albumId != albumId ||
                    membership.albumAudioId != probe.albumAudioId
                ) {
                    PurchasedPlaybackEvidenceResult.InvalidIdentity
                } else {
                    currentAlbumChildEvidence(
                        context = context,
                        authority = authority,
                        album = album,
                        probe = membershipProbe,
                        membershipResult = "DOWNLOAD_CURRENT",
                    )
                }
            }
        }
    }

    private suspend fun resolvePurchasedAlbumChild(
        context: AuthenticatedRequestContext,
        authority: PurchasedAuthority,
        snapshot: PurchasedCatalogSnapshot,
        probe: PurchasedPlaybackProbe,
    ): PurchasedPlaybackEvidenceResult {
        val albumId = probe.albumId ?: return purchasedNotPurchased(context)
        val matchingAlbums = snapshot.albums.filter { it.identity.albumId == albumId }
        if (matchingAlbums.size > 1) return PurchasedPlaybackEvidenceResult.InvalidIdentity
        val album = matchingAlbums.singleOrNull() ?: return purchasedNotPurchased(context)
        if (album.authority() != authority || !runtime.isCurrent(context)) {
            return PurchasedPlaybackEvidenceResult.Stale
        }
        return when (val membership = albumMembershipVerifier.verify(album, probe)) {
            PurchasedAlbumMembershipResult.NotMember -> {
                purchasedPlaybackDiag(
                    "PURCHASED_ALBUM_MEMBERSHIP",
                    "backend" to context.sessionNamespace.name,
                    "result" to "NOT_MEMBER",
                )
                purchasedNotPurchased(context)
            }
            PurchasedAlbumMembershipResult.InvalidIdentity -> {
                purchasedPlaybackDiag(
                    "PURCHASED_ALBUM_MEMBERSHIP",
                    "backend" to context.sessionNamespace.name,
                    "result" to "INVALID_IDENTITY",
                )
                PurchasedPlaybackEvidenceResult.InvalidIdentity
            }
            is PurchasedAlbumMembershipResult.Unavailable -> {
                purchasedPlaybackDiag(
                    "PURCHASED_ALBUM_MEMBERSHIP",
                    "backend" to context.sessionNamespace.name,
                    "result" to "UNAVAILABLE_" + purchasedReadFailureCategory(membership.failure) + "_DEFER_TO_SOURCE",
                )
                currentAlbumChildEvidence(
                    context = context,
                    authority = authority,
                    album = album,
                    probe = probe,
                    membershipResult = "DEFERRED_TO_SOURCE",
                )
            }
            is PurchasedAlbumMembershipResult.Current -> {
                if (membership.albumId != albumId || membership.albumAudioId != probe.albumAudioId) {
                    return PurchasedPlaybackEvidenceResult.InvalidIdentity
                }
                currentAlbumChildEvidence(
                    context = context,
                    authority = authority,
                    album = album,
                    probe = probe,
                    membershipResult = "CURRENT",
                )
            }
        }
    }

    private fun currentAlbumChildEvidence(
        context: AuthenticatedRequestContext,
        authority: PurchasedAuthority,
        album: PurchasedAlbumRecord,
        probe: PurchasedPlaybackProbe,
        membershipResult: String,
    ): PurchasedPlaybackEvidenceResult {
        if (!runtime.isCurrent(context) || album.authority() != PurchasedAuthority.from(context)) {
            return PurchasedPlaybackEvidenceResult.Stale
        }
        val evidence = PurchasedContentEvidence(
            accountIdentity = authority.accountIdentity,
            sessionGeneration = authority.sessionGeneration,
            backendNamespace = authority.sessionNamespace,
            trackIdentity = probe.trackIdentity(),
            purchaseScope = PurchasedPurchaseScope.AlbumChild(album.identity.providerCatalogRef),
        )
        purchasedPlaybackDiag(
            "PURCHASED_ALBUM_MEMBERSHIP",
            "backend" to context.sessionNamespace.name,
            "result" to membershipResult,
        )
        purchasedPlaybackDiag(
            "PURCHASED_LOOKUP_RESULT",
            "backend" to context.sessionNamespace.name,
            "result" to "CURRENT_ALBUM_CHILD",
        )
        return PurchasedPlaybackEvidenceResult.Current(evidence)
    }

    private fun purchasedNotPurchased(
        context: AuthenticatedRequestContext,
    ): PurchasedPlaybackEvidenceResult.NotPurchased {
        purchasedPlaybackDiag(
            "PURCHASED_LOOKUP_RESULT",
            "backend" to context.sessionNamespace.name,
            "result" to "NOT_PURCHASED",
        )
        return PurchasedPlaybackEvidenceResult.NotPurchased
    }

    private fun discardCache() {
        synchronized(this) { cachedSnapshot = null }
    }

    private fun PurchasedCatalogSnapshot.matches(authority: PurchasedAuthority): Boolean =
        accountIdentity == authority.accountIdentity &&
            sessionGeneration == authority.sessionGeneration &&
            backendNamespace == authority.sessionNamespace

}

private fun purchasedReadFailureCategory(failure: PurchasedReadFailure): String = when (failure) {
    PurchasedReadFailure.Transport -> "TRANSPORT"
    PurchasedReadFailure.RateLimited -> "RATE_LIMITED"
    PurchasedReadFailure.InvalidResponse -> "INVALID_RESPONSE"
    PurchasedReadFailure.InvalidIdentity -> "INVALID_IDENTITY"
    PurchasedReadFailure.AuthRequired -> "AUTH_REQUIRED"
    PurchasedReadFailure.StaleSession -> "STALE_SESSION"
    is PurchasedReadFailure.ProviderFailure -> "PROVIDER_FAILURE"
}

private fun purchasedPlaybackDiag(event: String, vararg fields: Pair<String, String>) {
    if (!BuildConfig.DEBUG) return
    if (event !in setOf(
            "PURCHASED_LOOKUP_START",
            "PURCHASED_CATALOG_RESULT",
            "PURCHASED_CATALOG_MATCH",
            "PURCHASED_ALBUM_MEMBERSHIP",
            "PURCHASED_LOOKUP_RESULT",
        )
    ) return
    val line = buildString {
        append("event=").append(event)
        fields.forEach { (key, value) ->
            append(' ').append(key).append('=').append(value)
        }
    }
    runCatching { Log.d("PlaybackVipRankDiag", line) }
}

private val KugouSessionNamespace.name: String
    get() = when {
        this == KugouSessionNamespace.STANDARD -> "STANDARD"
        this == KugouSessionNamespace.LITE -> "LITE"
        else -> "UNKNOWN"
    }

private val PLAYBACK_HASH = Regex("[0-9a-fA-F]{32}")
