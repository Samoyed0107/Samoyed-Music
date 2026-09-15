package com.wenking.samoyedmusic.feature.songaction

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry

enum class SongActionId {
    PlayNext,
    Favorite,
    AddToPlaylist,
    Download,
    DownloadToLocal,
    DeleteDownload,
    Share,
    SongInfo,
    Quality,
    RemoveFromPlaylist,
    RemoveRecent,
    RemoveLocal,
}

data class SongAction(
    val id: SongActionId,
    val label: String,
    val destructive: Boolean = false,
    val group: SongActionGroup,
    val enabled: Boolean = true,
    val supportingText: String? = null,
)

enum class SongActionGroup {
    Playback,
    PersonalLibrary,
    ExternalInformation,
    ContextRemoval,
}

enum class SongCollectionAccess {
    OwnedWritable,
    ReadOnly,
}

sealed interface SongActionContext {
    data object RemoteCatalog : SongActionContext
    data object Search : SongActionContext
    data object Favorites : SongActionContext
    data object Recent : SongActionContext
    data class Playlist(
        val playlistId: String,
        val access: SongCollectionAccess,
    ) : SongActionContext
    data object RemoteAlbum : SongActionContext
    data object LocalLibrary : SongActionContext
    data object DownloadCollection : SongActionContext
    data object LocalArtist : SongActionContext
    data object LocalAlbum : SongActionContext
    data object CloudLibrary : SongActionContext
}

sealed interface SongDownloadState {
    data object Unsupported : SongDownloadState
    data object Available : SongDownloadState
    data class CompletedManaged(
        val onDeleteConfirmed: () -> Unit,
    ) : SongDownloadState
}

data class SongActionCapabilities(
    val canPlayNext: Boolean = true,
    val favoriteSong: Song? = null,
    val playlistSong: Song? = null,
    val canAddToPlaylist: Boolean = false,
    val canDownload: Boolean = false,
    val cloudDownloadToLocalUnavailableReason: String? = null,
    val downloadState: SongDownloadState = SongDownloadState.Unsupported,
    val canShare: Boolean = true,
    val canShowInformation: Boolean = true,
)

enum class SongSourceRemovalKind {
    OwnedPlaylist,
    Recent,
    LocalLibrary,
}

data class SongSourceRemoval(
    val kind: SongSourceRemovalKind,
    val onConfirmed: () -> Unit,
    val canRequestConfirmation: () -> Boolean = { true },
)

data class SongOverflowAnchor(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    fun popupPosition(
        windowWidth: Int,
        windowHeight: Int,
        popupWidth: Int,
        popupHeight: Int,
        margin: Int,
    ): Pair<Int, Int> {
        val safeWidth = windowWidth.coerceAtLeast(0)
        val safeHeight = windowHeight.coerceAtLeast(0)
        val maxX = (safeWidth - popupWidth - margin).coerceAtLeast(margin)
        val x = (right - popupWidth).coerceIn(margin, maxX)
        val below = bottom
        val above = top - popupHeight
        val maxY = (safeHeight - popupHeight - margin).coerceAtLeast(margin)
        val y = when {
            below + popupHeight <= safeHeight - margin -> below
            above >= margin -> above
            else -> below.coerceIn(margin, maxY)
        }
        return x to y
    }
}

enum class SongInformationFieldId {
    Title,
    Artist,
    Album,
    Release,
    Duration,
    Quality,
    Format,
    FileSize,
    AddedOrDownloaded,
    LocalPath,
}

data class SongInformationField(
    val id: SongInformationFieldId,
    val label: String,
    val value: String,
)

enum class SongMediaOrigin {
    Remote,
    LocalFile,
    ManagedDownload,
}

data class SongInformation(
    val origin: SongMediaOrigin,
    val fields: List<SongInformationField>,
) {
    init {
        require(origin != SongMediaOrigin.Remote || fields.none { it.id == SongInformationFieldId.LocalPath }) {
            "Remote song information must not contain a local path"
        }
    }
}

data class SongActionRequest(
    val song: Song,
    val context: SongActionContext,
    val capabilities: SongActionCapabilities,
    val information: SongInformation,
    val anchor: SongOverflowAnchor? = null,
    val sourceRemoval: SongSourceRemoval? = null,
    val playbackEntry: PlaybackQueueEntry? = null,
)

