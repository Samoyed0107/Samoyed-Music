package com.wenking.samoyedmusic.core.navigation

sealed interface AppDestination {
    val route: String
    val label: String
    val isTopLevel: Boolean

    data object Discover : AppDestination {
        override val route = "discover"
        override val label = "发现"
        override val isTopLevel = true
    }

    data object Library : AppDestination {
        override val route = "my"
        override val label = "我的"
        override val isTopLevel = true
    }

    data object FullPlayer : AppDestination {
        override val route = "player/full"
        override val label = "完整播放器"
        override val isTopLevel = false
    }

    data object ImmersiveLyrics : AppDestination {
        override val route = "player/lyrics"
        override val label = "沉浸歌词播放器"
        override val isTopLevel = false
    }

    data object Search : AppDestination {
        override val route = "search"
        override val label = "搜索"
        override val isTopLevel = false
    }

    data object DiscoverMore : AppDestination {
        override val route = "discover/more"
        override val label = "更多推荐"
        override val isTopLevel = false
    }

    data object DailyRecommendation : AppDestination {
        override val route = "discover/daily"
        override val label = "每日推荐"
        override val isTopLevel = false
    }

    data object DiscoverRanking : AppDestination {
        override val route = "discover/ranking"
        override val label = "排行榜"
        override val isTopLevel = false
    }

    data object DiscoverPlaylistRecommendations : AppDestination {
        override val route = "discover/recommend/playlists"
        override val label = "歌单推荐"
        override val isTopLevel = false
    }

    data object DiscoverAlbumRecommendations : AppDestination {
        override val route = "discover/recommend/albums"
        override val label = "专辑推荐"
        override val isTopLevel = false
    }

    data object DiscoverNewSongRecommendations : AppDestination {
        override val route = "discover/recommend/new-songs"
        override val label = "新歌推荐"
        override val isTopLevel = false
    }

    data object Recognition : AppDestination {
        override val route = "discover/recognition"
        override val label = "听歌识曲"
        override val isTopLevel = false
    }

    data object Favorites : AppDestination {
        override val route = "my/favorites"
        override val label = "收藏"
        override val isTopLevel = false
    }

    data object RecentPlayback : AppDestination {
        override val route = "my/recent"
        override val label = "最近播放"
        override val isTopLevel = false
    }

    data object LocalDownload : AppDestination {
        override val route = "my/local"
        override val label = "本地 / 下载"
        override val isTopLevel = false
    }

    data object PrivateMusicCloud : AppDestination {
        override val route = "my/cloud"
        override val label = "私人音乐云盘"
        override val isTopLevel = false
    }

    data object PrivateMusicCloudSearch : AppDestination {
        override val route = "my/cloud/search"
        override val label = "云盘搜索"
        override val isTopLevel = false
    }

    data object PrivateMusicCloudUpload : AppDestination {
        override val route = "my/cloud/upload"
        override val label = "选择歌曲上传"
        override val isTopLevel = false
    }

    data object PrivateMusicCloudUploads : AppDestination {
        override val route = "my/cloud/uploads"
        override val label = "上传管理"
        override val isTopLevel = false
    }

    data object ListeningRank : AppDestination {
        override val route = "my/listening-rank"
        override val label = "听歌排行"
        override val isTopLevel = false
    }

    data object Profile : AppDestination {
        override val route = "profile"
        override val label = "个人主页"
        override val isTopLevel = false
    }

    data object Login : AppDestination {
        override val route = "login"
        override val label = "登录"
        override val isTopLevel = false
    }

    data object Settings : AppDestination {
        override val route = "settings"
        override val label = "设置"
        override val isTopLevel = false
    }

    data object SettingsAccount : AppDestination {
        override val route = "settings/account"
        override val label = "账号和绑定设置"
        override val isTopLevel = false
    }

    data object MessageCenter : AppDestination {
        override val route = "settings/messages"
        override val label = "消息中心"
        override val isTopLevel = false
    }

