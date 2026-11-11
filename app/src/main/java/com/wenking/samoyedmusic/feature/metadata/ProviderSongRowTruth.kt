package com.wenking.samoyedmusic.feature.metadata

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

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
    val appending: Boolean = false,
    val rows: Map<String, ProviderSongRowTruth>,
)

internal fun mergeProviderSongRowTruth(
    existing: Map<String, ProviderSongRowTruth>,
    incoming: Map<String, ProviderSongRowTruth>,
): Map<String, ProviderSongRowTruth> {
    if (existing.isEmpty()) return incoming
    if (incoming.isEmpty()) return existing
    val merged = LinkedHashMap(existing)
    incoming.forEach { (rowKey, next) ->
        val previous = merged[rowKey]
        merged[rowKey] = if (previous == null) {
            next
        } else {
            val previousQualityRank = AudioQuality.providerRequestable.indexOf(previous.highestKnownQuality)
            val nextQualityRank = AudioQuality.providerRequestable.indexOf(next.highestKnownQuality)
            previous.copy(
                highestKnownQuality = when {
                    next.highestKnownQuality == AudioQuality.Unknown -> previous.highestKnownQuality
                    previous.highestKnownQuality == AudioQuality.Unknown -> next.highestKnownQuality
                    nextQualityRank > previousQualityRank -> next.highestKnownQuality
                    else -> previous.highestKnownQuality
                },
                playbackAccess = next.playbackAccess
                    .takeUnless { it == PlaybackAccess.Unresolved }
                    ?: previous.playbackAccess,
                mvTarget = next.mvTarget ?: previous.mvTarget,
                durationMs = next.durationMs ?: previous.durationMs,
            )
        }
    }
    return merged
}

internal class ProviderPrivilegeLoadCoordinator {
    private val mutex = Mutex()
    private val cache = linkedMapOf<String, KugouPrivilegeEvidence>()

    suspend fun load(
        hashes: List<String>,
        loader: suspend (List<String>) -> RemoteDataResult<Map<String, KugouPrivilegeEvidence>>,
    ): RemoteDataResult<Map<String, KugouPrivilegeEvidence>> = mutex.withLock {
        val normalized = hashes.distinct()
        val missing = normalized.filterNot(cache::containsKey)
        if (missing.isNotEmpty()) {
            when (val loaded = loader(missing)) {
                is RemoteDataResult.Failure -> return@withLock loaded
                is RemoteDataResult.Success -> cache.putAll(loaded.value)
            }
        }
        RemoteDataResult.Success(
            normalized.mapNotNull { hash -> cache[hash]?.let { hash to it } }.toMap(),
        )
    }
}


internal data class ProviderSongRowLoadPlan(
    val preserveExisting: Boolean,
    val pendingLookups: List<ProviderSongRowLookup>,
)

internal fun providerSongRowLoadPlan(
    previousLookups: List<ProviderSongRowLookup>,
    nextLookups: List<ProviderSongRowLookup>,
    resolvedRowKeys: Set<String>,
    incrementalAppendOnly: Boolean,
): ProviderSongRowLoadPlan {
    if (!incrementalAppendOnly) {
        return ProviderSongRowLoadPlan(
            preserveExisting = false,
            pendingLookups = nextLookups,
        )
    }
    val appendOnly = previousLookups.isNotEmpty() &&
        nextLookups.size >= previousLookups.size &&
        nextLookups.take(previousLookups.size) == previousLookups &&
        previousLookups.all { it.rowKey in resolvedRowKeys }
    return ProviderSongRowLoadPlan(
        preserveExisting = appendOnly,
        pendingLookups = if (appendOnly) nextLookups.drop(previousLookups.size) else nextLookups,
    )
}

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
    resolveRelationSongIds: (suspend (List<ProviderSongRowLookup>) -> Map<String, String?>)? = null,
    privilegeBatchSize: Int = PROVIDER_PRIVILEGE_BATCH_SIZE,
    durationBatchSize: Int = 50,
): Map<String, ProviderSongRowTruth> = loadProviderSongRowTruthProgressively(
    lookups = lookups,
    loadPrivileges = loadPrivileges,
    videoRepository = videoRepository,
    loadDurations = loadDurations,
    resolveRelationSongIds = resolveRelationSongIds,
    privilegeBatchSize = privilegeBatchSize,
    durationBatchSize = durationBatchSize,
    onRowsUpdated = {},
)

