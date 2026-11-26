package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackRecentContext
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchItem
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState
import com.wenking.samoyedmusic.feature.library.components.CollectionSongSortProjection
import com.wenking.samoyedmusic.feature.library.components.CollectionSortOption
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.library.components.SongCollectionSortContext
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionDefinition
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionPolicy
import com.wenking.samoyedmusic.feature.library.components.filterCollectionSearchItems
import com.wenking.samoyedmusic.feature.library.components.collectionSongSortSpec
import com.wenking.samoyedmusic.feature.library.components.sortCollectionItems
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

enum class LocalDownloadSection(val label: String) {
    Local("本地"),
    Downloaded("下载"),
}

enum class LocalMediaCategory(val label: String) {
    Songs("歌曲"),
    Artists("歌手"),
    Albums("专辑"),
    Videos("视频"),
}

fun localMediaCategories(section: LocalDownloadSection): List<LocalMediaCategory> = when (section) {
    LocalDownloadSection.Local -> listOf(
        LocalMediaCategory.Songs,
        LocalMediaCategory.Artists,
        LocalMediaCategory.Albums,
    )
    LocalDownloadSection.Downloaded -> listOf(
        LocalMediaCategory.Songs,
        LocalMediaCategory.Videos,
    )
}

fun normalizeLocalMediaCategory(
    section: LocalDownloadSection,
    category: LocalMediaCategory,
): LocalMediaCategory = category.takeIf { it in localMediaCategories(section) }
    ?: LocalMediaCategory.Songs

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
    val audioAssetCapability: LocalAudioAssetCapability

    fun asPlaybackSong(): Song
}

enum class LocalBackingFileAvailability {
    Available,
    Missing,
    Unavailable,
}

enum class LocalCloudUploadRestriction {
    None,
    VipRestricted,
}

/** Explicit Local-domain capability used by Cloud without probing demo paths or display text. */
data class LocalAudioAssetCapability(
    val backingFileAvailability: LocalBackingFileAvailability,
    val sizeBytes: Long?,
    val cloudUploadRestriction: LocalCloudUploadRestriction = LocalCloudUploadRestriction.None,
) {
    init {
        require(sizeBytes == null || sizeBytes >= 0L)
    }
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
    val format: String?,
    val fileSizeLabel: String?,
    val addedTimeLabel: String,
    val localLocation: String,
    val kugouSongMapping: Song? = null,
    override val audioAssetCapability: LocalAudioAssetCapability = LocalAudioAssetCapability(
        backingFileAvailability = LocalBackingFileAvailability.Available,
        sizeBytes = null,
    ),
    val canonicalPlaybackSong: Song? = null,
    val mediaStoreAssetKey: MediaStoreAssetKey? = null,
    val membershipAuthoritative: Boolean = false,
    val isPlayable: Boolean = audioAssetCapability.backingFileAvailability == LocalBackingFileAvailability.Available,
    val availabilityLabel: String? = null,
) : LocalDownloadTrack {
    override fun asPlaybackSong(): Song = canonicalPlaybackSong ?: kugouSongMapping ?: Song(
        id = id,
        hash = null,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = if (isPlayable) mediaStoreAssetKey?.let {
            com.wenking.samoyedmusic.feature.localmusic.artwork.localEmbeddedArtworkUri(it)
        } else null,
        durationMs = durationMs,
        quality = quality,
        playbackAccess = PlaybackAccess.Free,
    )
}

internal enum class LocalPermissionRecoveryAction {
    RequestRuntimePermission,
    OpenSettings,
}

/** Global recovery uses app permission truth plus authoritative Local membership, never row labels. */
internal data class LocalPermissionRecoveryPresentation(
    val action: LocalPermissionRecoveryAction,
) {
    val message: String = "需要媒体访问权限才能播放本地歌曲"
    val actionLabel: String = "允许访问"
}

internal fun localPermissionRecoveryPresentation(
    tracks: List<LocalExternalTrack>,
    mediaPermissionGranted: Boolean,
    importState: LocalImportUiState,
): LocalPermissionRecoveryPresentation? {
    val hasAuthoritativeLocalMember = tracks.any(LocalExternalTrack::membershipAuthoritative)
    if (mediaPermissionGranted || !hasAuthoritativeLocalMember) return null
    return LocalPermissionRecoveryPresentation(
        action = if (importState is LocalImportUiState.PermissionDenied &&
            importState.denial == LocalImportPermissionDenial.Permanent
        ) {
            LocalPermissionRecoveryAction.OpenSettings
        } else {
            LocalPermissionRecoveryAction.RequestRuntimePermission
        },
    )
}

