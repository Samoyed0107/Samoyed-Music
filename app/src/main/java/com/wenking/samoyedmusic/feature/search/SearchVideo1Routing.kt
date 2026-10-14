package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouEndpointFamily
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfileId
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.LiteSearchMvHash
import com.wenking.samoyedmusic.data.remote.kugou.LiteSearchMvId
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoBackend
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoLeafPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSelection
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole

/**
 * Search2 VIDEO-1 routing classification. A Lite row can become a real VIDEO-1 candidate, but
 * dispatch still requires a separately current Lite 5.2.9 playback authority.
 */
internal enum class SearchVideo1ActionMode {
    STANDARD_SHARED_VIDEO,
    LITE_REAL_VIDEO_CANDIDATE,
    INVALID,
}

/**
 * Explicit anonymous/session epoch evidence supplied by the owner of the future Lite route.
 * This deliberately does not infer authenticated Lite authority from Standard auth state.
 */
internal data class LiteVideoSearch2EpochContext(
    val namespace: String,
    val namespaceEpoch: Long,
    val credentialSubject: String,
    val credentialEpoch: Long,
) {
    init {
        require(namespace.isNotBlank() && credentialSubject.isNotBlank())
        require(namespaceEpoch >= 0L && credentialEpoch >= 0L)
    }

    companion object {
        fun anonymous(namespaceEpoch: Long, credentialEpoch: Long = namespaceEpoch) =
            LiteVideoSearch2EpochContext(
                namespace = "anonymous-lite",
                namespaceEpoch = namespaceEpoch,
                credentialSubject = "anonymous",
                credentialEpoch = credentialEpoch,
            )
    }
}

internal data class LiteVideoSearch2Occurrence(
    val selectionOccurrence: Long,
    val navigationOccurrence: Long,
) {
    init {
        require(selectionOccurrence > 0L && navigationOccurrence > 0L)
    }
}

/**
 * Fully typed handoff from a real routed Lite Search2 row into the accepted MV Session Owner.
 * Search profile identity and the MV leaf profile are intentionally separate authorities.
 */
internal data class LiteVideoSearch2OwnerBinding(
    val selectedBackend: KugouBackend,
    val qualifiedRowKey: String,
    val searchProfileId: KugouRequestProfileId,
    val occurrence: LiteVideoSearch2Occurrence,
    val selection: LiteVideoMvSelection,
)

/**
 * Search2 identity admitted up to, but deliberately not including, a rendition choice.
 *
 * Production Search owns these candidates before a rendition choice. A candidate is not a
 * selection and cannot dispatch anything; the shared Video action must supply an explicit role and
 * a current real Lite epoch before an Owner binding can pass dispatch admission.
 */
internal data class LiteVideoSearch2RouteCandidate(
    val selectedBackend: KugouBackend,
    val qualifiedRowKey: String,
    val searchProfileId: KugouRequestProfileId,
    val mvId: LiteSearchMvId,
    val searchMkvHash: LiteSearchMvHash,
)

internal fun RoutedSearchVideoResult.searchVideo1ActionMode(): SearchVideo1ActionMode {
    if (!hasCoherentVideoIdentity()) return SearchVideo1ActionMode.INVALID
    return when (routeBinding.actualBackend) {
        KugouBackend.STANDARD -> SearchVideo1ActionMode.STANDARD_SHARED_VIDEO
        KugouBackend.LITE -> {
            val acceptedProfile = routeBinding.profileId ==
                KugouRequestProfiles.ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id
            val acceptedHash = result.searchMvHash
                ?.trim()
                ?.matches(Regex("[a-fA-F0-9]{32}")) == true
            if (acceptedProfile && acceptedHash) {
                SearchVideo1ActionMode.LITE_REAL_VIDEO_CANDIDATE
            } else {
                SearchVideo1ActionMode.INVALID
            }
        }
    }
}

/**
 * Builds the exact Owner input only when every Search2 authority agrees. The rendition role is
 * explicit: current evidence does not authorize guessing one from Search MvHash.
 */
