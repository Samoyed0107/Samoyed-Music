package com.kugouconcept.pad.feature.localmusic

import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.PlaybackAccess
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.CollectionSearchItem
import com.kugouconcept.pad.feature.library.components.CollectionSearchState
import com.kugouconcept.pad.feature.library.components.CollectionSortOption
import com.kugouconcept.pad.feature.library.components.CollectionSortState
import com.kugouconcept.pad.feature.library.components.filterCollectionSearchItems
import com.kugouconcept.pad.feature.library.components.sortCollectionItems

enum class LocalDownloadSection(val label: String) {
    Local("本地"),
    Downloaded("下载"),
}

enum class LocalMediaCategory(val label: String) {
    Songs("歌曲"),
    Artists("歌手"),
    Albums("专辑"),
}

enum class LocalArtworkStyle {
    Autumn,
    Concert,
    Coast,
    BlueHour,
    Missing,
}

sealed interface LocalDownloadTrack {
    val id: String
    val title: String
    val artist: String
    val album: String
    val durationMs: Long
    val quality: AudioQuality
    val artworkStyle: LocalArtworkStyle

    fun asPlaybackSong(): Song
}

/** A file discovered on the current device, with an optional Kugou entity mapping. */
data class LocalExternalTrack(
    override val id: String,
    override val title: String,
    override val artist: String,
    override val album: String,
    override val durationMs: Long,
    override val quality: AudioQuality,
    override val artworkStyle: LocalArtworkStyle,
    val format: String,
    val fileSizeLabel: String,
    val addedTimeLabel: String,
    val localLocation: String,
    val kugouSongMapping: Song? = null,
) : LocalDownloadTrack {
    override fun asPlaybackSong(): Song = kugouSongMapping ?: Song(
        id = "local-playback:$id",
        hash = null,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = null,
        durationMs = durationMs,
        quality = quality,
        playbackAccess = PlaybackAccess.Free,
    )
}

/** A completed download managed by Kugou, retaining its remote Song identity. */
data class DownloadedKugouTrack(
    override val id: String,
    val song: Song,
    override val artworkStyle: LocalArtworkStyle,
    val downloadedQualityLabel: String,
    val format: String,
    val fileSizeLabel: String,
    val downloadedTimeLabel: String,
    val localLocation: String,
) : LocalDownloadTrack {
    override val title: String get() = song.title
    override val artist: String get() = song.artist
    override val album: String get() = song.album ?: "未知专辑"
    override val durationMs: Long get() = song.durationMs ?: 0L
    override val quality: AudioQuality get() = song.quality

    override fun asPlaybackSong(): Song = song
}

enum class LocalPageActionId {
    ScanSongs,
    RestoreSongs,
    UpgradeQuality,
}

enum class LocalPageActionAvailability {
    Available,
    DeferredHidden,
}

data class LocalPageAction(
    val id: LocalPageActionId,
    val label: String,
    val availability: LocalPageActionAvailability,
) {
    val isVisible: Boolean get() = availability == LocalPageActionAvailability.Available
}

object LocalPageActionPolicy {
    val actions = listOf(
        LocalPageAction(
            id = LocalPageActionId.ScanSongs,
            label = "扫描歌曲",
            availability = LocalPageActionAvailability.Available,
        ),
        LocalPageAction(
            id = LocalPageActionId.RestoreSongs,
            label = "恢复歌曲",
            availability = LocalPageActionAvailability.Available,
        ),
        LocalPageAction(
            id = LocalPageActionId.UpgradeQuality,
            label = "升级音质",
            availability = LocalPageActionAvailability.DeferredHidden,
        ),
    )

    val visibleActions: List<LocalPageAction> = actions.filter(LocalPageAction::isVisible)
}

data class LocalPlaybackRequest(
    val queue: List<Song>,
    val startIndex: Int,
)

fun localPlaybackRequest(
    visibleTracks: List<LocalDownloadTrack>,
    selectedTrackId: String,
): LocalPlaybackRequest? {
    val selectedIndex = visibleTracks.indexOfFirst { it.id == selectedTrackId }
    if (selectedIndex < 0 || visibleTracks.isEmpty()) return null

    return LocalPlaybackRequest(
        queue = visibleTracks.map(LocalDownloadTrack::asPlaybackSong),
        startIndex = selectedIndex,
    )
}

data class LocalArtistCollection(
    val id: String,
    val artist: String,
    val songCount: Int,
    val artworkStyle: LocalArtworkStyle,
)