/** A completed download managed by Kugou, retaining its remote Song identity. */
data class DownloadedKugouTrack(
    override val id: String,
    val song: Song,
    override val artworkStyle: LocalArtworkStyle,
    val downloadedQualityLabel: String,
    val format: String?,
    val fileSizeLabel: String?,
    val downloadedTimeLabel: String?,
    val localLocation: String?,
    override val audioAssetCapability: LocalAudioAssetCapability = LocalAudioAssetCapability(
        backingFileAvailability = LocalBackingFileAvailability.Available,
        sizeBytes = null,
    ),
    val managedDownloadId: String? = null,
    val mediaStoreAssetKey: MediaStoreAssetKey? = null,
    val isPlayable: Boolean = audioAssetCapability.backingFileAvailability == LocalBackingFileAvailability.Available,
    val canonicalBaseContentKey: String? = null,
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
}

data class LocalPageAction(
    val id: LocalPageActionId,
    val label: String,
)

object LocalPageActionPolicy {
    val actions = listOf(
        LocalPageAction(
            id = LocalPageActionId.ScanSongs,
            label = "扫描歌曲",
        ),
    )
}

fun LocalDownloadTrack.asPlaybackQueueEntry(): PlaybackQueueEntry = PlaybackQueueEntry(
    song = asPlaybackSong(),
    source = when (this) {
        is LocalExternalTrack -> PlaybackQueueSource.LocalLibrary
        is DownloadedKugouTrack -> PlaybackQueueSource.ManagedDownload
    },
    sourceContext = when (this) {
        is LocalExternalTrack -> PlaybackSourceContext.LocalMediaLocation(localLocation)
        is DownloadedKugouTrack -> localLocation?.let(PlaybackSourceContext::LocalMediaLocation)
            ?: PlaybackSourceContext.RemoteResolution
    },
    recentContext = when (this) {
        is LocalExternalTrack -> mediaStoreAssetKey?.let { PlaybackRecentContext(localMediaStoreAssetKey = it) }
        is DownloadedKugouTrack -> null
    },
)

fun LocalDownloadTrack.isPlaybackEligible(): Boolean = when (this) {
    is LocalExternalTrack -> isPlayable
    is DownloadedKugouTrack -> isPlayable
}

data class LocalPlaybackRequest(
    val entries: List<PlaybackQueueEntry>,
    val startIndex: Int,
) {
    val queue: List<Song> get() = entries.map { requireNotNull(it.song) }
}

fun localPlaybackRequest(
    visibleTracks: List<LocalDownloadTrack>,
    selectedTrackId: String,
): LocalPlaybackRequest? {
    val selected = visibleTracks.firstOrNull { it.id == selectedTrackId } ?: return null
    if (!selected.isPlaybackEligible()) return null
    val playableTracks = visibleTracks.filter(LocalDownloadTrack::isPlaybackEligible)
    val selectedIndex = playableTracks.indexOfFirst { it.id == selectedTrackId }
    if (selectedIndex < 0) return null

    return LocalPlaybackRequest(
        entries = playableTracks.map(LocalDownloadTrack::asPlaybackQueueEntry),
        startIndex = selectedIndex,
    )
}

data class LocalArtistCollection(
    val id: String,
    val artist: String,
    val songCount: Int,
    val artworkStyle: LocalArtworkStyle,
    val artworkUrl: String? = null,
    val section: LocalDownloadSection = LocalDownloadSection.Local,
)

data class LocalAlbumCollection(
    val id: String,
    val album: String,
    val artist: String,
    val songCount: Int,
    val artworkStyle: LocalArtworkStyle,
    val artworkUrl: String? = null,
    val section: LocalDownloadSection = LocalDownloadSection.Local,
)

data class LocalBrowseCollectionPolicy(
    val search: Boolean = false,
    val sort: Boolean = false,
    val manage: Boolean = false,
    val multiSelect: Boolean = false,
)

fun localTrackIndexById(tracks: List<LocalDownloadTrack>): Map<String, Int> = buildMap {
    tracks.forEachIndexed { index, track -> putIfAbsent(track.id, index) }
}

val localArtistsBrowsePolicy = LocalBrowseCollectionPolicy()
val localAlbumsBrowsePolicy = LocalBrowseCollectionPolicy()

fun groupLocalArtists(tracks: List<LocalDownloadTrack>): List<LocalArtistCollection> =
    groupArtists(tracks, LocalDownloadSection.Local)

fun groupDownloadedArtists(tracks: List<DownloadedKugouTrack>): List<LocalArtistCollection> =
    groupArtists(tracks, LocalDownloadSection.Downloaded)