    data object MessageDetail : AppDestination {
        const val messageIdArgument = "messageId"
        const val routePrefix = "settings/messages/"
        override val route = "$routePrefix{$messageIdArgument}"
        override val label = "消息详情"
        override val isTopLevel = false
        fun routeFor(messageId: String) = canonicalRoute(routePrefix, messageId, "Message")
        fun messageIdFromRoute(route: String?) = canonicalId(route, routePrefix, messageIdArgument)
    }

    data object SettingsDocument : AppDestination {
        const val documentIdArgument = "documentId"
        const val routePrefix = "settings/document/"
        override val route = "$routePrefix{$documentIdArgument}"
        override val label = "设置说明"
        override val isTopLevel = false
        fun routeFor(documentId: String) = canonicalRoute(routePrefix, documentId, "Settings document")
        fun documentIdFromRoute(route: String?) = canonicalId(route, routePrefix, documentIdArgument)
    }

    data object PlaylistDetail : AppDestination {
        const val playlistIdArgument = "playlistId"
        const val routePrefix = "playlist/"

        override val route = "$routePrefix{$playlistIdArgument}"
        override val label = "歌单详情"
        override val isTopLevel = false

        fun routeFor(playlistId: String): String {
            require(playlistId.isNotBlank() && '/' !in playlistId) {
                "Playlist ID must be a non-blank route segment"
            }
            return "$routePrefix$playlistId"
        }

        fun playlistIdFromRoute(route: String?): String? {
            if (route == null || !route.startsWith(routePrefix)) return null
            return route.removePrefix(routePrefix)
                .takeIf { it.isNotBlank() && '/' !in it && it != "{$playlistIdArgument}" }
        }
    }

    data object ArtistDetail : AppDestination {
        const val artistIdArgument = "artistId"
        const val routePrefix = "artist/"
        override val route = "$routePrefix{$artistIdArgument}"
        override val label = "歌手详情"
        override val isTopLevel = false
        fun routeFor(artistId: String) = canonicalRoute(routePrefix, artistId, "Artist")
        fun artistIdFromRoute(route: String?) = canonicalId(route, routePrefix, artistIdArgument)
    }

    data object AlbumDetail : AppDestination {
        const val albumIdArgument = "albumId"
        const val routePrefix = "album/"
        override val route = "$routePrefix{$albumIdArgument}"
        override val label = "专辑详情"
        override val isTopLevel = false
        fun routeFor(albumId: String) = canonicalRoute(routePrefix, albumId, "Album")
        fun albumIdFromRoute(route: String?) = canonicalId(route, routePrefix, albumIdArgument)
    }

    data object VideoPlayback : AppDestination {
        const val videoIdArgument = "videoId"
        const val routePrefix = "video/"
        override val route = "$routePrefix{$videoIdArgument}"
        override val label = "单视频播放"
        override val isTopLevel = false
        fun routeFor(videoId: String) = canonicalRoute(routePrefix, videoId, "Video")
        fun videoIdFromRoute(route: String?) = canonicalId(route, routePrefix, videoIdArgument)
    }

    data object FullscreenVideoPlayback : AppDestination {
        const val videoIdArgument = "videoId"
        const val routeSuffix = "/fullscreen"
        override val route = "video/{$videoIdArgument}$routeSuffix"
        override val label = "全屏视频播放"
        override val isTopLevel = false
        fun routeFor(videoId: String) = canonicalRoute("video/", videoId, "Video") + routeSuffix
        fun videoIdFromRoute(route: String?): String? {
            if (route == null || !route.endsWith(routeSuffix)) return null
            return canonicalId(route.removeSuffix(routeSuffix), "video/", videoIdArgument)
        }
    }

    data object RemoteVideoGraph : AppDestination {
        const val videoRefArgument = "videoRef"
        const val relationSongRefArgument = "relationSongRef"
        const val playbackModeArgument = "playbackMode"
        const val litePlaybackMode = "lite"
        const val routePrefix = "video/remote/"
        override val route =
            "$routePrefix{$videoRefArgument}?$relationSongRefArgument={$relationSongRefArgument}" +
                "&$playbackModeArgument={$playbackModeArgument}"
        override val label = "远程视频播放"
        override val isTopLevel = false

