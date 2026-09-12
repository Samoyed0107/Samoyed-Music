package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadSection
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import com.wenking.samoyedmusic.feature.localmusic.groupDownloadedAlbums
import com.wenking.samoyedmusic.feature.localmusic.groupDownloadedArtists
import com.wenking.samoyedmusic.feature.localmusic.groupLocalAlbums
import com.wenking.samoyedmusic.feature.localmusic.groupLocalArtists
import com.wenking.samoyedmusic.feature.localmusic.tracksForAlbumCollection
import com.wenking.samoyedmusic.feature.localmusic.tracksForArtistCollection
import com.wenking.samoyedmusic.feature.localmusic.derivedLocalTracks
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.feature.favorite.FavoriteAlbum
import com.wenking.samoyedmusic.feature.favorite.FavoriteArtist
import com.wenking.samoyedmusic.feature.favorite.FavoriteVideo
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData
import com.wenking.samoyedmusic.feature.recent.RecentAlbumEntry
import com.wenking.samoyedmusic.feature.search.FakeSearchAlbumsData
import com.wenking.samoyedmusic.feature.search.SearchAlbumResult

typealias VideoDetail = com.wenking.samoyedmusic.core.model.VideoEntity
typealias VideoQuality = com.wenking.samoyedmusic.core.model.VideoQuality

data class AlbumDetail(
    val id: String,
    val title: String,
    val artist: String,
    val year: String?,
    val genre: String?,
    val songs: List<Song>,
    val artistRef: ArtistRef? = null,
    val artistRefs: List<ArtistRef> = artistRef?.let(::listOf) ?: emptyList(),
    val artworkUrl: String? = null,
    val introduction: String? = null,
    val language: String? = null,
    val providerSongTotal: Int? = null,
)

data class LocalArtistDetail(
    val id: String,
    val artist: String,
    val tracks: List<LocalDownloadTrack>,
    val section: LocalDownloadSection = LocalDownloadSection.Local,
)

data class LocalAlbumDetail(
    val id: String,
    val title: String,
    val artist: String,
    val year: String,
    val tracks: List<LocalDownloadTrack>,
    val section: LocalDownloadSection = LocalDownloadSection.Local,
)

fun ArtistDetail.asFavoriteArtist(): FavoriteArtist = FavoriteArtist(
    id = id,
    name = name,
    artworkIdentity = id,
)

fun AlbumDetail.asFavoriteAlbum(): FavoriteAlbum = FavoriteAlbum(
    id = id,
    title = title,
    artist = artist,
    songCount = songs.size,
    artworkIdentity = id,
)

fun VideoDetail.asFavoriteVideo(): FavoriteVideo = this

object FakeEntityDetailCatalog {
    const val ARTIST_LIN_LAN = "artist-lin-lan"
    const val ARTIST_LIN_YU = "artist-lin-yu"
    const val ARTIST_YAN_HE = "artist-yan-he"
    const val ARTIST_LUO_TIAN_YI = "artist-luo-tianyi"
    const val ALBUM_TIDES = "album-tides"
    const val VIDEO_NIGHT_TRAVEL = "video-night-travel"
    const val LOCAL_ARTIST_JAY = "local-artist-jay"
    const val LOCAL_ALBUM_NOVEMBER_CHOPIN = "local-album-november-chopin"

    private val jayArtistRef = ArtistRef("favorite-artist-jay-chou", "周杰伦")

    val nightTravel = VideoDetail(
        id = VIDEO_NIGHT_TRAVEL,
        title = "夜色漫游",
        artist = "林岚",
        album = "时差与回声",
        durationMs = 292_000L,
        artworkIdentity = "city-blue-hour",
        ownedShareUrl = "https://www.kugou.com/mv/$VIDEO_NIGHT_TRAVEL",
        availableQualities = listOf(VideoQuality.P720, VideoQuality.P1080, VideoQuality.P2K),
        artistRefs = listOf(ArtistRef(ARTIST_LIN_LAN, "林岚")),
    )

