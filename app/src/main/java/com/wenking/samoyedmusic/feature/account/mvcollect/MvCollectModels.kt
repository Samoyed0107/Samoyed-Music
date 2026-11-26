package com.wenking.samoyedmusic.feature.account.mvcollect

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelationIdentity
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.search.RoutedSearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchCategoryPortResult
import com.wenking.samoyedmusic.feature.search.defaultSearchVideosPort
import com.wenking.samoyedmusic.feature.search.qualifySearchVideoResults
import com.wenking.samoyedmusic.feature.search.qualifiedSearchRowKey
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.defaultVideoRelationRepository

val MV_COLLECT_READ_PURPOSE = AuthenticatedRequestPurpose("mv-collect-read")
val MV_COLLECT_MUTATE_PURPOSE = AuthenticatedRequestPurpose("mv-collect")
val MV_CANCEL_MUTATE_PURPOSE = AuthenticatedRequestPurpose("mv-cancel-collect")

const val MV_COLLECT_LIST_ENDPOINT = "/collectservice/v2/collect_list_mixvideo"
const val MV_COLLECT_ENDPOINT = "/v1/collect"
const val MV_CANCEL_ENDPOINT = "/v1/cancel_collect"

/** DEBUG categories only: no identity, resource ID, credentials or wire bodies. */
internal fun traceMvCollect(backend: String, stage: String, category: String) {
    if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
        runCatching { android.util.Log.d("SamoyedMvCollect", "backend=$backend stage=$stage class=$category") }
    }
}

enum class MvCollectProvenanceSource {
    StandardMvSearch,
    LiteMvSearch,
    SongToMvProviderRelation,
    ProviderVideoDetail,
}

sealed interface MvCollectProvenance {
    val evidenceVideoRef: RemoteCatalogRef
    val source: MvCollectProvenanceSource

    private class RoutedMvSearch(
        val backend: KugouBackend,
        val profileContractRevision: String,
        val qualifiedRowKey: String,
        override val evidenceVideoRef: RemoteCatalogRef,
    ) : MvCollectProvenance {
        override val source: MvCollectProvenanceSource =
            if (backend == KugouBackend.STANDARD) {
                MvCollectProvenanceSource.StandardMvSearch
            } else {
                MvCollectProvenanceSource.LiteMvSearch
            }
    }

    private class SongToMvRelation(
        val relationIdentity: SongVideoRelationIdentity,
        override val evidenceVideoRef: RemoteCatalogRef,
    ) : MvCollectProvenance {
        override val source: MvCollectProvenanceSource = MvCollectProvenanceSource.SongToMvProviderRelation
    }

    private class ProviderVideoDetail(
        override val evidenceVideoRef: RemoteCatalogRef,
    ) : MvCollectProvenance {
        override val source = MvCollectProvenanceSource.ProviderVideoDetail
    }

    companion object {
        internal fun issueFromProviderVideo(video: com.wenking.samoyedmusic.core.model.Video): MvCollectProvenance =
            ProviderVideoDetail(video.remoteRef)

        internal fun issueFromRoutedSearch(
            issuer: Any,
            row: RoutedSearchVideoResult,
        ): MvCollectProvenance? {
            if (issuer !== MV_COLLECT_TRUSTED_ISSUER) return null
            if (row.routeBinding.capability != KugouCapability.SEARCH_VIDEOS) return null
            if (row.routeBinding.profileId.backend != row.routeBinding.actualBackend) return null
            val expectedProfile = when (row.routeBinding.actualBackend) {
                KugouBackend.STANDARD -> KugouRequestProfiles.STANDARD_SEARCH_VIDEOS_1005_20489.id
                KugouBackend.LITE -> KugouRequestProfiles.ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id
            }
            if (row.routeBinding.profileId != expectedProfile) return null
            if (row.remoteBinding.provenance != KugouBackendProvenance.Known(row.routeBinding.actualBackend)) return null
            if (row.remoteBinding.nativeIdentity.role != KugouNativeIdentityRole.VIDEO_ID) return null
            val videoRef = row.result.video.remoteRef
            if (videoRef.nativeId != row.remoteBinding.nativeIdentity.value) return null
            if (row.qualifiedRowKey != qualifiedSearchRowKey(
                    category = com.wenking.samoyedmusic.feature.search.SearchResultCategory.Videos,
                    binding = row.routeBinding,
                    remoteBinding = row.remoteBinding,
                )
            ) return null
            return RoutedMvSearch(
                backend = row.routeBinding.actualBackend,
                profileContractRevision = row.routeBinding.profileId.contractRevision,
                qualifiedRowKey = row.qualifiedRowKey,
                evidenceVideoRef = videoRef,
            )
        }

        internal fun issueFromProviderBatch(
            issuer: Any,
            songRef: RemoteCatalogRef,
            expectedVideoRef: RemoteCatalogRef,
            batch: VideoRelationBatch,
        ): MvCollectProvenance? {
            if (issuer !== MV_COLLECT_TRUSTED_ISSUER) return null
            if (songRef.provider != RemoteCatalogProvider.Kugou ||
                songRef.entityKind != RemoteCatalogEntityKind.Song ||
                !songRef.nativeId.matches(POSITIVE_DECIMAL) ||
                expectedVideoRef.provider != RemoteCatalogProvider.Kugou ||
                expectedVideoRef.entityKind != RemoteCatalogEntityKind.Video ||
                !expectedVideoRef.nativeId.matches(POSITIVE_DECIMAL)
            ) return null
            val relation = batch.relationsFor(songRef)
                .filter { it.videoRef == expectedVideoRef }
                .singleOrNull()
                ?: return null
            return SongToMvRelation(
                relationIdentity = relation.identity,
                evidenceVideoRef = relation.videoRef,
            )
        }
    }
}