        fun routeFor(videoRef: String, relationSongRef: String? = null): String {
            requireCanonicalRemoteRef(videoRef, com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Video)
            relationSongRef?.let {
                requireCanonicalRemoteRef(it, com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Song)
            }
            return buildString {
                append(routePrefix)
                append(videoRef)
                relationSongRef?.let {
                    append('?')
                    append(relationSongRefArgument)
                    append('=')
                    append(it)
                }
            }
        }

        fun liteRouteFor(videoRef: String, relationSongRef: String? = null): String {
            requireCanonicalRemoteRef(videoRef, com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Video)
            relationSongRef?.let {
                requireCanonicalRemoteRef(it, com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Song)
            }
            return buildString {
                append(routePrefix)
                append(videoRef)
                append('?')
                relationSongRef?.let {
                    append(relationSongRefArgument)
                    append('=')
                    append(it)
                    append('&')
                }
                append(playbackModeArgument)
                append('=')
                append(litePlaybackMode)
            }
        }
    }

    data object RemoteVideoPlayback : AppDestination {
        override val route = "video/remote/presentation/single"
        override val label = "远程单视频播放"
        override val isTopLevel = false
    }

    data object RemoteFullscreenVideoPlayback : AppDestination {
        override val route = "video/remote/presentation/fullscreen"
        override val label = "远程全屏视频播放"
        override val isTopLevel = false
    }

    data object DownloadedVideoGraph : AppDestination {
        const val operationIdArgument = "operationId"
        const val routePrefix = "video/downloaded/"
        override val route = "$routePrefix{$operationIdArgument}"
        override val label = "已下载视频播放"
        override val isTopLevel = false

        fun routeFor(operationId: String): String {
            require(operationId.matches(VIDEO_DOWNLOAD_OPERATION_ROUTE_SEGMENT)) {
                "Downloaded Video route requires one valid Video Download operation identity."
            }
            return "$routePrefix$operationId"
        }

        fun operationIdFromRoute(route: String?): String? {
            if (route == null || !route.startsWith(routePrefix)) return null
            return route.removePrefix(routePrefix)
                .takeIf { it.matches(VIDEO_DOWNLOAD_OPERATION_ROUTE_SEGMENT) && it != "{$operationIdArgument}" }
        }
    }

    data object DownloadedVideoPlayback : AppDestination {
        override val route = "video/downloaded/presentation/single"
        override val label = "已下载单视频播放"
        override val isTopLevel = false
    }

    data object DownloadedFullscreenVideoPlayback : AppDestination {
        override val route = "video/downloaded/presentation/fullscreen"
        override val label = "已下载全屏视频播放"
        override val isTopLevel = false
    }

    data object LocalArtistSongs : AppDestination {
        const val artistIdArgument = "artistId"
        const val routePrefix = "local/artist/"
        override val route = "$routePrefix{$artistIdArgument}"
        override val label = "本地歌手歌曲"
        override val isTopLevel = false
        fun routeFor(artistId: String) = canonicalRoute(routePrefix, artistId, "Local artist")
        fun artistIdFromRoute(route: String?) = canonicalId(route, routePrefix, artistIdArgument)
    }

    data object LocalAlbumSongs : AppDestination {
        const val albumIdArgument = "albumId"
        const val routePrefix = "local/album/"
        override val route = "$routePrefix{$albumIdArgument}"
        override val label = "本地专辑歌曲"
        override val isTopLevel = false
        fun routeFor(albumId: String) = canonicalRoute(routePrefix, albumId, "Local album")
        fun albumIdFromRoute(route: String?) = canonicalId(route, routePrefix, albumIdArgument)
    }

    data object DownloadArtistSongs : AppDestination {
        const val artistIdArgument = "artistId"
        const val routePrefix = "download/artist/"
        override val route = "$routePrefix{$artistIdArgument}"
        override val label = "下载歌手歌曲"
        override val isTopLevel = false
        fun routeFor(artistId: String) = canonicalRoute(routePrefix, artistId, "Download artist")
        fun artistIdFromRoute(route: String?) = canonicalId(route, routePrefix, artistIdArgument)
    }

