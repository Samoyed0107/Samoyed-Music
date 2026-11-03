package com.wenking.samoyedmusic.feature.metadata

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioMetadataDataSource
import com.wenking.samoyedmusic.data.remote.kugou.defaultKugouAudioMetadataDataSource
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.defaultVideoRelationRepository
import com.wenking.samoyedmusic.feature.video.loadSongRowMvTargets
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private const val PROVIDER_PRIVILEGE_BATCH_SIZE = 30
private val PROVIDER_HASH = Regex("[0-9a-f]{32}")
private val POSITIVE_PROVIDER_ID = Regex("[1-9][0-9]*")

internal data class ProviderSongRowLookup(
    val rowKey: String,
    val baseHash: String?,
    val relationSongId: String?,
    val fallbackQuality: AudioQuality = AudioQuality.Unknown,
    val fallbackPlaybackAccess: PlaybackAccess = PlaybackAccess.Unresolved,
    val fallbackDurationMs: Long? = null,
)

internal data class ProviderSongRowTruth(
    val highestKnownQuality: AudioQuality,
    val playbackAccess: PlaybackAccess,
    val mvTarget: SongRowMvTarget?,
    val durationMs: Long?,
)

internal data class ProviderSongRowTruthState(
    val loading: Boolean,
    val rows: Map<String, ProviderSongRowTruth>,
)

private data class ProviderHighestRenditionTruth(
    val quality: AudioQuality,
    val playbackAccess: PlaybackAccess,
)

private fun highestKnownProviderRendition(
    evidence: KugouPrivilegeEvidence?,
): ProviderHighestRenditionTruth? {
    if (evidence == null) return null
    val candidates = buildList {
        evidence.topRenditionEvidence?.let(::add)
        addAll(evidence.qualityPlaybackAccesses)
    }.filter { rendition ->
        rendition.hash != null &&
            (rendition.playbackAccess == PlaybackAccess.Free ||
                rendition.playbackAccess == PlaybackAccess.VipRequired)
    }
    val quality = AudioQuality.providerRequestable.lastOrNull { tier ->
        candidates.any { it.quality == tier }
    } ?: return null
    val accesses = candidates
        .filter { it.quality == quality }
        .map { it.playbackAccess }
        .distinct()
    return ProviderHighestRenditionTruth(
        quality = quality,
        playbackAccess = accesses.singleOrNull() ?: PlaybackAccess.Unresolved,
    )
}

internal fun highestKnownProviderQuality(evidence: KugouPrivilegeEvidence?): AudioQuality =
    highestKnownProviderRendition(evidence)?.quality ?: AudioQuality.Unknown

internal suspend fun loadProviderSongRowTruth(
    lookups: List<ProviderSongRowLookup>,
    loadPrivileges: suspend (List<String>) -> RemoteDataResult<Map<String, KugouPrivilegeEvidence>>,
    videoRepository: VideoRelationRepository,
    loadDurations: (suspend (List<String>) -> RemoteDataResult<Map<String, Long>>)? = null,
    privilegeBatchSize: Int = PROVIDER_PRIVILEGE_BATCH_SIZE,
    durationBatchSize: Int = 50,
): Map<String, ProviderSongRowTruth> = coroutineScope {
    require(privilegeBatchSize in 1..50)
    require(durationBatchSize in 1..50)
    val normalized = lookups.distinctBy(ProviderSongRowLookup::rowKey)
    if (normalized.isEmpty()) return@coroutineScope emptyMap()

    val privilegeDeferred = async {
        val requestedHashes = normalized.mapNotNull(ProviderSongRowLookup::baseHash).distinct()
        val privilegeByHash = linkedMapOf<String, KugouPrivilegeEvidence>()
        requestedHashes.chunked(privilegeBatchSize).forEach { chunk ->
            when (val result = loadPrivileges(chunk)) {
                is RemoteDataResult.Failure -> Unit
                is RemoteDataResult.Success -> privilegeByHash.putAll(result.value)
            }
        }
        privilegeByHash
    }
    val mvDeferred = async {
        loadSongRowMvTargets(
            providerAlbumAudioIds = normalized.map(ProviderSongRowLookup::relationSongId),
            repository = videoRepository,
        )
    }
    val durationDeferred = async {
        val loader = loadDurations ?: return@async emptyMap()
        val requestedIds = normalized
            .filter { it.fallbackDurationMs == null }
            .mapNotNull(ProviderSongRowLookup::relationSongId)
            .distinct()
        val durations = linkedMapOf<String, Long>()
        requestedIds.chunked(durationBatchSize).forEach { chunk ->
            when (val result = loader(chunk)) {
                is RemoteDataResult.Failure -> Unit
                is RemoteDataResult.Success -> durations.putAll(result.value)
            }
        }
        durations
    }

    val privilegeByHash = privilegeDeferred.await()
    val mvTargets = mvDeferred.await()
    val durations = durationDeferred.await()
    normalized.associate { lookup ->
        val evidence = lookup.baseHash?.let(privilegeByHash::get)
        val highest = highestKnownProviderRendition(evidence)
        lookup.rowKey to ProviderSongRowTruth(
            highestKnownQuality = highest?.quality ?: lookup.fallbackQuality,
            playbackAccess = highest?.playbackAccess
                ?: evidence?.playbackAccess
                ?: lookup.fallbackPlaybackAccess,
            mvTarget = lookup.relationSongId?.let(mvTargets::get),
            durationMs = lookup.fallbackDurationMs ?: lookup.relationSongId?.let(durations::get),
        )
    }
}

