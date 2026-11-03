package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.feature.metadata.ProviderSongRowLookup
import com.wenking.samoyedmusic.feature.metadata.ProviderSongRowTruth
import com.wenking.samoyedmusic.feature.metadata.ProviderSongRowTruthState
import com.wenking.samoyedmusic.feature.metadata.highestKnownProviderQuality
import com.wenking.samoyedmusic.feature.metadata.loadProviderSongRowTruth
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongRowTruth
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.core.remote.RemoteDataResult

private val SEARCH_PROVIDER_HASH = Regex("[0-9a-f]{32}")
private val POSITIVE_PROVIDER_ID = Regex("[1-9][0-9]*")

internal typealias SearchSongRowProviderTruth = ProviderSongRowTruth

internal fun highestKnownSearchQuality(evidence: KugouPrivilegeEvidence?): AudioQuality =
    highestKnownProviderQuality(evidence)

internal suspend fun loadSearchSongRowProviderTruth(
    results: SearchSongResults,
    loadPrivileges: suspend (List<String>) -> RemoteDataResult<Map<String, KugouPrivilegeEvidence>>,
    videoRepository: VideoRelationRepository,
    privilegeBatchSize: Int = 30,
): Map<String, SearchSongRowProviderTruth> =
    loadProviderSongRowTruth(
        lookups = searchSongRowLookups(results),
        loadPrivileges = loadPrivileges,
        videoRepository = videoRepository,
        privilegeBatchSize = privilegeBatchSize,
    )

@Composable
internal fun rememberSearchSongRowProviderTruth(
    results: SearchSongResults,
): ProviderSongRowTruthState {
    val lookups = remember(results.songs) { searchSongRowLookups(results) }
    return rememberProviderSongRowTruth(lookups)
}

private fun searchSongRowLookups(results: SearchSongResults): List<ProviderSongRowLookup> =
    results.songs.map { result ->
        ProviderSongRowLookup(
            rowKey = result.song.id,
            baseHash = searchBaseHash(result),
            relationSongId = searchMixSongId(result),
            fallbackQuality = AudioQuality.Unknown,
            fallbackPlaybackAccess = PlaybackAccess.Unresolved,
        )
    }

private fun searchBaseHash(result: SearchSongResult): String? =
    (result.providerMetadata?.fileHash ?: result.song.hash)
        ?.trim()
        ?.lowercase()
        ?.takeIf(SEARCH_PROVIDER_HASH::matches)

private fun searchMixSongId(result: SearchSongResult): String? =
    result.providerMetadata?.mixSongId?.takeIf(POSITIVE_PROVIDER_ID::matches)
        ?: RemoteCatalogRef.parseCanonicalId(result.song.id)
            ?.takeIf {
                it.provider == RemoteCatalogProvider.Kugou &&
                    it.entityKind == RemoteCatalogEntityKind.Song
            }
            ?.nativeId
            ?.takeIf(POSITIVE_PROVIDER_ID::matches)