    private val artistDetails = listOf(
        ArtistDetail(
            id = ARTIST_LIN_LAN,
            name = "林岚",
            followerLabel = "328.6万粉丝",
            descriptor = "华语 · 独立音乐人",
            songs = listOf(
                song("linlan-001", "雾中的信", "林岚", "雾光低语", 275_000L, AudioQuality.SuperQuality),
                song("linlan-002", "城市微光", "林岚", "城市微光", 268_000L, AudioQuality.SuperQuality),
                song("linlan-003", "告别之后", "林岚", "时差与回声", 292_000L, AudioQuality.HighQuality),
                song("linlan-004", "夜航", "林岚", "夜航", 321_000L, AudioQuality.SuperQuality),
                song("linlan-005", "风停以前", "林岚", "风停以前", 256_000L),
                song("linlan-006", "静默海岸", "林岚", "静默海岸", 280_000L, AudioQuality.HighQuality),
                song("linlan-007", "One More Morning", "林岚", "晨光漫游", 241_000L, AudioQuality.SuperQuality),
            ),
            albums = listOf(
                ArtistAlbumSummary("album-mist-whisper", "雾光低语", "2025"),
                ArtistAlbumSummary("album-time-echo", "时差与回声", "2024"),
                ArtistAlbumSummary("album-city-light", "城市微光", "2023"),
            ),
            videos = listOf(nightTravel),
            introduction = "林岚以清澈的人声与克制的电子氛围描绘城市、海岸与清晨。她的作品常以细腻的旋律记录人与城市之间的距离，也在电子音色与原声乐器之间保留温暖的呼吸感。近年来，她持续通过专辑与现场影像探索夜色、潮汐和清晨等主题。",
            introductionDisclosure = "演示内容",
        ),
        ArtistDetail(
            id = ARTIST_LIN_YU,
            name = "林屿",
            followerLabel = null,
            descriptor = "演示音乐人",
            songs = listOf(song("kugou-download-001", "风经过的地方", "林屿", "蓝色时刻", 238_000L)),
            albums = emptyList(),
            videos = emptyList(),
            introduction = "当前展示的是演示歌手介绍。正式版本将在接入可验证的歌手资料后展示完整简介；在此之前，这段演示文本仅用于呈现统一歌手详情入口，不代表真实人物经历、履历或官方资料。",
            artworkIdentity = ARTIST_LIN_YU,
            introductionDisclosure = "演示内容",
        ),
        ArtistDetail(
            id = ARTIST_YAN_HE,
            name = "言和",
            followerLabel = null,
            descriptor = "虚拟歌手",
            songs = listOf(song("yanhe-demo-001", "演示曲目", "言和", "演示专辑", 236_000L)),
            albums = emptyList(),
            videos = FakeRecentPlaybackData.videoEntries.filter { video ->
                video.artistRefs.any { it.id == ARTIST_YAN_HE }
            },
            introduction = "当前展示的是演示歌手介绍。正式版本将在接入可验证的歌手资料后展示完整简介；在此之前，这段演示文本仅用于呈现歌手介绍区域的阅读层级、折叠与展开效果，不代表真实人物经历、履历或官方资料。",
            artworkIdentity = "artist-yan-he",
            introductionDisclosure = "演示内容",
        ),
        ArtistDetail(
            id = ARTIST_LUO_TIAN_YI,
            name = "洛天依",
            followerLabel = null,
            descriptor = "虚拟歌手",
            songs = listOf(song("luotianyi-demo-001", "演示曲目", "洛天依", "演示专辑", 242_000L)),
            albums = emptyList(),
            videos = FakeRecentPlaybackData.videoEntries.filter { video ->
                video.artistRefs.any { it.id == ARTIST_LUO_TIAN_YI }
            },
            introduction = "当前展示的是演示歌手介绍。正式版本将在接入可验证的歌手资料后展示完整简介；在此之前，这段演示文本仅用于呈现歌手介绍区域的阅读层级、折叠与展开效果，不代表真实人物经历、履历或官方资料。",
            artworkIdentity = "artist-luo-tianyi",
            introductionDisclosure = "演示内容",
        ),
    ).associateBy(ArtistDetail::id)