fun songActionsFor(
    request: SongActionRequest,
    isFavorite: Boolean,
): List<SongAction> = buildList {
    if (request.capabilities.canPlayNext) {
        add(SongAction(SongActionId.PlayNext, "下一首播放", group = SongActionGroup.Playback))
    }
    if (request.capabilities.favoriteSong != null) {
        add(
            SongAction(
                SongActionId.Favorite,
                if (isFavorite) "已收藏" else "收藏",
                group = SongActionGroup.PersonalLibrary,
            ),
        )
    }
    if (request.capabilities.canAddToPlaylist && request.capabilities.playlistSong != null) {
        add(SongAction(SongActionId.AddToPlaylist, "添加到歌单", group = SongActionGroup.PersonalLibrary))
    }
    when (request.capabilities.downloadState) {
        SongDownloadState.Available -> add(
            SongAction(SongActionId.Download, "下载", group = SongActionGroup.PersonalLibrary),
        )
        is SongDownloadState.CompletedManaged -> Unit
        SongDownloadState.Unsupported -> Unit
    }
    request.capabilities.cloudDownloadToLocalUnavailableReason?.let { reason ->
        add(
            SongAction(
                id = SongActionId.DownloadToLocal,
                label = "下载到本地",
                group = SongActionGroup.PersonalLibrary,
                enabled = false,
                supportingText = reason,
            ),
        )
    }
    if (request.capabilities.canShare) {
        add(SongAction(SongActionId.Share, "分享", group = SongActionGroup.ExternalInformation))
    }
    if (request.capabilities.canShowInformation) {
        add(SongAction(SongActionId.SongInfo, "歌曲信息", group = SongActionGroup.ExternalInformation))
    }
    sourceRemovalAction(request)?.let(::add)
    if (request.capabilities.downloadState is SongDownloadState.CompletedManaged) {
        add(
            SongAction(
                SongActionId.DeleteDownload,
                "删除下载",
                destructive = true,
                group = SongActionGroup.ContextRemoval,
            ),
        )
    }
}

fun playerMoreActionsFor(request: SongActionRequest): List<SongAction> = buildList {
    when (request.capabilities.downloadState) {
        SongDownloadState.Available -> add(
            SongAction(SongActionId.Download, "下载", group = SongActionGroup.PersonalLibrary),
        )
        is SongDownloadState.CompletedManaged -> add(
            SongAction(
                SongActionId.DeleteDownload,
                "删除下载",
                destructive = true,
                group = SongActionGroup.PersonalLibrary,
            ),
        )
        SongDownloadState.Unsupported -> Unit
    }
    request.capabilities.cloudDownloadToLocalUnavailableReason?.let { reason ->
        add(
            SongAction(
                id = SongActionId.DownloadToLocal,
                label = "下载到本地",
                group = SongActionGroup.PersonalLibrary,
                enabled = false,
                supportingText = reason,
            ),
        )
    }
    if (request.capabilities.canAddToPlaylist && request.capabilities.playlistSong != null) {
        add(SongAction(SongActionId.AddToPlaylist, "添加到歌单", group = SongActionGroup.PersonalLibrary))
    }
    if (request.capabilities.canShare) {
        add(SongAction(SongActionId.Share, "分享", group = SongActionGroup.ExternalInformation))
    }
    if (request.capabilities.canShowInformation) {
        add(SongAction(SongActionId.SongInfo, "歌曲信息", group = SongActionGroup.ExternalInformation))
    }
    add(SongAction(SongActionId.Quality, "音质", group = SongActionGroup.ExternalInformation))
    sourceRemovalAction(request)?.let(::add)
}

private fun sourceRemovalAction(request: SongActionRequest): SongAction? {
    val removal = request.sourceRemoval ?: return null
    return when {
        request.context is SongActionContext.Playlist &&
            request.context.access == SongCollectionAccess.OwnedWritable &&
            removal.kind == SongSourceRemovalKind.OwnedPlaylist -> {
            SongAction(
                SongActionId.RemoveFromPlaylist,
                "从此歌单移除",
                destructive = true,
                group = SongActionGroup.ContextRemoval,
            )
        }

        request.context == SongActionContext.Recent && removal.kind == SongSourceRemovalKind.Recent -> {
            SongAction(
                SongActionId.RemoveRecent,
                "从最近播放移除",
                destructive = true,
                group = SongActionGroup.ContextRemoval,
            )
        }

        request.context in setOf(
            SongActionContext.LocalLibrary,
            SongActionContext.LocalArtist,
            SongActionContext.LocalAlbum,
        ) && removal.kind == SongSourceRemovalKind.LocalLibrary -> {
            SongAction(
                SongActionId.RemoveLocal,
                "从本地音乐移除",
                destructive = true,
                group = SongActionGroup.ContextRemoval,
            )
        }

        else -> null
    }
}

fun remoteSongActionRequest(
    song: Song,
    context: SongActionContext,
    anchor: SongOverflowAnchor? = null,
    sourceRemoval: SongSourceRemoval? = null,
    canDownload: Boolean = false,
): SongActionRequest = SongActionRequest(
    song = song,
    context = context,
    capabilities = SongActionCapabilities(
        favoriteSong = song,
        playlistSong = song,
        canAddToPlaylist = true,
        canDownload = canDownload && song.playbackAccess !is PlaybackAccess.Unresolved,
    ),
    information = remoteSongInformation(song),
    anchor = anchor,
    sourceRemoval = sourceRemoval,
)

fun remoteSongInformation(song: Song): SongInformation = SongInformation(
    origin = SongMediaOrigin.Remote,
    fields = buildList {
        add(SongInformationField(SongInformationFieldId.Title, "歌曲", song.title))
        add(SongInformationField(SongInformationFieldId.Artist, "歌手", song.artist))
        song.album?.takeIf(String::isNotBlank)?.let {
            add(SongInformationField(SongInformationFieldId.Album, "专辑", it))
        }
        song.durationMs?.let {
            add(SongInformationField(SongInformationFieldId.Duration, "时长", formatSongDuration(it)))
        }
        add(SongInformationField(SongInformationFieldId.Quality, "音质", song.quality.informationLabel()))
    },
)