internal suspend fun loadProviderSongRowTruthProgressively(
    lookups: List<ProviderSongRowLookup>,
    loadPrivileges: suspend (List<String>) -> RemoteDataResult<Map<String, KugouPrivilegeEvidence>>,
    videoRepository: VideoRelationRepository,
    loadDurations: (suspend (List<String>) -> RemoteDataResult<Map<String, Long>>)? = null,
    resolveRelationSongIds: (suspend (List<ProviderSongRowLookup>) -> Map<String, String?>)? = null,
    privilegeBatchSize: Int = PROVIDER_PRIVILEGE_BATCH_SIZE,
    durationBatchSize: Int = 50,
    onRowsUpdated: (Map<String, ProviderSongRowTruth>) -> Unit,
): Map<String, ProviderSongRowTruth> = coroutineScope {
    require(privilegeBatchSize in 1..50)
    require(durationBatchSize in 1..50)
    val normalized = lookups.distinctBy(ProviderSongRowLookup::rowKey)
    if (normalized.isEmpty()) {
        onRowsUpdated(emptyMap())
        return@coroutineScope emptyMap()
    }

    val rows = linkedMapOf<String, ProviderSongRowTruth>()
    normalized.forEach { lookup ->
        rows[lookup.rowKey] = ProviderSongRowTruth(
            highestKnownQuality = lookup.fallbackQuality,
            playbackAccess = lookup.fallbackPlaybackAccess,
            mvTarget = null,
            durationMs = lookup.fallbackDurationMs,
        )
    }
    // Publish truthful catalog fields immediately. Optional remote enrichment must never
    // become a whole-row visibility barrier.
    onRowsUpdated(rows.toMap())

    val publishMutex = Mutex()
    suspend fun publish(update: MutableMap<String, ProviderSongRowTruth>.() -> Unit) {
        publishMutex.withLock {
            rows.update()
            onRowsUpdated(rows.toMap())
        }
    }

    val relationIdsDeferred = async {
        if (resolveRelationSongIds == null) {
            normalized.associate { it.rowKey to it.relationSongId }
        } else {
            try {
                resolveRelationSongIds(normalized)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed optional identity enhancement must not poison privilege/duration
                // already known for the row, nor guess that a weaker ID is equivalent.
                normalized.associate { it.rowKey to null }
            }
        }
    }

    val privilegeJob = launch {
        val requestedHashes = normalized.mapNotNull(ProviderSongRowLookup::baseHash).distinct()
        requestedHashes.chunked(privilegeBatchSize).forEach { chunk ->
            val result = try {
                loadPrivileges(chunk)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (result is RemoteDataResult.Success) {
                publish {
                    normalized.forEach { lookup ->
                        val evidence = lookup.baseHash?.let(result.value::get) ?: return@forEach
                        val previous = getValue(lookup.rowKey)
                        val highest = highestKnownProviderRendition(evidence)
                        val candidateAccess = highest?.playbackAccess ?: evidence.playbackAccess
                        this[lookup.rowKey] = previous.copy(
                            highestKnownQuality = highest?.quality
                                ?.takeUnless { it == AudioQuality.Unknown }
                                ?: previous.highestKnownQuality,
                            playbackAccess = candidateAccess
                                .takeUnless { it == PlaybackAccess.Unresolved }
                                ?: previous.playbackAccess,
                        )
                    }
                }
            }
        }
    }

    val mvJob = launch {
        val relationIds = relationIdsDeferred.await()
        try {
            loadSongRowMvTargets(
                providerAlbumAudioIds = normalized.map { relationIds[it.rowKey] },
                repository = videoRepository,
                onBatchResolved = { mvTargets ->
                    publish {
                        normalized.forEach { lookup ->
                            val relationId = relationIds[lookup.rowKey] ?: return@forEach
                            val target = mvTargets[relationId] ?: return@forEach
                            val previous = getValue(lookup.rowKey)
                            this[lookup.rowKey] = previous.copy(mvTarget = target)
                        }
                    }
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // MV is an independent enhancement. Preserve every other field.
        }
    }

    val durationJob = launch {
        val loader = loadDurations ?: return@launch
        val relationIds = relationIdsDeferred.await()
        val requestedIds = normalized
            .filter { it.fallbackDurationMs == null }
            .mapNotNull { relationIds[it.rowKey] }
            .distinct()
        requestedIds.chunked(durationBatchSize).forEach { chunk ->
            val result = try {
                loader(chunk)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (result is RemoteDataResult.Success) {
                publish {
                    normalized.forEach { lookup ->
                        if (lookup.fallbackDurationMs != null) return@forEach
                        val relationId = relationIds[lookup.rowKey] ?: return@forEach
                        val duration = result.value[relationId] ?: return@forEach
                        val previous = getValue(lookup.rowKey)
                        this[lookup.rowKey] = previous.copy(durationMs = duration)
                    }
                }
            }
        }
    }

    joinAll(privilegeJob, mvJob, durationJob)
    rows.toMap()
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
    if (canonicalKugouSong == null && albumAudioId == null) return null

    return ProviderSongRowLookup(
        rowKey = rowKey,
        baseHash = song.hash
            ?.trim()
            ?.lowercase()
            ?.takeIf(PROVIDER_HASH::matches),
        relationSongId = albumAudioId,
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
    resolveRelationSongIds: (suspend (List<ProviderSongRowLookup>) -> Map<String, String?>)? = null,
    incrementalAppendOnly: Boolean = false,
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
    val stateKey: Any = if (incrementalAppendOnly) Unit else fingerprint
    val privilegeCoordinator = remember(stateKey) { ProviderPrivilegeLoadCoordinator() }
    var state by remember(stateKey) {
        mutableStateOf(
            ProviderSongRowTruthState(
                loading = normalized.isNotEmpty(),
                appending = false,
                rows = emptyMap(),
            ),
        )
    }
    var scheduledLookups by remember(stateKey) {
        mutableStateOf(emptyList<ProviderSongRowLookup>())
    }
    val requestRevision = remember { AtomicLong(0L) }
    val loadScope = rememberCoroutineScope()

    LaunchedEffect(
        fingerprint,
        privilegeSource,
        videoRepository,
        audioMetadataSource,
        resolveRelationSongIds,
        incrementalAppendOnly,
    ) {
        if (normalized.isEmpty()) {
            requestRevision.incrementAndGet()
            scheduledLookups = emptyList()
            state = ProviderSongRowTruthState(false, false, emptyMap())
            return@LaunchedEffect
        }

        val appendOnly = incrementalAppendOnly &&
            scheduledLookups.isNotEmpty() &&
            normalized.size >= scheduledLookups.size &&
            normalized.take(scheduledLookups.size) == scheduledLookups
        val revision = if (appendOnly) {
            requestRevision.get()
        } else {
            requestRevision.incrementAndGet()
        }
        val pending = if (appendOnly) {
            normalized.drop(scheduledLookups.size)
        } else {
            normalized
        }
        scheduledLookups = normalized

        if (!appendOnly) {
            state = ProviderSongRowTruthState(
                loading = true,
                appending = false,
                rows = emptyMap(),
            )
        } else if (pending.isNotEmpty()) {
            state = state.copy(loading = false, appending = true)
        }
        if (pending.isEmpty()) {
            if (requestRevision.get() == revision) {
                state = state.copy(loading = false, appending = false)
            }
            return@LaunchedEffect
        }

        // Launch in the composition scope rather than the keyed LaunchedEffect scope.
        // A later append therefore does not cancel metadata enrichment already in flight
        // for earlier rows. A non-append identity change advances requestRevision and
        // makes every old callback stale.
        loadScope.launch {
            val loadedRows = loadProviderSongRowTruthProgressively(
                lookups = pending,
                loadPrivileges = { hashes ->
                    privilegeCoordinator.load(hashes, privilegeSource::fetchBatch)
                },
                videoRepository = videoRepository,
                loadDurations = audioMetadataSource?.let { source -> source::fetchBatch },
                resolveRelationSongIds = resolveRelationSongIds,
                onRowsUpdated = { partialRows ->
                    if (requestRevision.get() != revision) return@loadProviderSongRowTruthProgressively
                    state = ProviderSongRowTruthState(
                        loading = false,
                        appending = true,
                        rows = mergeProviderSongRowTruth(state.rows, partialRows),
                    )
                },
            )
            if (requestRevision.get() != revision) return@launch
            state = ProviderSongRowTruthState(
                loading = false,
                appending = false,
                rows = mergeProviderSongRowTruth(state.rows, loadedRows),
            )
        }
    }
    return state
}

@Composable
internal fun rememberProviderSongTruthForSongs(
    songs: List<Song>,
    enrichMissingDuration: Boolean = false,
    incrementalAppendOnly: Boolean = false,
): ProviderSongRowTruthState {
    val lookups = remember(songs) { songs.mapNotNull(::providerSongRowLookup) }
    return rememberProviderSongRowTruth(
        lookups = lookups,
        enrichMissingDuration = enrichMissingDuration,
        incrementalAppendOnly = incrementalAppendOnly,
    )
}