    private val albumDetails = listOf(
        AlbumDetail(
            id = ALBUM_TIDES,
            title = "潮汐之间",
            artist = "云栖乐队",
            year = "2024",
            genre = "流行 · 另类流行",
            songs = listOf(
                song("tides-001", "潮汐之间", "云栖乐队", "潮汐之间", 272_000L, video = true),
                song("tides-002", "海面与风", "云栖乐队", "潮汐之间", 258_000L, video = true),
                song("tides-003", "远航信号", "云栖乐队", "潮汐之间", 307_000L, video = true),
                song("tides-004", "月色沉入海底", "云栖乐队", "潮汐之间", 285_000L, video = true),
                song("tides-005", "回声岛屿", "云栖乐队", "潮汐之间", 236_000L),
                song("tides-006", "透明的夜", "云栖乐队", "潮汐之间", 261_000L, video = true),
                song("tides-007", "最后一盏航灯", "云栖乐队", "潮汐之间", 312_000L),
                song("tides-008", "潮汐之间（伴奏）", "云栖乐队", "潮汐之间", 272_000L),
            ),
        ),
        AlbumDetail(
            id = "album-mist-whisper",
            title = "雾光低语",
            artist = "林岚",
            year = "2025",
            genre = "流行 · 氛围",
            songs = artistDetails.getValue(ARTIST_LIN_LAN).songs.take(4),
            artistRef = ArtistRef(ARTIST_LIN_LAN, "林岚"),
        ),
        AlbumDetail(
            id = "album-time-echo",
            title = "时差与回声",
            artist = "林岚",
            year = "2024",
            genre = "独立流行",
            songs = artistDetails.getValue(ARTIST_LIN_LAN).songs.drop(2).take(3),
            artistRef = ArtistRef(ARTIST_LIN_LAN, "林岚"),
        ),
        AlbumDetail(
            id = "album-city-light",
            title = "城市微光",
            artist = "林岚",
            year = "2023",
            genre = "流行",
            songs = artistDetails.getValue(ARTIST_LIN_LAN).songs.drop(1).take(4),
            artistRef = ArtistRef(ARTIST_LIN_LAN, "林岚"),
        ),
    ).associateBy(AlbumDetail::id)

    private val songVideos: Map<String, VideoDetail> = buildMap {
        put("linlan-003", nightTravel)
        put(FakeFavoritesData.songs.first().id, FakeFavoritesData.videos.first())
        put(FakeRecentPlaybackData.songEntries.first().song.id, FakeRecentPlaybackData.videoEntries.first())
        albumDetails.getValue(ALBUM_TIDES).songs.filter(Song::hasFakeVideo).forEach { song ->
            put(
                song.id,
                VideoDetail(
                    "video-${song.id}",
                    song.title,
                    song.artist,
                    song.album ?: "单曲",
                    song.durationMs ?: 0L,
                    "mv-${song.id}",
                    availableQualities = if (song.id.endsWith("003")) {
                        listOf(VideoQuality.P1080)
                    } else {
                        listOf(VideoQuality.P720, VideoQuality.P1080)
                    },
                ),
            )
        }
    }

    private val jayTracks = listOf(
        FakeLocalDownloadData.localTracks.filterIsInstance<LocalExternalTrack>().first { it.id == "local-external-001" },
        localTrack("local-jay-002", "反方向的钟", "周杰伦", "Jay", 258_000L, LocalArtworkStyle.BlueHour, jayArtistRef),
        localTrack("local-jay-003", "七里香", "周杰伦", "七里香", 298_000L, LocalArtworkStyle.Coast, jayArtistRef),
        localTrack("local-jay-004", "稻香", "周杰伦", "魔杰座", 223_000L, LocalArtworkStyle.Autumn),
        localTrack("local-jay-005", "夜曲", "周杰伦", "十一月的萧邦", 226_000L, LocalArtworkStyle.Concert, jayArtistRef),
        localTrack("local-jay-006", "晴天", "周杰伦", "叶惠美", 269_000L, LocalArtworkStyle.Coast),
        localTrack("local-jay-007", "青花瓷", "周杰伦", "我很忙", 239_000L, LocalArtworkStyle.BlueHour, jayArtistRef),
    )

    private val novemberTracks = listOf(
        localTrack("local-november-001", "夜曲", "周杰伦", "十一月的萧邦", 226_000L, LocalArtworkStyle.Concert, jayArtistRef),
        localTrack("local-november-002", "蓝色风暴", "周杰伦", "十一月的萧邦", 259_000L, LocalArtworkStyle.BlueHour, jayArtistRef),
        localTrack("local-november-003", "发如雪", "周杰伦", "十一月的萧邦", 287_000L, LocalArtworkStyle.Coast, jayArtistRef),
        localTrack("local-november-004", "黑色毛衣", "周杰伦", "十一月的萧邦", 251_000L, LocalArtworkStyle.Missing, jayArtistRef),
        jayTracks.first(),
        localTrack("local-november-006", "麦芽糖", "周杰伦", "十一月的萧邦", 243_000L, LocalArtworkStyle.Autumn, jayArtistRef),
    )

    private val localTrackVideosBySongId: Map<String, VideoDetail> = (jayTracks + novemberTracks)
        .distinctBy(LocalExternalTrack::id)
        .filter { it.kugouSongMapping != null }
        .associate { track ->
            val song = requireNotNull(track.kugouSongMapping)
            song.id to VideoDetail(
                id = "video-${song.id}",
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                artworkIdentity = "local-mv-${track.id}",
                availableQualities = listOf(VideoQuality.P720, VideoQuality.P1080, VideoQuality.P2K),
                artistRefs = listOfNotNull(song.artistRef),
            )
        }