data class LocalAlbumCollection(
    val id: String,
    val album: String,
    val artist: String,
    val songCount: Int,
    val artworkStyle: LocalArtworkStyle,
)

data class LocalBrowseCollectionPolicy(
    val search: Boolean = false,
    val sort: Boolean = false,
    val manage: Boolean = false,
    val multiSelect: Boolean = false,
)

val localArtistsBrowsePolicy = LocalBrowseCollectionPolicy()
val localAlbumsBrowsePolicy = LocalBrowseCollectionPolicy()

fun groupLocalArtists(tracks: List<LocalExternalTrack>): List<LocalArtistCollection> =
    tracks.groupBy { it.artist.trim().ifEmpty { "未知歌手" } }
        .map { (artist, groupedTracks) ->
            LocalArtistCollection(
                id = "local-artist:$artist",
                artist = artist,
                songCount = groupedTracks.size,
                artworkStyle = groupedTracks.first().artworkStyle,
            )
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, LocalArtistCollection::artist))

fun groupLocalAlbums(tracks: List<LocalExternalTrack>): List<LocalAlbumCollection> =
    tracks.groupBy {
        val album = it.album.trim().ifEmpty { "未知专辑" }
        val artist = it.artist.trim().ifEmpty { "未知歌手" }
        album to artist
    }.map { (identity, groupedTracks) ->
        LocalAlbumCollection(
            id = "local-album:${identity.first}|${identity.second}",
            album = identity.first,
            artist = identity.second,
            songCount = groupedTracks.size,
            artworkStyle = groupedTracks.first().artworkStyle,
        )
    }.sortedWith(
        compareBy(String.CASE_INSENSITIVE_ORDER, LocalAlbumCollection::album)
            .thenBy(String.CASE_INSENSITIVE_ORDER, LocalAlbumCollection::artist),
    )

fun localTrackSortOptions(section: LocalDownloadSection): List<CollectionSortOption<LocalDownloadTrack>> = listOf(
    CollectionSortOption(
        id = "source_time",
        label = when (section) {
            LocalDownloadSection.Local -> "添加时间"
            LocalDownloadSection.Downloaded -> "下载时间"
        },
        comparator = compareBy { 0 },
    ),
    CollectionSortOption("title", "歌曲名", compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }),
    CollectionSortOption("artist", "歌手名", compareBy(String.CASE_INSENSITIVE_ORDER) { it.artist }),
    CollectionSortOption(
        "play_count",
        "播放次数",
        compareByDescending<LocalDownloadTrack> { track -> deterministicLocalPlayCount(track.id) }
            .thenBy(LocalDownloadTrack::id),
    ),
)

private fun deterministicLocalPlayCount(trackId: String): Int = trackId.hashCode().ushr(1) % 1_000

data class LocalTrackCollectionResult(
    val tracks: List<LocalDownloadTrack>,
    val titleMatches: Map<String, List<IntRange>>,
    val artistMatches: Map<String, List<IntRange>>,
    val isExplicitNoResult: Boolean,
)

fun localTrackCollectionResult(
    tracks: List<LocalDownloadTrack>,
    searchState: CollectionSearchState,
    sortState: CollectionSortState,
    sortOptions: List<CollectionSortOption<LocalDownloadTrack>>,
): LocalTrackCollectionResult {
    val searchResults = filterCollectionSearchItems(
        items = tracks.map { track ->
            CollectionSearchItem(track.id, track.title, track.artist, track)
        },
        state = searchState,
    )
    val sorted = sortCollectionItems(
        items = searchResults.items.map { it.item.value },
        state = sortState,
        availableOptions = sortOptions,
    )
    return LocalTrackCollectionResult(
        tracks = sorted,
        titleMatches = searchResults.items.associate { it.item.id to it.titleMatchRanges },
        artistMatches = searchResults.items.associate { it.item.id to it.artistMatchRanges },
        isExplicitNoResult = searchResults.isExplicitNoResult,
    )
}

enum class LocalScanPhase { LastScanned, Scanning, Completed }

data class LocalScanState(
    val phase: LocalScanPhase = LocalScanPhase.LastScanned,
    val scannedTrackCount: Int = 4,
    val lastUpdatedLabel: String = "1 分钟前",
) {
    val isScanning: Boolean get() = phase == LocalScanPhase.Scanning

    fun start(): LocalScanState = copy(phase = LocalScanPhase.Scanning, lastUpdatedLabel = "正在扫描")

    fun complete(): LocalScanState = copy(
        phase = LocalScanPhase.Completed,
        scannedTrackCount = scannedTrackCount + 2,
        lastUpdatedLabel = "刚刚",
    )
}

