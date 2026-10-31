package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.feature.library.components.CollectionCapabilities
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionPolicy
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchItem
import com.wenking.samoyedmusic.feature.library.components.CollectionSongSortProjection
import com.wenking.samoyedmusic.feature.library.components.CollectionSortOption
import com.wenking.samoyedmusic.feature.library.components.SongCollectionSortContext
import com.wenking.samoyedmusic.feature.library.components.collectionSongSortSpec
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

enum class PlaylistInteractionSurface {
    None,
    DownloadQuality,
    Share,
    ConfirmRemoval,
    ConfirmPlaylistDelete,
}

enum class PlaylistDownloadScope {
    WholePlaylist,
    Selection,
}

data class PlaylistDownloadRequest(
    val scope: PlaylistDownloadScope,
    val trackIds: List<String>,
)

data class PlaylistDownloadOption(
    val quality: AudioQuality,
    val label: String,
    val estimatedBytes: Long?,
    val requiresPrivilege: Boolean,
    val enabled: Boolean = true,
    val unavailableReason: String? = null,
    val downloadAccess: DownloadAccess? = null,
)

enum class PlaylistDownloadQualityPolicy {
    ProviderCapabilities,
    /** Lite picker: preserve Provider tiers and defer ambiguous exact-source rights to submit time. */
    LiteSingleTruthful,
    LiteStandardOnly,
    StandardAuthorizedSingle,
}

data class PlaylistSharePayload(
    val title: String,
    val copyLink: String,
    val systemShareText: String,
    val isTemporary: Boolean,
)

data class PlaylistTrackRow(
    val song: Song,
    val queueIndex: Int,
    val occurrenceKey: String,
)

internal fun playlistDisplayedIndex(queueIndex: Int): Int {
    require(queueIndex >= 0) { "Playlist queue index must be non-negative" }
    return queueIndex + 1
}

data class PlaylistInteractionState(
    val surface: PlaylistInteractionSurface = PlaylistInteractionSurface.None,
    val downloadRequest: PlaylistDownloadRequest? = null,
    val selectedDownloadQuality: AudioQuality? = null,
    val pendingRemovalIds: List<String> = emptyList(),
    val feedback: String? = null,
    val linkCopied: Boolean = false,
) {
    fun openDownload(
        request: PlaylistDownloadRequest,
        initialQuality: AudioQuality? = null,
    ): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.DownloadQuality,
        downloadRequest = request,
        selectedDownloadQuality = initialQuality,
        feedback = null,
    )

    fun selectDownloadQuality(quality: AudioQuality): PlaylistInteractionState =
        if (surface == PlaylistInteractionSurface.DownloadQuality) {
            copy(selectedDownloadQuality = quality)
        } else {
            this
        }

    fun openShare(): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.Share,
        linkCopied = false,
        feedback = null,
    )

    fun markLinkCopied(): PlaylistInteractionState = copy(linkCopied = true)

    fun openRemovalConfirmation(trackIds: List<String>): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.ConfirmRemoval,
        pendingRemovalIds = trackIds.distinct(),
        feedback = null,
    )

    fun openPlaylistDeleteConfirmation(): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.ConfirmPlaylistDelete,
        feedback = null,
    )

    fun confirmPlaylistDelete(onConfirmed: () -> Unit): PlaylistInteractionState {
        if (surface != PlaylistInteractionSurface.ConfirmPlaylistDelete) return this
        onConfirmed()
        return dismissSurface()
    }

    fun dismissSurface(): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.None,
        downloadRequest = null,
        selectedDownloadQuality = null,
        pendingRemovalIds = emptyList(),
        linkCopied = false,
    )

    fun complete(message: String): PlaylistInteractionState = dismissSurface().copy(feedback = message)

    fun clearFeedback(): PlaylistInteractionState = copy(feedback = null)
}

fun PlaylistInteractionState.openDownloadWhenReady(
    request: PlaylistDownloadRequest,
    options: List<PlaylistDownloadOption>,
    isRootReady: Boolean,
): PlaylistInteractionState = when {
    !isRootReady -> complete("正在恢复下载状态，请稍候")
    options.isEmpty() -> complete("当前歌曲暂无可下载音质")
    else -> openDownload(request, options.first().quality)
}

fun playlistTrackRows(playlistId: String, tracks: List<Song>): List<PlaylistTrackRow> =
    tracks.mapIndexed { index, song ->
        PlaylistTrackRow(
            song = song,
            queueIndex = index,
            occurrenceKey = "$playlistId:$index:${song.id}",
        )
    }