    data object DownloadAlbumSongs : AppDestination {
        const val albumIdArgument = "albumId"
        const val routePrefix = "download/album/"
        override val route = "$routePrefix{$albumIdArgument}"
        override val label = "下载专辑歌曲"
        override val isTopLevel = false
        fun routeFor(albumId: String) = canonicalRoute(routePrefix, albumId, "Download album")
        fun albumIdFromRoute(route: String?) = canonicalId(route, routePrefix, albumIdArgument)
    }

    companion object {
        val topLevelDestinations = listOf(Discover, Library)
        private val destinations = topLevelDestinations + listOf(
            FullPlayer,
            ImmersiveLyrics,
            Search,
            DiscoverMore,
            DailyRecommendation,
            DiscoverRanking,
            DiscoverPlaylistRecommendations,
            DiscoverAlbumRecommendations,
            DiscoverNewSongRecommendations,
            Recognition,
            Favorites,
            RecentPlayback,
            LocalDownload,
            PrivateMusicCloud,
            PrivateMusicCloudSearch,
            PrivateMusicCloudUpload,
            PrivateMusicCloudUploads,
            ListeningRank,
            Profile,
            Login,
            Settings,
            SettingsAccount,
            MessageCenter,
            MessageDetail,
            SettingsDocument,
            PlaylistDetail,
            ArtistDetail,
            AlbumDetail,
            VideoPlayback,
            FullscreenVideoPlayback,
            RemoteVideoPlayback,
            RemoteFullscreenVideoPlayback,
            DownloadedVideoPlayback,
            DownloadedFullscreenVideoPlayback,
            LocalArtistSongs,
            LocalAlbumSongs,
            DownloadArtistSongs,
            DownloadAlbumSongs,
        )

        fun fromRoute(route: String?): AppDestination? {
            if (route == null) return null
            return destinations.firstOrNull { destination ->
                destination.route == route || when (destination) {
                    PlaylistDetail -> PlaylistDetail.playlistIdFromRoute(route) != null
                    MessageDetail -> MessageDetail.messageIdFromRoute(route) != null
                    SettingsDocument -> SettingsDocument.documentIdFromRoute(route) != null
                    ArtistDetail -> ArtistDetail.artistIdFromRoute(route) != null
                    AlbumDetail -> AlbumDetail.albumIdFromRoute(route) != null
                    VideoPlayback -> VideoPlayback.videoIdFromRoute(route) != null
                    FullscreenVideoPlayback -> FullscreenVideoPlayback.videoIdFromRoute(route) != null
                    LocalArtistSongs -> LocalArtistSongs.artistIdFromRoute(route) != null
                    LocalAlbumSongs -> LocalAlbumSongs.albumIdFromRoute(route) != null
                    DownloadArtistSongs -> DownloadArtistSongs.artistIdFromRoute(route) != null
                    DownloadAlbumSongs -> DownloadAlbumSongs.albumIdFromRoute(route) != null
                    else -> false
                }
            }
        }
    }
}

private fun canonicalRoute(prefix: String, id: String, entity: String): String {
    require(id.matches(ROUTE_SAFE_SEGMENT)) { "$entity ID must be one route-safe ASCII segment" }
    return "$prefix$id"
}

private fun canonicalId(route: String?, prefix: String, argument: String): String? {
    if (route == null || !route.startsWith(prefix)) return null
    return route.removePrefix(prefix).takeIf { it.matches(ROUTE_SAFE_SEGMENT) && it != "{$argument}" }
}

private val ROUTE_SAFE_SEGMENT = Regex("[A-Za-z0-9._~-]+")
private val VIDEO_DOWNLOAD_OPERATION_ROUTE_SEGMENT = Regex("[A-Za-z0-9._-]{16,128}")

private fun requireCanonicalRemoteRef(
    canonicalId: String,
    kind: com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind,
) {
    val parsed = requireNotNull(com.wenking.samoyedmusic.core.model.RemoteCatalogRef.parseCanonicalId(canonicalId)) {
        "Remote catalog route identity must be canonical."
    }
    require(parsed.provider == com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou && parsed.entityKind == kind) {
        "Remote catalog route identity has the wrong provider or entity kind."
    }
}
