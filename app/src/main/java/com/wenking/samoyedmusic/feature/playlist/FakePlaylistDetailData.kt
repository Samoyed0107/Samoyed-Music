package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.songaction.isDownloadStructurallyRequestable

data class PlaylistPlaybackSelection(
    val queue: List<Song>,
    val startIndex: Int,
)

data class PlaylistTrackDownloadCapability(
    val trackId: String,
    val availableQualities: Set<AudioQuality>,
    val requiresPrivilege: Boolean,
)

data class PlaylistDetail(
    val playlist: PlaylistSummary,
    val creator: String?,
    val description: String?,
    val tags: List<String>,
    val tracks: List<Song>,
    val downloadCapabilities: List<PlaylistTrackDownloadCapability>,
    val artworkUrl: String? = null,
    val creatorArtworkUrl: String? = null,
    val creatorId: String? = null,
    val sourceTrackCount: Int = tracks.size,
    val creatorVerified: Boolean = true,
    val searchReportedSongCount: Int? = null,
    val songListUnavailable: Boolean = false,
    /** True only when the playable canonical queue covers every Provider row. */
    val tracksComplete: Boolean = true,
    /** Raw Provider-reported row total; never fabricate missing canonical songs from it. */
    val providerReportedSongCount: Int? = null,
    /** Raw rows consumed across successful Provider pages. */
    val providerRawRowsLoaded: Int = tracks.size,
    /** Provider pagination exhausted, independent of canonical mapping completeness. */
    val providerPagesComplete: Boolean = tracksComplete,
    /** Next Provider offset proven by the last accepted page; null once pagination is complete. */
    val providerResumeCursor: Int? = null,
    /** Fingerprints of accepted Provider pages, retained across bounded Resume attempts. */
    val providerPageFingerprints: Set<String> = emptySet(),
) {
    val id: String get() = playlist.id
    val title: String get() = playlist.title
    val songCountLabel: String get() = when {
        songListUnavailable -> "歌曲列表暂不可用"
        providerRawRowsLoaded > 0 && tracks.isEmpty() ->
            "Provider 已返回${providerRawRowsLoaded}条歌曲记录 · 暂无可验证播放身份"
        !providerPagesComplete ->
            "已加载${tracks.size}首 · 共${providerReportedSongCount ?: searchReportedSongCount ?: sourceTrackCount}条"
        providerReportedSongCount != null && sourceTrackCount != providerReportedSongCount ->
            "${tracks.size}首可用 · 来源共${providerReportedSongCount}条"
        searchReportedSongCount != null && tracks.size != searchReportedSongCount ->
            "${tracks.size}首可用 · 搜索共${searchReportedSongCount}条"
        else -> "${sourceTrackCount}首歌曲"
    }

    val hasCompletePlayableCoverage: Boolean
        get() = tracksComplete && providerPagesComplete
    val artworkIdentity: String get() = artworkUrl ?: "playlist-cover-$id"

    val playAllSelection: PlaylistPlaybackSelection
        get() = PlaylistPlaybackSelection(queue = tracks, startIndex = 0)

    fun playbackSelectionForIndex(index: Int): PlaylistPlaybackSelection? =
        index.takeIf(tracks.indices::contains)
            ?.let { startIndex -> PlaylistPlaybackSelection(queue = tracks, startIndex = startIndex) }

    fun downloadCapabilityFor(trackId: String): PlaylistTrackDownloadCapability? =
        downloadCapabilities.firstOrNull { capability -> capability.trackId == trackId }
}

internal fun playlistTrackDownloadCapabilityFor(track: Song): PlaylistTrackDownloadCapability {
    val qualityIndex = AudioQuality.providerRequestable.indexOf(track.quality)
    val availableQualities = if (qualityIndex >= 0) {
        AudioQuality.providerRequestable
            .take(qualityIndex + 1)
            .filterTo(linkedSetOf()) { quality -> isDownloadStructurallyRequestable(track, quality) }
    } else {
        emptySet()
    }
    return PlaylistTrackDownloadCapability(
        trackId = track.id,
        availableQualities = availableQualities,
        requiresPrivilege = false,
    )
}

object FakePlaylistDetailData {
    private val creators = listOf(
        "Lemon Tea",
        "夜雨听风",
        "酷狗音乐人",
        "Blue Hour",
        "听见生活",
    )

    private val tagGroups = listOf(
        listOf("华语", "夜晚", "流行", "轻音乐"),
        listOf("治愈", "安静", "独处", "放松"),
        listOf("通勤", "节奏", "精选", "循环"),
        listOf("欧美", "R&B", "女声", "氛围"),
        listOf("经典", "收藏", "旋律", "耐听"),
    )

    val allDetails: List<PlaylistDetail> = FakePlaylistCatalog.allPlaylists.map { playlist ->
        buildDetail(playlist)
    }

    private val detailsById = allDetails.associateBy(PlaylistDetail::id)

    init {
        check(detailsById.size == FakePlaylistCatalog.allPlaylists.size) {
            "Every fake playlist must have exactly one detail entry"
        }
        check(allDetails.all { detail -> detail.tracks.isNotEmpty() }) {
            "Fake playlist details must contain playable tracks"
        }
        check(allDetails.all { detail ->
            detail.tracks.map(Song::id).distinct().size == detail.tracks.size
        }) {
            "Track IDs must be unique inside each fake playlist"
        }
    }

    fun detail(playlistId: String?): PlaylistDetail? = detailsById[playlistId]

    fun ownedDetail(
        playlist: PlaylistSummary,
        tracks: List<Song>,
    ): PlaylistDetail {
        val seed = positiveHash(playlist.id)
        val staticDetail = detailsById[playlist.id]
        return PlaylistDetail(
            playlist = playlist,
            creator = staticDetail?.creator ?: "夜雨听风",
            description = playlist.description?.takeIf(String::isNotBlank)
                ?: staticDetail?.description
                ?: "把适合此刻的旋律收进同一段旅程。",
            tags = staticDetail?.tags ?: tagGroups[seed % tagGroups.size],
            tracks = tracks,
            downloadCapabilities = tracks.map(::playlistTrackDownloadCapabilityFor),
        )
    }

    private fun buildDetail(playlist: PlaylistSummary): PlaylistDetail {
        val seed = positiveHash(playlist.id)
        val trackCount = playlist.songCount ?: DEFAULT_DISCOVER_TRACK_COUNT
        val templateOffset = seed % FakeMusicData.songs.size
        val tracks = List(trackCount) { index ->
            val template = FakeMusicData.songs[(templateOffset + index) % FakeMusicData.songs.size]
            val trackNumber = (index + 1).toString().padStart(3, '0')
            template.copy(
                id = "${playlist.id}-track-$trackNumber",
                hash = "fake-${playlist.id}-$trackNumber",
                title = if (index < FakeMusicData.songs.size) {
                    template.title
                } else {
                    "${template.title} · ${index + 1}"
                },
                artworkUrl = null,
            )
        }

        return PlaylistDetail(
            playlist = playlist,
            creator = creators[seed % creators.size],
            description = playlist.description?.takeIf(String::isNotBlank)
                ?: "把适合此刻的旋律收进同一段旅程。",
            tags = tagGroups[seed % tagGroups.size],
            tracks = tracks,
            downloadCapabilities = tracks.map(::playlistTrackDownloadCapabilityFor),
        )
    }

    private fun positiveHash(value: String): Int = value.hashCode() and Int.MAX_VALUE

    private const val DEFAULT_DISCOVER_TRACK_COUNT = 36
}