fun localSongInformation(
    song: Song,
    origin: SongMediaOrigin,
    album: String?,
    format: String?,
    fileSize: String?,
    addedOrDownloaded: String?,
    localPath: String?,
): SongInformation {
    require(origin != SongMediaOrigin.Remote)
    return SongInformation(
        origin = origin,
        fields = buildList {
            add(SongInformationField(SongInformationFieldId.Title, "歌曲", song.title))
            add(SongInformationField(SongInformationFieldId.Artist, "歌手", song.artist))
            album?.takeIf(String::isNotBlank)?.let {
                add(SongInformationField(SongInformationFieldId.Album, "专辑", it))
            }
            song.durationMs?.let {
                add(SongInformationField(SongInformationFieldId.Duration, "时长", formatSongDuration(it)))
            }
            add(SongInformationField(SongInformationFieldId.Quality, "音质", song.quality.informationLabel()))
            format?.takeIf(String::isNotBlank)?.let {
                add(SongInformationField(SongInformationFieldId.Format, "格式", it))
            }
            fileSize?.takeIf(String::isNotBlank)?.let {
                add(SongInformationField(SongInformationFieldId.FileSize, "文件大小", it))
            }
            addedOrDownloaded?.takeIf(String::isNotBlank)?.let {
                add(SongInformationField(SongInformationFieldId.AddedOrDownloaded, "添加/下载信息", it))
            }
            localPath?.takeIf(String::isNotBlank)?.let {
                add(SongInformationField(SongInformationFieldId.LocalPath, "本地路径", it))
            }
        },
    )
}

fun formatSongDuration(durationMs: Long): String {
    val totalSeconds = durationMs.coerceAtLeast(0L) / 1_000L
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

private fun AudioQuality.informationLabel(): String = when (this) {
    AudioQuality.Standard -> "标准"
    AudioQuality.HighQuality -> "HQ"
    AudioQuality.SuperQuality -> "SQ"
    AudioQuality.HiRes -> "Hi-Res"
    AudioQuality.Unknown -> "未知"
}

data class SongActionHandlers(
    val onPlayNext: (SongActionRequest) -> Unit,
    val onToggleFavorite: (Song) -> Unit,
    val onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    val onDownload: (Song) -> Unit,
    val onShare: (Song) -> Unit,
    val onShowInformation: (SongInformation) -> Unit,
    val onConfirmationRequired: (SongAction, () -> Unit) -> Unit,
)

fun songActionConfirmationMessage(action: SongAction, songTitle: String): String = when (action.id) {
    SongActionId.Download -> "确认下载“$songTitle”吗？"
    SongActionId.DownloadToLocal -> "当前版本暂不支持下载到本地。"
    SongActionId.DeleteDownload -> "确定删除“$songTitle”的下载吗？"
    SongActionId.RemoveFromPlaylist -> "确定将“$songTitle”从此歌单移除吗？"
    SongActionId.RemoveRecent -> "确定将“$songTitle”从最近播放移除吗？"
    SongActionId.RemoveLocal -> "确定从本地音乐移除“$songTitle”吗？歌曲文件将保留在设备中。"
    else -> "确定执行“${action.label}”吗？"
}

fun songActionConfirmationLabel(action: SongAction): String = when (action.id) {
    SongActionId.RemoveLocal -> "移除"
    else -> action.label
}

fun dispatchSongAction(
    action: SongAction,
    request: SongActionRequest,
    handlers: SongActionHandlers,
) {
    when (action.id) {
        SongActionId.PlayNext -> handlers.onPlayNext(request)
        SongActionId.Favorite -> request.capabilities.favoriteSong?.let(handlers.onToggleFavorite)
        SongActionId.AddToPlaylist -> request.capabilities.playlistSong?.let { song ->
            handlers.onAddToPlaylist(PlaylistAddRequest.single(song))
        }
        SongActionId.Download -> handlers.onConfirmationRequired(action) {
            handlers.onDownload(request.song)
        }
        SongActionId.DownloadToLocal -> Unit
        SongActionId.Share -> handlers.onShare(request.song)
        SongActionId.SongInfo -> handlers.onShowInformation(request.information)
        SongActionId.Quality -> Unit
        SongActionId.DeleteDownload -> {
            val completed = request.capabilities.downloadState as? SongDownloadState.CompletedManaged
            if (completed != null) handlers.onConfirmationRequired(action, completed.onDeleteConfirmed)
        }
        SongActionId.RemoveFromPlaylist,
        SongActionId.RemoveRecent,
        -> request.sourceRemoval?.onConfirmed?.let { callback ->
            handlers.onConfirmationRequired(action, callback)
        }
        SongActionId.RemoveLocal -> request.sourceRemoval?.let { removal ->
            if (removal.canRequestConfirmation()) {
                handlers.onConfirmationRequired(action, removal.onConfirmed)
            }
        }
    }
}