enum class LocalRestorePhase { Closed, Picking, Completed }

data class LocalRestoreState(
    val phase: LocalRestorePhase = LocalRestorePhase.Closed,
    val availableTrackIds: List<String> = emptyList(),
    val selectedTrackIds: List<String> = emptyList(),
) {
    fun open(availableIds: List<String>): LocalRestoreState = copy(
        phase = LocalRestorePhase.Picking,
        availableTrackIds = availableIds.distinct(),
        selectedTrackIds = emptyList(),
    )

    fun toggle(trackId: String): LocalRestoreState {
        if (phase != LocalRestorePhase.Picking || trackId !in availableTrackIds) return this
        return copy(
            selectedTrackIds = if (trackId in selectedTrackIds) {
                selectedTrackIds - trackId
            } else {
                selectedTrackIds + trackId
            },
        )
    }

    fun complete(): LocalRestoreState = if (selectedTrackIds.isEmpty()) this else copy(
        phase = LocalRestorePhase.Completed,
        availableTrackIds = availableTrackIds - selectedTrackIds.toSet(),
    )

    fun close(): LocalRestoreState = LocalRestoreState()
}

enum class LocalRowActionId {
    PlayNext,
    Favorite,
    AddToPlaylist,
    Share,
    SongInfo,
    RemoveLocal,
    DeleteDownload,
}

data class LocalRowAction(
    val id: LocalRowActionId,
    val label: String,
    val destructive: Boolean = false,
)

fun localRowActions(track: LocalDownloadTrack): List<LocalRowAction> = when (track) {
    is LocalExternalTrack -> buildList {
        add(LocalRowAction(LocalRowActionId.PlayNext, "下一首播放"))
        if (track.kugouSongMapping != null) {
            add(LocalRowAction(LocalRowActionId.Favorite, "收藏"))
            add(LocalRowAction(LocalRowActionId.AddToPlaylist, "添加到歌单"))
        }
        add(LocalRowAction(LocalRowActionId.Share, "分享"))
        add(LocalRowAction(LocalRowActionId.SongInfo, "歌曲信息"))
        add(LocalRowAction(LocalRowActionId.RemoveLocal, "从本地音乐移除", destructive = true))
    }

    is DownloadedKugouTrack -> listOf(
        LocalRowAction(LocalRowActionId.PlayNext, "下一首播放"),
        LocalRowAction(LocalRowActionId.Favorite, "收藏"),
        LocalRowAction(LocalRowActionId.AddToPlaylist, "添加到歌单"),
        LocalRowAction(LocalRowActionId.Share, "分享"),
        LocalRowAction(LocalRowActionId.SongInfo, "歌曲信息"),
        LocalRowAction(LocalRowActionId.DeleteDownload, "删除下载", destructive = true),
    )
}

enum class LocalConfirmationKind { RemoveLocal, DeleteDownload }

data class LocalConfirmationRequest(
    val kind: LocalConfirmationKind,
    val trackIds: List<String>,
    val targetLabel: String,
) {
    val mutatesPhysicalFiles: Boolean = false
    val title: String = when (kind) {
        LocalConfirmationKind.RemoveLocal -> "移除本地歌曲"
        LocalConfirmationKind.DeleteDownload -> "删除下载记录"
    }
    val message: String = when (kind) {
        LocalConfirmationKind.RemoveLocal -> "确定从本地音乐中移除“$targetLabel”？设备中的歌曲文件会保留，可通过恢复歌曲找回。"
        LocalConfirmationKind.DeleteDownload -> "确定从下载列表移除“$targetLabel”？设备中的歌曲文件会保留。"
    }
    val confirmLabel: String = when (kind) {
        LocalConfirmationKind.RemoveLocal -> "移除"
        LocalConfirmationKind.DeleteDownload -> "删除下载"
    }
}

fun localConfirmationRequest(
    kind: LocalConfirmationKind,
    tracks: List<LocalDownloadTrack>,
): LocalConfirmationRequest? {
    if (tracks.isEmpty()) return null
    val label = if (tracks.size == 1) tracks.single().title else "已选 ${tracks.size} 首歌曲"
    return LocalConfirmationRequest(kind, tracks.map { it.id }, label)
}