private fun groupArtists(
    tracks: List<LocalDownloadTrack>,
    section: LocalDownloadSection,
): List<LocalArtistCollection> =
    tracks.groupBy { normalizedArtist(it.artist) }
        .map { (artist, groupedTracks) ->
            LocalArtistCollection(
                id = artistCollectionId(section, artist),
                artist = artist,
                songCount = groupedTracks.size,
                artworkStyle = groupedTracks.first().artworkStyle,
                // These groups have no actual artist portrait source. Album artwork stays on songs/albums.
                artworkUrl = null,
                section = section,
            )
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, LocalArtistCollection::artist))

fun groupLocalAlbums(tracks: List<LocalDownloadTrack>): List<LocalAlbumCollection> =
    groupAlbums(tracks, LocalDownloadSection.Local)

fun groupDownloadedAlbums(tracks: List<DownloadedKugouTrack>): List<LocalAlbumCollection> =
    groupAlbums(tracks, LocalDownloadSection.Downloaded)

private fun groupAlbums(
    tracks: List<LocalDownloadTrack>,
    section: LocalDownloadSection,
): List<LocalAlbumCollection> =
    tracks.groupBy {
        val album = normalizedAlbum(it.album)
        val artist = normalizedArtist(it.artist)
        album to artist
    }.map { (identity, groupedTracks) ->
        LocalAlbumCollection(
            id = albumCollectionId(section, identity.first, identity.second),
            album = identity.first,
            artist = identity.second,
            songCount = groupedTracks.size,
            artworkStyle = groupedTracks.first().artworkStyle,
            artworkUrl = com.wenking.samoyedmusic.feature.localmusic.artwork.localAlbumArtworkUri(
                groupedTracks.map { it.asPlaybackSong().artworkUrl },
            ),
            section = section,
        )
    }.sortedWith(
        compareBy(String.CASE_INSENSITIVE_ORDER, LocalAlbumCollection::album)
            .thenBy(String.CASE_INSENSITIVE_ORDER, LocalAlbumCollection::artist),
    )

fun tracksForArtistCollection(
    collectionId: String,
    tracks: List<LocalDownloadTrack>,
    section: LocalDownloadSection,
): List<LocalDownloadTrack> = tracks.filter { track ->
    artistCollectionId(section, normalizedArtist(track.artist)) == collectionId
}

fun LocalDownloadTrack.sourceAwareAssetId(): String = when (this) {
    is LocalExternalTrack -> "external:$id"
    is DownloadedKugouTrack -> "managed-download:$id"
}

fun tracksForAlbumCollection(
    collectionId: String,
    tracks: List<LocalDownloadTrack>,
    section: LocalDownloadSection,
): List<LocalDownloadTrack> = tracks.filter { track ->
    albumCollectionId(
        section = section,
        album = normalizedAlbum(track.album),
        artist = normalizedArtist(track.artist),
    ) == collectionId
}

fun artistCollectionId(section: LocalDownloadSection, artist: String): String =
    stableCollectionId(
        prefix = if (section == LocalDownloadSection.Local) "local-artist" else "download-artist",
        identity = normalizedArtist(artist),
    )

fun albumCollectionId(section: LocalDownloadSection, album: String, artist: String): String =
    stableCollectionId(
        prefix = if (section == LocalDownloadSection.Local) "local-album" else "download-album",
        identity = "${normalizedAlbum(album)}\u0000${normalizedArtist(artist)}",
    )

private fun normalizedArtist(artist: String): String = artist.trim().ifEmpty { "未知歌手" }

private fun normalizedAlbum(album: String): String = album.trim().ifEmpty { "未知专辑" }

private fun stableCollectionId(prefix: String, identity: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(identity.toByteArray(StandardCharsets.UTF_8))
        .take(12)
        .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
    return "$prefix-$digest"
}

fun localTrackSortOptions(section: LocalDownloadSection): List<CollectionSortOption<LocalDownloadTrack>> =
    localTrackSortSpec(
        when (section) {
            LocalDownloadSection.Local -> SongCollectionSortContext.LocalSongs
            LocalDownloadSection.Downloaded -> SongCollectionSortContext.DownloadSongs
        },
    ).options

fun localTrackSortSpec(context: SongCollectionSortContext) = collectionSongSortSpec(
    context = context,
    projection = CollectionSongSortProjection<LocalDownloadTrack>(
        stableId = LocalDownloadTrack::id,
        title = LocalDownloadTrack::title,
        artist = LocalDownloadTrack::artist,
    ),
)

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

enum class LocalSelectionDestructiveKind { RemoveExternalLocal, DeleteManagedDownload, MixedSources }