internal fun RoutedSearchVideoResult.liteVideo1OwnerBindingOrNull(
    role: LiteVideoRenditionRole,
    epochContext: LiteVideoSearch2EpochContext,
    occurrence: LiteVideoSearch2Occurrence,
): LiteVideoSearch2OwnerBinding? {
    val candidate = liteVideo1RouteCandidateOrNull() ?: return null
    return candidate.ownerBindingOrNull(role, epochContext, occurrence)
}

internal fun RoutedSearchVideoResult.liteVideo1RouteCandidateOrNull(): LiteVideoSearch2RouteCandidate? {
    if (searchVideo1ActionMode() != SearchVideo1ActionMode.LITE_REAL_VIDEO_CANDIDATE) return null
    val nativeMvId = remoteBinding.nativeIdentity.value
    val searchMkvHash = result.searchMvHash?.trim() ?: return null
    val mvId = runCatching {
        LiteSearchMvId(
            backend = LiteVideoBackend.LITE,
            provenance = LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF,
            value = nativeMvId,
        )
    }.getOrNull() ?: return null
    return runCatching {
        LiteVideoSearch2RouteCandidate(
            selectedBackend = routeBinding.actualBackend,
            qualifiedRowKey = qualifiedRowKey,
            searchProfileId = routeBinding.profileId,
            mvId = mvId,
            searchMkvHash = LiteSearchMvHash(LiteVideoBackend.LITE, searchMkvHash),
        )
    }.getOrNull()
}

internal fun LiteVideoSearch2RouteCandidate.ownerBindingOrNull(
    role: LiteVideoRenditionRole,
    epochContext: LiteVideoSearch2EpochContext,
    occurrence: LiteVideoSearch2Occurrence,
): LiteVideoSearch2OwnerBinding? = runCatching {
    require(selectedBackend == KugouBackend.LITE)
    require(searchProfileId == KugouRequestProfiles.ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id)
    LiteVideoSearch2OwnerBinding(
        selectedBackend = selectedBackend,
        qualifiedRowKey = qualifiedRowKey,
        searchProfileId = searchProfileId,
        occurrence = occurrence,
        selection = LiteVideoMvSelection(
            mvId = mvId,
            searchMkvHash = searchMkvHash,
            role = role,
            endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            namespace = epochContext.namespace,
            namespaceEpoch = epochContext.namespaceEpoch,
            credentialSubject = epochContext.credentialSubject,
            credentialEpoch = epochContext.credentialEpoch,
        ),
    )
}.getOrNull()

internal fun LiteVideoSearch2OwnerBinding.hasCoherentTypedIdentity(): Boolean {
    if (selectedBackend != KugouBackend.LITE) return false
    if (searchProfileId != KugouRequestProfiles.ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id) return false
    if (selection.mvId.backend != LiteVideoBackend.LITE) return false
    if (selection.searchMkvHash.backend != LiteVideoBackend.LITE) return false
    if (selection.endpointProfile != LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND) return false
    if (selection.mvId.provenance != LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF) return false
    val expectedKey = qualifiedSearchRowKey(
        category = SearchResultCategory.Videos,
        backend = selectedBackend,
        nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.VIDEO_ID, selection.mvId.value),
        profileId = searchProfileId,
    )
    return qualifiedRowKey == expectedKey
}

private fun RoutedSearchVideoResult.hasCoherentVideoIdentity(): Boolean {
    if (routeBinding.capability != KugouCapability.SEARCH_VIDEOS) return false
    if (routeBinding.profileId.backend != routeBinding.actualBackend) return false
    if (routeBinding.profileId.endpointFamily != KugouEndpointFamily.SEARCH_VIDEOS) return false
    if (remoteBinding.provenance != KugouBackendProvenance.Known(routeBinding.actualBackend)) return false
    if (remoteBinding.nativeIdentity.role != KugouNativeIdentityRole.VIDEO_ID) return false
    val ref = result.video.remoteRef
    if (
        ref.provider != RemoteCatalogProvider.Kugou ||
        ref.entityKind != RemoteCatalogEntityKind.Video ||
        ref.nativeId != remoteBinding.nativeIdentity.value
    ) {
        return false
    }
    return qualifiedRowKey == qualifiedSearchRowKey(
        category = SearchResultCategory.Videos,
        binding = routeBinding,
        remoteBinding = remoteBinding,
    )
}
