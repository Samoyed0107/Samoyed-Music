package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchMvIdentityDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchMvIdentityRemoteDataSource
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
    resolveAlbumAudioIds: suspend (List<KugouAudioIdentityLookup>) -> RemoteDataResult<Map<String, String>>,
    privilegeBatchSize: Int = 30,
): Map<String, SearchSongRowProviderTruth> =
    loadProviderSongRowTruth(
        lookups = searchSongRowLookups(results),
        loadPrivileges = loadPrivileges,
        videoRepository = videoRepository,
        resolveRelationSongIds = { lookups ->
            resolveSearchRelationSongIds(lookups, resolveAlbumAudioIds)
        },
        privilegeBatchSize = privilegeBatchSize,
    )

@Composable
internal fun rememberSearchSongRowProviderTruth(
    results: SearchSongResults,
): ProviderSongRowTruthState {
    val lookups = remember(results.songs) { searchSongRowLookups(results) }
    val identitySource: KugouSearchMvIdentityDataSource = remember {
        KugouSearchMvIdentityRemoteDataSource()
    }
    val relationResolver: suspend (List<ProviderSongRowLookup>) -> Map<String, String?> =
        remember(identitySource) {
            { providerLookups ->
                resolveSearchRelationSongIds(
                    providerLookups,
                    identitySource::resolveAlbumAudioIds,
                )
            }
        }
    return rememberProviderSongRowTruth(
        lookups = lookups,
        resolveRelationSongIds = relationResolver,
        incrementalAppendOnly = true,
    )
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


private suspend fun resolveSearchRelationSongIds(
    lookups: List<ProviderSongRowLookup>,
    resolveAlbumAudioIds: suspend (List<KugouAudioIdentityLookup>) -> RemoteDataResult<Map<String, String>>,
): Map<String, String?> {
    val identityLookups = lookups.mapNotNull { lookup ->
        val mixSongId = lookup.relationSongId?.takeIf(POSITIVE_PROVIDER_ID::matches) ?: return@mapNotNull null
        KugouAudioIdentityLookup(
            mixSongId = mixSongId,
            expectedStandardHash = lookup.baseHash,
            knownAlbumId = null,
        )
    }.distinctBy(KugouAudioIdentityLookup::mixSongId)
    if (identityLookups.isEmpty()) return lookups.associate { it.rowKey to null }

    val resolved = when (val result = resolveAlbumAudioIds(identityLookups)) {
        is RemoteDataResult.Failure -> emptyMap()
        is RemoteDataResult.Success -> result.value
    }
    return lookups.associate { lookup ->
        lookup.rowKey to lookup.relationSongId?.let(resolved::get)
    }
}