class MvCollectIdentity private constructor(
    val videoRef: RemoteCatalogRef,
    val provenance: MvCollectProvenance,
    val providerMvId: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is MvCollectIdentity &&
            videoRef == other.videoRef &&
            providerMvId == other.providerMvId

    override fun hashCode(): Int = 31 * videoRef.hashCode() + providerMvId.hashCode()

    companion object {
        /** Video is already Provider-backed; do not re-search its title or song metadata. */
        internal fun fromProviderVideo(video: com.wenking.samoyedmusic.core.model.Video): MvCollectIdentity? =
            qualifyBound(video.remoteRef, MvCollectProvenance.issueFromProviderVideo(video))

        internal fun fromRoutedSearch(
            @Suppress("UNUSED_PARAMETER") row: RoutedSearchVideoResult,
        ): MvCollectIdentity? = null

        internal suspend fun fromProviderSongRelation(
            @Suppress("UNUSED_PARAMETER") repository: VideoRelationRepository,
            @Suppress("UNUSED_PARAMETER") songRef: RemoteCatalogRef,
            @Suppress("UNUSED_PARAMETER") expectedVideoRef: RemoteCatalogRef,
        ): MvCollectIdentity? = null

        internal suspend fun fromTrustedSearch(
            query: String,
            backend: KugouBackend,
            expectedVideoRef: RemoteCatalogRef,
        ): MvCollectIdentity? {
            if (query.isBlank()) return null
            val routed = defaultSearchVideosPort().search(query, backend)
                as? SearchCategoryPortResult.Routed
                ?: return null
            val remote = routed.result as? RemoteDataResult.Success ?: return null
            val qualified = runCatching { qualifySearchVideoResults(remote.value, routed.binding) }.getOrNull()
                ?: return null
            val row = qualified.videos.singleOrNull { it.result.video.remoteRef == expectedVideoRef }
                ?: return null
            val provenance = MvCollectProvenance.issueFromRoutedSearch(
                issuer = MV_COLLECT_TRUSTED_ISSUER,
                row = row,
            ) ?: return null
            return qualifyBound(provenance.evidenceVideoRef, provenance)
        }

        internal suspend fun fromTrustedProviderSongRelation(
            songRef: RemoteCatalogRef,
            expectedVideoRef: RemoteCatalogRef,
        ): MvCollectIdentity? {
            val batch = when (val result = defaultVideoRelationRepository().loadRelations(listOf(songRef))) {
                is RemoteDataResult.Success -> result.value
                is RemoteDataResult.Failure -> return null
            }
            val provenance = MvCollectProvenance.issueFromProviderBatch(
                issuer = MV_COLLECT_TRUSTED_ISSUER,
                songRef = songRef,
                expectedVideoRef = expectedVideoRef,
                batch = batch,
            ) ?: return null
            return qualifyBound(provenance.evidenceVideoRef, provenance)
        }

        private fun qualifyBound(
            videoRef: RemoteCatalogRef,
            provenance: MvCollectProvenance,
        ): MvCollectIdentity? {
            if (videoRef.provider != RemoteCatalogProvider.Kugou ||
                videoRef.entityKind != RemoteCatalogEntityKind.Video ||
                !videoRef.nativeId.matches(POSITIVE_DECIMAL)
            ) return null
            val id = videoRef.nativeId.toLongOrNull()?.takeIf { it > 0L } ?: return null
            if (provenance.evidenceVideoRef != videoRef) return null
            return MvCollectIdentity(videoRef, provenance, id)
        }
    }
}

private object MV_COLLECT_TRUSTED_ISSUER

enum class MvCollectRowSubtype {
    Mv,
    Short,
}

data class MvCollectRow(
    val providerMvId: Long,
    val subtype: MvCollectRowSubtype,
    val collectTime: Long?,
    val provider: String,
    val videoName: String,
)

data class MvCollectPage(
    val version: Long,
    val total: Int,
    val rawRowCount: Int,
    val unresolvedRowCount: Int,
    val rows: List<MvCollectRow>,
)