data class LocalSelectionPlan(
    val selectedTracks: List<LocalDownloadTrack>,
    val playbackSongs: List<Song>,
    val playbackEntries: List<PlaybackQueueEntry>,
    val playlistSongs: List<Song>,
    val externalTrackIds: List<String>,
    val managedTrackIds: List<String>,
    val destructiveKind: LocalSelectionDestructiveKind?,
) {
    val allPlaylistEligible: Boolean
        get() = selectedTracks.isNotEmpty() && playlistSongs.size == selectedTracks.size
}

fun localSelectionPlan(tracks: Collection<LocalDownloadTrack>): LocalSelectionPlan {
    val selected = tracks.distinctBy(LocalDownloadTrack::sourceAwareAssetId)
    val playable = selected.filter(LocalDownloadTrack::isPlaybackEligible)
    val external = selected.filterIsInstance<LocalExternalTrack>()
    val managed = selected.filterIsInstance<DownloadedKugouTrack>()
    val destructiveKind = when {
        selected.isEmpty() -> null
        external.size == selected.size -> LocalSelectionDestructiveKind.RemoveExternalLocal
        managed.size == selected.size -> LocalSelectionDestructiveKind.DeleteManagedDownload
        else -> LocalSelectionDestructiveKind.MixedSources
    }
    return LocalSelectionPlan(
        selectedTracks = selected,
        playbackSongs = playable.map(LocalDownloadTrack::asPlaybackSong),
        playbackEntries = playable.map(LocalDownloadTrack::asPlaybackQueueEntry),
        playlistSongs = selected.mapNotNull { track ->
            when (track) {
                is LocalExternalTrack -> track.kugouSongMapping
                is DownloadedKugouTrack -> track.song
            }
        },
        externalTrackIds = external.map(LocalExternalTrack::id),
        managedTrackIds = managed.map(DownloadedKugouTrack::id),
        destructiveKind = destructiveKind,
    )
}

fun localUnionSelectionPolicy(plan: LocalSelectionPlan): CollectionSelectionActionPolicy =
    CollectionSelectionActionPolicy(
        id = "local_union_songs",
        actions = buildList {
            add(CollectionSelectionActionDefinition(CollectionSelectionActionId.Play, "播放"))
            add(CollectionSelectionActionDefinition(CollectionSelectionActionId.PlayNext, "下一首播放"))
            add(
                CollectionSelectionActionDefinition(
                    CollectionSelectionActionId.AddTo,
                    "添加到",
                    available = plan.allPlaylistEligible,
                ),
            )
            when (plan.destructiveKind) {
                LocalSelectionDestructiveKind.RemoveExternalLocal -> Unit
                LocalSelectionDestructiveKind.DeleteManagedDownload -> add(
                    CollectionSelectionActionDefinition(
                        CollectionSelectionActionId.DeleteDownload,
                        "删除下载",
                        destructive = true,
                    ),
                )
                LocalSelectionDestructiveKind.MixedSources,
                null,
                -> Unit
            }
        },
    )

object LocalScanPolicy {
    const val sourceDescription = "用户可见的本地音乐来源"
    const val isDeterministicFake = true
    const val performsStorageAccess = false
    const val mutatesPlayback = false
}

sealed interface LocalScanState {
    data class LastScanned(
        val discoveredSongCount: Int = 4,
        val lastUpdatedLabel: String = "1 分钟前",
    ) : LocalScanState

    data object Scanning : LocalScanState

    data class Completed(
        val discoveredSongCount: Int = 6,
        val lastUpdatedLabel: String = "刚刚",
    ) : LocalScanState

    fun start(): LocalScanState = when (this) {
        Scanning -> this
        is LastScanned,
        is Completed,
        -> Scanning
    }

    fun complete(): LocalScanState = when (this) {
        Scanning -> Completed()
        is LastScanned,
        is Completed,
        -> this
    }
}

enum class LocalConfirmationKind { RemoveLocal, DeleteDownload }

data class LocalConfirmationRequest(
    val kind: LocalConfirmationKind,
    val trackIds: List<String>,
    val targetLabel: String,
) {
    val mutatesPhysicalFiles: Boolean = false
    val title: String = when (kind) {
        LocalConfirmationKind.RemoveLocal -> "从本地音乐移除"
        LocalConfirmationKind.DeleteDownload -> "删除下载"
    }
    val message: String = when (kind) {
        LocalConfirmationKind.RemoveLocal -> "确定从本地音乐移除“$targetLabel”吗？歌曲文件将保留在设备中。"
        LocalConfirmationKind.DeleteDownload -> "确定删除“$targetLabel”的下载吗？"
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