fun playlistSearchItems(rows: List<PlaylistTrackRow>): List<CollectionSearchItem<PlaylistTrackRow>> = rows.map { row ->
    CollectionSearchItem(
        id = row.occurrenceKey,
        title = row.song.title,
        artist = row.song.artist,
        value = row,
    )
}

private val playlistSongSortSpec = collectionSongSortSpec(
    context = SongCollectionSortContext.OwnedPlaylist,
    projection = CollectionSongSortProjection(
        stableId = Song::id,
        title = Song::title,
        artist = Song::artist,
    ),
)

fun playlistSortOptions(
    @Suppress("UNUSED_PARAMETER") originalOrder: List<Song>,
): List<CollectionSortOption<Song>> = playlistSongSortSpec.options

fun playlistSelectionPolicy(playlist: PlaylistSummary): CollectionSelectionActionPolicy =
    if (playlistCollectionCapabilities(playlist).canRemoveFromSource) {
        CollectionSelectionPolicies.playlist
    } else {
        CollectionSelectionPolicies.readOnlyDetail
    }

fun playlistCollectionCapabilities(playlist: PlaylistSummary): CollectionCapabilities =
    when (playlist.writeOwnership) {
        PlaylistWriteOwnership.OwnedWritable -> CollectionCapabilities.OwnedManageablePlaylist
        PlaylistWriteOwnership.ReadOnly,
        PlaylistWriteOwnership.Unknown,
        -> CollectionCapabilities.ReadOnly
    }

sealed interface PlaylistDownloadQualityState {
    data object Idle : PlaylistDownloadQualityState
    data object Loading : PlaylistDownloadQualityState
    data class Content(
        val request: PlaylistDownloadRequest,
        val tracks: List<Song>,
        val options: List<PlaylistDownloadOption>,
    ) : PlaylistDownloadQualityState
    data object Empty : PlaylistDownloadQualityState
    data object Error : PlaylistDownloadQualityState
}