sealed interface MvCollectPageResult {
    data class Accepted(val page: MvCollectPage) : MvCollectPageResult
    data object Rejected : MvCollectPageResult
}

object MvCollectPageParser {
    fun parse(body: String): MvCollectPageResult {
        val root = strictObject(body) ?: return MvCollectPageResult.Rejected
        if (root.strictLong("status") != 1L ||
            (root.strictLong("error_code") ?: if (root.has("error_code")) -1L else 0L) != 0L) {
            return MvCollectPageResult.Rejected
        }
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: return MvCollectPageResult.Rejected
        val version = data.strictLong("ver")?.takeIf { it >= 0L }
            ?: return MvCollectPageResult.Rejected
        val total = data.strictLong("ctotal")
            ?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
            ?.toInt()
            ?: return MvCollectPageResult.Rejected
        val info = data.get("info")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?: return MvCollectPageResult.Rejected

        val rows = mutableListOf<MvCollectRow>()
        var unresolved = 0
        for (element in info) {
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject
            if (row == null) {
                unresolved += 1
                continue
            }
            val videoId = row.strictLong("video_id")?.takeIf { it > 0L }
            val isShort = row.strictLong("is_short")
            val provider = row.strictString("provider")?.takeIf(String::isNotBlank)
            val videoName = row.strictString("video_name")?.takeIf(String::isNotBlank)
            val subtype = when (isShort) {
                0L -> MvCollectRowSubtype.Mv
                1L -> MvCollectRowSubtype.Short
                else -> null
            }
            if (videoId == null || subtype == null) {
                unresolved += 1
                continue
            }
            rows += MvCollectRow(
                providerMvId = videoId,
                subtype = subtype,
                collectTime = row.strictLong("collect_time")?.takeIf { it >= 0L },
                provider = provider.orEmpty(),
                videoName = videoName.orEmpty(),
            )
        }
        return MvCollectPageResult.Accepted(
            MvCollectPage(
                version = version,
                total = total,
                rawRowCount = info.size(),
                unresolvedRowCount = unresolved,
                rows = rows,
            ),
        )
    }
}

enum class MvCollectState {
    Collected,
    NotCollected,
    Unknown,
}

data class MvCollectSnapshot(
    val version: Long,
    val total: Int,
    val rawRowCount: Int,
    val unresolvedRowCount: Int,
    val rows: List<MvCollectRow>,
)

sealed interface MvCollectSnapshotResult {
    data class Complete(val snapshot: MvCollectSnapshot) : MvCollectSnapshotResult
    data object Incomplete : MvCollectSnapshotResult
}

enum class MvCollectBackendProfile(
    val backendToken: String,
) {
    Standard1005_20489("standard-1005-20489"),
    Lite3116_11440("lite-3116-11440"),
}

data class MvCollectProviderGate(
    val readAccepted: Set<MvCollectBackendProfile> = emptySet(),
    val collectAccepted: Set<MvCollectBackendProfile> = emptySet(),
    val cancelAccepted: Set<MvCollectBackendProfile> = emptySet(),
) {
    companion object {
        val CLOSED = MvCollectProviderGate()
    }
}

enum class MvCollectWriteFailure {
    UnknownPreRead,
    ExplicitProviderReject,
    ProviderGateClosed,
    StaleAuthority,
}

sealed interface MvCollectWriteOutcome {
    data object NoOpAlreadySatisfied : MvCollectWriteOutcome
    data class Succeeded(val state: MvCollectState) : MvCollectWriteOutcome
    data class Failed(
        val failure: MvCollectWriteFailure,
        val observedState: MvCollectState = MvCollectState.Unknown,
    ) : MvCollectWriteOutcome
    data class Ambiguous(val observedState: MvCollectState = MvCollectState.Unknown) : MvCollectWriteOutcome
}

internal enum class MvCollectAck {
    Accepted,
    Rejected,
    Unknown,
}

internal fun parseMvCollectAck(body: String): MvCollectAck {
    val root = strictObject(body) ?: return MvCollectAck.Unknown
    val status = root.strictLong("status") ?: return MvCollectAck.Unknown
    if (status != 1L) return MvCollectAck.Rejected
    // The MV wire defaults an absent error_code to zero; an explicit error wins.
    val code = if (root.has("error_code")) root.strictLong("error_code")
        ?: return MvCollectAck.Unknown else 0L
    return if (code == 0L) MvCollectAck.Accepted else MvCollectAck.Rejected
}

private fun strictObject(body: String): JsonObject? = runCatching {
    JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
}.getOrNull()

private fun JsonObject.strictLong(name: String): Long? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
    val raw = element.toString()
    if (!SIGNED_INTEGER.matches(raw)) return null
    return raw.toLongOrNull()
}

private fun JsonObject.strictString(name: String): String? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
    return element.asString
}

private val POSITIVE_DECIMAL = Regex("[1-9][0-9]*")
private val SIGNED_INTEGER = Regex("-?(0|[1-9][0-9]*)")