    private val downloadedTrackVideosBySongId: Map<String, VideoDetail> =
        FakeLocalDownloadData.downloadedTracks
            .filter { it.song.artistRef != null }
            .associate { track ->
                val song = track.song
                song.id to VideoDetail(
                    id = "video-${song.id}",
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs,
                    artworkIdentity = "download-mv-${track.id}",
                    availableQualities = listOf(VideoQuality.P720, VideoQuality.P1080),
                    artistRefs = listOfNotNull(song.artistRef),
                )
            }

    private val canonicalSongVideos = songVideos + localTrackVideosBySongId + downloadedTrackVideosBySongId

    private val videoDetails = (
        listOf(nightTravel) +
            canonicalSongVideos.values +
            FakeLocalDownloadData.downloadedVideos +
            FakeFavoritesData.videos +
            FakeRecentPlaybackData.videoEntries
        )
        .distinctBy(VideoDetail::id)
        .associateBy(VideoDetail::id)

    private val localArtists = listOf(LocalArtistDetail(LOCAL_ARTIST_JAY, "周杰伦", jayTracks))
        .associateBy(LocalArtistDetail::id)
    private val localAlbums = listOf(LocalAlbumDetail(LOCAL_ALBUM_NOVEMBER_CHOPIN, "十一月的萧邦", "周杰伦", "2005", novemberTracks))
        .associateBy(LocalAlbumDetail::id)

    fun artist(id: String?): ArtistDetail? = artistDetails[id]
        ?: FakeFavoritesData.artists.firstOrNull { it.id == id }?.let(::favoriteArtistDetail)

    fun album(id: String?): AlbumDetail? = albumDetails[id]
        ?: FakeFavoritesData.albums.firstOrNull { it.id == id }?.let(::favoriteAlbumDetail)
        ?: FakeRecentPlaybackData.albumEntries.firstOrNull { it.id == id }?.let(::recentAlbumDetail)
        ?: id?.let(FakeSearchAlbumsData::findById)?.let(::searchAlbumDetail)

    fun video(id: String?): VideoDetail? = videoDetails[id]
    fun videoForSong(songId: String): VideoDetail? = canonicalSongVideos[songId]
    fun allVideos(): List<VideoDetail> = videoDetails.values.toList()

    fun localArtist(
        id: String?,
        tracks: List<LocalDownloadTrack> = derivedLocalTracks(
            FakeLocalDownloadData.localTracks,
            FakeLocalDownloadData.downloadedTracks,
        ),
    ): LocalArtistDetail? = localArtists[id]
        ?: groupLocalArtists(tracks)
            .firstOrNull { it.id == id }
            ?.let { collection ->
                LocalArtistDetail(
                    id = collection.id,
                    artist = collection.artist,
                    tracks = tracksForArtistCollection(
                        collection.id,
                        tracks,
                        LocalDownloadSection.Local,
                    ),
                )
            }

    fun localAlbum(
        id: String?,
        tracks: List<LocalDownloadTrack> = derivedLocalTracks(
            FakeLocalDownloadData.localTracks,
            FakeLocalDownloadData.downloadedTracks,
        ),
    ): LocalAlbumDetail? = localAlbums[id]
        ?: groupLocalAlbums(tracks)
            .firstOrNull { it.id == id }
            ?.let { collection ->
                LocalAlbumDetail(
                    id = collection.id,
                    title = collection.album,
                    artist = collection.artist,
                    year = "本地元数据",
                    tracks = tracksForAlbumCollection(
                        collection.id,
                        tracks,
                        LocalDownloadSection.Local,
                    ),
                )
            }

    fun downloadArtist(id: String?, tracks: List<DownloadedKugouTrack>): LocalArtistDetail? =
        groupDownloadedArtists(tracks)
            .firstOrNull { it.id == id }
            ?.let { collection ->
                LocalArtistDetail(
                    id = collection.id,
                    artist = collection.artist,
                    tracks = tracksForArtistCollection(
                        collection.id,
                        tracks,
                        LocalDownloadSection.Downloaded,
                    ),
                    section = LocalDownloadSection.Downloaded,
                )
            }