internal fun providerSongRowLookup(
    song: Song,
    rowKey: String = song.id,
): ProviderSongRowLookup? {
    val canonical = RemoteCatalogRef.parseCanonicalId(song.id)
    val canonicalKugouSong = canonical?.takeIf {
        it.provider == RemoteCatalogProvider.Kugou &&
            it.entityKind == RemoteCatalogEntityKind.Song
    }
    val albumAudioId = song.providerAlbumAudioId
        ?.trim()
        ?.takeIf(POSITIVE_PROVIDER_ID::matches)
    val canonicalNativeId = canonicalKugouSong?.nativeId
        ?.trim()
        ?.takeIf(POSITIVE_PROVIDER_ID::matches)
    if (canonicalKugouSong == null && albumAudioId == null) return null

    return ProviderSongRowLookup(
        rowKey = rowKey,
        baseHash = song.hash
            ?.trim()
            ?.lowercase()
            ?.takeIf(PROVIDER_HASH::matches),
        relationSongId = albumAudioId ?: canonicalNativeId,
        fallbackQuality = song.quality,
        fallbackPlaybackAccess = song.playbackAccess,
        fallbackDurationMs = song.durationMs,
    )
}


internal fun providerNativeSongRowLookup(
    rowKey: String,
    baseHash: String?,
    relationSongId: String?,
    fallbackQuality: AudioQuality = AudioQuality.Unknown,
    fallbackPlaybackAccess: PlaybackAccess = PlaybackAccess.Unresolved,
    fallbackDurationMs: Long? = null,
): ProviderSongRowLookup? {
    val normalizedHash = baseHash
        ?.trim()
        ?.lowercase()
        ?.takeIf(PROVIDER_HASH::matches)
    val normalizedRelationId = relationSongId
        ?.trim()
        ?.takeIf(POSITIVE_PROVIDER_ID::matches)
    if (normalizedHash == null && normalizedRelationId == null) return null
    return ProviderSongRowLookup(
        rowKey = rowKey,
        baseHash = normalizedHash,
        relationSongId = normalizedRelationId,
        fallbackQuality = fallbackQuality,
        fallbackPlaybackAccess = fallbackPlaybackAccess,
        fallbackDurationMs = fallbackDurationMs,
    )
}

@Composable
internal fun rememberProviderSongRowTruth(
    lookups: List<ProviderSongRowLookup>,
    enrichMissingDuration: Boolean = false,
): ProviderSongRowTruthState {
    val normalized = remember(lookups) {
        lookups.distinctBy(ProviderSongRowLookup::rowKey)
    }
    val fingerprint = remember(normalized) {
        normalized.map {
            listOf(
                it.rowKey,
                it.baseHash.orEmpty(),
                it.relationSongId.orEmpty(),
                it.fallbackQuality.name,
                it.fallbackPlaybackAccess.toString(),
                it.fallbackDurationMs?.toString().orEmpty(),
            ).joinToString("|")
        }
    }
    val privilegeSource = remember {
        val context = KugouAnonymousContext()
        KugouPrivilegeRemoteDataSource(
            httpClient = KugouHttpClient(),
            requestFactory = KugouPrivilegeRequestFactory(context),
        )
    }
    val videoRepository = remember { defaultVideoRelationRepository() }
    val audioMetadataSource: KugouAudioMetadataDataSource? = remember(enrichMissingDuration) {
        if (enrichMissingDuration) defaultKugouAudioMetadataDataSource() else null
    }
    var state by remember(fingerprint) {
        mutableStateOf(
            ProviderSongRowTruthState(
                loading = normalized.isNotEmpty(),
                rows = emptyMap(),
            ),
        )
    }
    LaunchedEffect(fingerprint, privilegeSource, videoRepository, audioMetadataSource) {
        if (normalized.isEmpty()) {
            state = ProviderSongRowTruthState(loading = false, rows = emptyMap())
        } else {
            state = ProviderSongRowTruthState(loading = true, rows = emptyMap())
            state = ProviderSongRowTruthState(
                loading = false,
                rows = loadProviderSongRowTruth(
                    lookups = normalized,
                    loadPrivileges = privilegeSource::fetchBatch,
                    videoRepository = videoRepository,
                    loadDurations = audioMetadataSource?.let { source -> source::fetchBatch },
                ),
            )
        }
    }
    return state
}

@Composable
internal fun rememberProviderSongTruthForSongs(
    songs: List<Song>,
    enrichMissingDuration: Boolean = false,
): ProviderSongRowTruthState {
    val lookups = remember(songs) { songs.mapNotNull(::providerSongRowLookup) }
    return rememberProviderSongRowTruth(lookups, enrichMissingDuration)
}