/** One selector session. Generation fencing also covers repositories that ignore cancellation. */
class PlaylistDownloadQualityStateOwner(
    private val repository: DownloadQualityCapabilityRepository,
    private val policy: PlaylistDownloadQualityPolicy = PlaylistDownloadQualityPolicy.ProviderCapabilities,
) {
    var state: PlaylistDownloadQualityState by mutableStateOf(PlaylistDownloadQualityState.Idle)
        private set
    private var generation = 0L

    fun invalidate() {
        generation++
        state = PlaylistDownloadQualityState.Idle
    }

    suspend fun load(request: PlaylistDownloadRequest, tracks: List<Song>) {
        val currentGeneration = ++generation
        state = PlaylistDownloadQualityState.Loading
        val diagnosticBackend = when (policy) {
            PlaylistDownloadQualityPolicy.ProviderCapabilities,
            PlaylistDownloadQualityPolicy.LiteSingleTruthful,
            PlaylistDownloadQualityPolicy.LiteStandardOnly,
            -> "LITE"
            PlaylistDownloadQualityPolicy.StandardAuthorizedSingle -> "STANDARD"
        }
        FourIssuePadDiagnostics.downloadPickerState(diagnosticBackend, "LOADING", request.trackIds.distinct().size, 0)
        val ids = request.trackIds.distinct()
        val byId = tracks.associateBy(Song::id)
        val selected = ids.mapNotNull(byId::get)
        if (ids.isEmpty()) {
            if (currentGeneration == generation) {
                state = PlaylistDownloadQualityState.Empty
                FourIssuePadDiagnostics.downloadPickerState(diagnosticBackend, "EMPTY", 0, 0)
            }
            return
        }
        val queries = selected.map { song -> song.id to DownloadCapabilityQuery.fromSong(song) }
        val capabilitiesById = linkedMapOf<String, List<DownloadQualityCapability>>()
        var failed = false
        try {
            for ((id, query) in queries) {
                if (query == null) continue
                when (val result = repository.query(query)) {
                    is DownloadCapabilityResult.Success -> capabilitiesById[id] = result.capabilities
                    is DownloadCapabilityResult.Failure -> failed = true
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
        if (currentGeneration != generation) return
        state = when {
            failed -> PlaylistDownloadQualityState.Error
            selected.size != ids.size || queries.any { it.second == null } -> PlaylistDownloadQualityState.Empty
            else -> {
                val options = playlistDownloadOptions(selected, capabilitiesById, policy)
                if (options.isEmpty()) PlaylistDownloadQualityState.Empty
                else PlaylistDownloadQualityState.Content(request, selected, options)
            }
        }
        FourIssuePadDiagnostics.downloadPickerState(
            diagnosticBackend,
            when (state) {
                PlaylistDownloadQualityState.Idle -> "IDLE"
                PlaylistDownloadQualityState.Loading -> "LOADING"
                is PlaylistDownloadQualityState.Content -> "CONTENT"
                PlaylistDownloadQualityState.Empty -> "EMPTY"
                PlaylistDownloadQualityState.Error -> "ERROR"
            },
            selected.size,
            (state as? PlaylistDownloadQualityState.Content)?.options?.size ?: 0,
        )
    }
}

fun playlistDownloadOptions(
    tracks: List<Song>,
    capabilitiesByTrackId: Map<String, List<DownloadQualityCapability>>,
    policy: PlaylistDownloadQualityPolicy = PlaylistDownloadQualityPolicy.ProviderCapabilities,
): List<PlaylistDownloadOption> {
    if (tracks.isEmpty() || tracks.any { it.id !in capabilitiesByTrackId }) return emptyList()
    val durations = tracks.mapNotNull(Song::durationMs)
    val hasCompleteDuration = durations.size == tracks.size
    fun estimatedBytes(quality: AudioQuality): Long? = if (hasCompleteDuration) {
        estimatePlaylistDownloadBytes(durations, quality)
    } else {
        null
    }
    return when (policy) {
        PlaylistDownloadQualityPolicy.StandardAuthorizedSingle -> AudioQuality.providerRequestable.map { quality ->
            val access = tracks.map { song ->
                capabilitiesByTrackId.getValue(song.id)
                    .firstOrNull { capability -> capability.quality == quality }
                    ?.access
            }
            val enabled = access.all { it == DownloadAccess.Free }
            val reason = when {
                enabled -> null
                access.any { it == DownloadAccess.AuthRequired } -> "需要登录或额外下载授权"
                access.any { it == DownloadAccess.VipRequired } -> "尚未验证当前会员下载权限"
                access.any { it is DownloadAccess.Unavailable } -> "该音质不可下载"
                else -> "未提供该音质的可验证下载资源"
            }
            PlaylistDownloadOption(
                quality = quality,
                label = playlistDownloadQualityLabel(quality),
                estimatedBytes = null,
                requiresPrivilege = access.any { it == DownloadAccess.VipRequired },
                downloadAccess = access.singleOrNull(),
                enabled = enabled,
                unavailableReason = reason,
            )
        }
        PlaylistDownloadQualityPolicy.LiteSingleTruthful -> AudioQuality.providerRequestable.map { quality ->
            val access = tracks.map { song ->
                capabilitiesByTrackId.getValue(song.id)
                    .firstOrNull { capability -> capability.quality == quality }
                    ?.access
            }
            val enabled = access.all {
                it == DownloadAccess.Free ||
                    it == DownloadAccess.VipRequired ||
                    it == DownloadAccess.ExactSourceCandidate ||
                    it == DownloadAccess.Unresolved
            }
            val reason = when {
                enabled && access.any {
                    it == DownloadAccess.ExactSourceCandidate || it == DownloadAccess.Unresolved
                } -> "下载时验证实际权限"
                enabled -> null
                access.any { it == DownloadAccess.AuthRequired } -> "需要登录或额外下载授权"
                access.any { it is DownloadAccess.Unavailable } -> "该音质暂不可下载"
                else -> "Provider 未提供该音质的可验证资源"
            }
            PlaylistDownloadOption(
                quality = quality,
                label = playlistDownloadQualityLabel(quality),
                estimatedBytes = if (enabled) estimatedBytes(quality) else null,
                requiresPrivilege = access.any { it == DownloadAccess.VipRequired },
                enabled = enabled,
                unavailableReason = reason,
                downloadAccess = access.singleOrNull(),
            )
        }
        PlaylistDownloadQualityPolicy.ProviderCapabilities -> AudioQuality.providerRequestable.mapNotNull { quality ->
            val access = tracks.map { song ->
                capabilitiesByTrackId.getValue(song.id)
                    .firstOrNull { capability -> capability.quality == quality }
                    ?.access
            }
            if (access.any { it != DownloadAccess.Free && it != DownloadAccess.VipRequired }) {
                return@mapNotNull null
            }
            PlaylistDownloadOption(
                quality = quality,
                label = playlistDownloadQualityLabel(quality),
                estimatedBytes = estimatedBytes(quality),
                requiresPrivilege = access.any { it == DownloadAccess.VipRequired },
            )
        }
        PlaylistDownloadQualityPolicy.LiteStandardOnly -> AudioQuality.providerRequestable.map { quality ->
            val capabilities = tracks.map { song ->
                capabilitiesByTrackId.getValue(song.id)
                    .firstOrNull { capability -> capability.quality == quality }
            }
            val access = capabilities.map { it?.access }
            val identityMatches = tracks.zip(capabilities).all { (song, capability) ->
                val songHash = song.hash?.trim()
                capability != null &&
                    !songHash.isNullOrEmpty() &&
                    capability.providerRenditionHash.equals(songHash, ignoreCase = true)
            }
            val enabled = quality == AudioQuality.Standard &&
                access.all { it == DownloadAccess.Free } &&
                identityMatches
            val reason = when {
                enabled -> null
                quality != AudioQuality.Standard -> "Lite 当前仅支持标准音质下载"
                access.any { it == DownloadAccess.VipRequired } -> "当前歌曲需要会员下载权限"
                access.any { it == DownloadAccess.AuthRequired } -> "当前歌曲需要登录或额外授权"
                access.any { it is DownloadAccess.Unavailable } -> "当前歌曲暂无下载权限"
                access.all { it == DownloadAccess.Free } && !identityMatches -> "标准音质下载身份不匹配"
                else -> "当前歌曲未提供标准音质下载权限"
            }
            PlaylistDownloadOption(
                quality = quality,
                label = playlistDownloadQualityLabel(quality),
                estimatedBytes = estimatedBytes(quality),
                requiresPrivilege = access.any { it == DownloadAccess.VipRequired },
                enabled = enabled,
                unavailableReason = reason,
            )
        }
    }
}

fun playlistDownloadConfirmation(
    request: PlaylistDownloadRequest,
    state: PlaylistDownloadQualityState,
    chosenQuality: AudioQuality?,
    tracks: List<Song>,
): Pair<List<Song>, AudioQuality>? {
    val content = state as? PlaylistDownloadQualityState.Content ?: return null
    val quality = chosenQuality ?: return null
    val ids = request.trackIds.distinct()
    val byId = tracks.associateBy(Song::id)
    val selected = ids.mapNotNull(byId::get)
    if (ids.isEmpty() || selected.size != ids.size || content.request != request || content.tracks != selected) return null
    if (content.options.none { it.quality == quality && it.enabled }) return null
    return selected to quality
}

fun playlistSharePayload(detail: PlaylistDetail): PlaylistSharePayload {
    val temporaryLink = "https://example.invalid/kugouconcept/playlist/${detail.id}"
    val creatorLine = detail.creator?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
    return PlaylistSharePayload(
        title = detail.title,
        copyLink = temporaryLink,
        systemShareText = "${detail.title}$creatorLine\n$temporaryLink",
        isTemporary = true,
    )
}

fun selectedPlaylistTracks(
    displayedTracks: List<Song>,
    selectedIds: Collection<String>,
): List<Song> {
    val ids = selectedIds.toSet()
    return displayedTracks.filter { track -> track.id in ids }
}

fun playlistDownloadQualityLabel(quality: AudioQuality): String = when (quality) {
    AudioQuality.Standard -> "标准音质"
    AudioQuality.HighQuality -> "HQ 高品音质"
    AudioQuality.SuperQuality -> "SQ 无损音质"
    AudioQuality.HiRes -> "Hi-Res 音质"
    AudioQuality.Unknown -> "未知音质"
}

internal fun AudioQuality.estimatedDownloadBitrateKbps(): Long? = when (this) {
    AudioQuality.Standard -> 128L
    AudioQuality.HighQuality -> 320L
    AudioQuality.SuperQuality -> 900L
    AudioQuality.HiRes -> 1_800L
    AudioQuality.Unknown -> null
}

private fun estimatePlaylistDownloadBytes(
    durationsMs: List<Long>,
    quality: AudioQuality,
): Long? {
    val bitrateKbps = quality.estimatedDownloadBitrateKbps() ?: return null
    val totalSeconds = durationsMs.sumOf { duration -> duration.coerceAtLeast(0L) } / 1_000.0
    return (totalSeconds * bitrateKbps * 1_000.0 / 8.0).toLong()
}