    fun downloadAlbum(id: String?, tracks: List<DownloadedKugouTrack>): LocalAlbumDetail? =
        groupDownloadedAlbums(tracks)
            .firstOrNull { it.id == id }
            ?.let { collection ->
                LocalAlbumDetail(
                    id = collection.id,
                    title = collection.album,
                    artist = collection.artist,
                    year = "已下载",
                    tracks = tracksForAlbumCollection(
                        collection.id,
                        tracks,
                        LocalDownloadSection.Downloaded,
                    ),
                    section = LocalDownloadSection.Downloaded,
                )
            }

    private fun favoriteArtistDetail(artist: FavoriteArtist): ArtistDetail {
        val matchingSongs = FakeFavoritesData.songs.filter { it.artist == artist.name }
            .ifEmpty { listOf(song("${artist.id}-song-1", "${artist.name}代表作", artist.name, "收藏歌手精选", 240_000L)) }
        return ArtistDetail(
            id = artist.id,
            name = artist.name,
            followerLabel = null,
            descriptor = "收藏歌手",
            songs = matchingSongs,
            albums = FakeFavoritesData.albums.filter { it.artist == artist.name }
                .map { ArtistAlbumSummary(it.id, it.title, "年份未知") },
            videos = FakeFavoritesData.videos.filter { it.artist == artist.name },
            introduction = "当前展示的是演示歌手介绍。正式版本将在接入可验证的歌手资料后展示完整简介；在此之前，这段演示文本仅用于呈现歌手介绍区域的阅读层级、折叠与展开效果，不代表真实人物经历、履历或官方资料。",
            artworkIdentity = artist.artworkIdentity,
            introductionDisclosure = "演示内容",
        )
    }

    private fun favoriteAlbumDetail(album: FavoriteAlbum): AlbumDetail = AlbumDetail(
        id = album.id,
        title = album.title,
        artist = album.artist,
        year = "年份未知",
        genre = "收藏专辑",
        songs = songsForAlbum(
            id = album.id,
            title = album.title,
            artist = album.artist,
            expectedCount = album.songCount ?: FakeFavoritesData.songs.count {
                it.album == album.title && it.artist == album.artist
            },
        ),
        artistRef = when (album.id) {
            "favorite-album-fantasy",
            "favorite-album-jay",
            "favorite-album-ye-hui-mei",
            "favorite-album-qi-li-xiang",
            -> ArtistRef("favorite-artist-jay-chou", "周杰伦")
            else -> null
        },
    )

    private fun recentAlbumDetail(album: RecentAlbumEntry): AlbumDetail = AlbumDetail(
        id = album.id,
        title = album.title,
        artist = album.artist,
        year = "最近播放",
        genre = "当前设备历史",
        songs = songsForAlbum(album.id, album.title, album.artist, album.songCount),
    )

    private fun searchAlbumDetail(album: SearchAlbumResult): AlbumDetail {
        val artist = requireNotNull(album.artist)
        val releaseLabel = requireNotNull(album.releaseLabel)
        val songCount = requireNotNull(album.songCount)
        return AlbumDetail(
            id = album.id,
            title = album.title,
            artist = artist,
            year = releaseLabel,
            genre = "搜索专辑 · 演示内容",
            songs = songsForAlbum(album.id, album.title, artist, songCount),
        )
    }

    private fun songsForAlbum(
        id: String,
        title: String,
        artist: String,
        expectedCount: Int,
    ): List<Song> {
        val knownSongs = FakeFavoritesData.songs
            .filter { it.album == title && it.artist == artist }
            .take(expectedCount)
        val generatedSongs = ((knownSongs.size + 1)..expectedCount).map { number ->
            song(
                "$id-song-$number",
                "$title · 曲目$number",
                artist,
                title,
                210_000L + number * 15_000L,
            )
        }
        return knownSongs + generatedSongs
    }

    private fun song(
        id: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        quality: AudioQuality = AudioQuality.Standard,
        video: Boolean = false,
    ) = Song(id, if (video) "fake-video-$id" else "fake-$id", title, artist, album, null, durationMs, quality, PlaybackAccess.Free)

    private fun localTrack(
        id: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        artworkStyle: LocalArtworkStyle,
        artistRef: ArtistRef? = null,
    ) = LocalExternalTrack(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        quality = AudioQuality.SuperQuality,
        artworkStyle = artworkStyle,
        format = "FLAC",
        fileSizeLabel = "28.4 MB",
        addedTimeLabel = "本地音乐库",
        localLocation = "Music/Concept Pad/$title.flac",
        kugouSongMapping = artistRef?.let {
            song("mapped-$id", title, artist, album, durationMs).copy(artistRef = it)
        },
    )
}

fun Song.hasFakeVideo(): Boolean = hash?.startsWith("fake-video-") == true
