package com.wenking.samoyedmusic.feature.songaction

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry

enum class SongActionId {
    PlayNext,
    Favorite,
    AddToPlaylist,
    Download,
    PauseDownload,
    ResumeDownload,
    RetryDownload,
    DownloadToLocal,
    CloudDownloadOriginal,
    DeleteDownload,
    Share,
    SongInfo,
    Quality,
    RemoveFromPlaylist,
    RemoveRecent,
    RemoveLocal,
    RemoveFromCloud,
}

data class SongAction(
    val id: SongActionId,
    val label: String,
    val destructive: Boolean = false,
    val group: SongActionGroup,
    val enabled: Boolean = true,
    val supportingText: String? = null,
    // Canonical, account-scoped favorite state; never infer heart fill from label text.
    val favoriteMembership: AccountFavoriteMembership? = null,
)

/** Visual state only: pending mutation shows desired direction, never server acknowledgment. */
fun SongAction.favoriteHeartIsFilledOrNull(): Boolean? =
    if (id != SongActionId.Favorite) null else when (favoriteMembership) {
        AccountFavoriteMembership.Favorite,
        AccountFavoriteMembership.PendingFavorite -> true
        AccountFavoriteMembership.NotFavorite,
        AccountFavoriteMembership.PendingUnfavorite -> false
        AccountFavoriteMembership.Unknown, null -> null
    }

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
    data object Restoring : SongDownloadState
    data object Available : SongDownloadState
    data object Starting : SongDownloadState
    data class Transferring(
        val progressFraction: Double?,
        val onPause: () -> Unit,
    ) : SongDownloadState
    data class Paused(
        val progressFraction: Double?,
        val onResume: () -> Unit,
    ) : SongDownloadState
    data class Resuming(val progressFraction: Double?) : SongDownloadState
    data object Publishing : SongDownloadState
    data class FailedTransfer(
        val detail: String?,
        val onRetry: () -> Unit,
    ) : SongDownloadState
    data class FailedPublication(
        val detail: String?,
        val onRetry: () -> Unit,
    ) : SongDownloadState
    data object Deleting : SongDownloadState
    data class DeleteFailed(
        val detail: String?,
        val onDeleteConfirmed: () -> Unit,
    ) : SongDownloadState
    data class Unverified(
        val onDeleteConfirmed: () -> Unit,
    ) : SongDownloadState
    data class Missing(
        val onDeleteConfirmed: () -> Unit,
    ) : SongDownloadState
    data class CompletedManaged(
        val onDeleteConfirmed: () -> Unit,
    ) : SongDownloadState
}

data class SongActionCapabilities(
    val canPlayNext: Boolean = true,
    val favoriteSong: Song? = null,
    val favoriteUnavailableReason: String? = null,
    val playlistSong: Song? = null,
    val canAddToPlaylist: Boolean = false,
    val addToPlaylistUnavailableReason: String? = null,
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
    val managedDownloadId: String? = null,
    val selectedLocalLocation: String? = null,
    val playerMoreOccurrence: PlayerMoreOccurrenceAuthorization? = null,
    val cloudOriginalDownload: (() -> Unit)? = null,
    val cloudRemove: (() -> Unit)? = null,
)

data class PlayerMoreActionRequest(
    val song: Song?,
    val title: String,
    val context: SongActionContext,
    val capabilities: SongActionCapabilities,
    val information: SongInformation,
    val anchor: SongOverflowAnchor? = null,
    val sourceRemoval: SongSourceRemoval? = null,
    val playbackEntry: PlaybackQueueEntry? = null,
    val managedDownloadId: String? = null,
    val selectedLocalLocation: String? = null,
    val playerMoreOccurrence: PlayerMoreOccurrenceAuthorization? = null,
    val nativeRemoteQualitySwitchAvailable: Boolean = false,
    val providerNativeRequest: ProviderNativeSongActionRequest? = null,
)

/**
 * Shared action contract for qualified provider-native rows which intentionally do not fabricate
 * a canonical Song/MixSongID. PlaybackQueueEntry is the authoritative identity/provenance carrier.
 */
data class ProviderNativeSongActionRequest(
    val title: String,
    val context: SongActionContext,
    val capabilities: SongActionCapabilities,
    val information: SongInformation,
    val playbackEntry: PlaybackQueueEntry,
    val anchor: SongOverflowAnchor? = null,
    val playerMoreOccurrence: PlayerMoreOccurrenceAuthorization? = null,
)

fun SongActionRequest.toPlayerMoreActionRequest(): PlayerMoreActionRequest = PlayerMoreActionRequest(
    song = song,
    title = song.title,
    context = context,
    capabilities = capabilities,
    information = information,
    anchor = anchor,
    sourceRemoval = sourceRemoval,
    playbackEntry = playbackEntry,
    managedDownloadId = managedDownloadId,
    selectedLocalLocation = selectedLocalLocation,
    playerMoreOccurrence = playerMoreOccurrence,
)

fun PlayerMoreActionRequest.toSongActionRequestOrNull(): SongActionRequest? = song?.let { canonicalSong ->
    SongActionRequest(
        song = canonicalSong,
        context = context,
        capabilities = capabilities,
        information = information,
        anchor = anchor,
        sourceRemoval = sourceRemoval,
        playbackEntry = playbackEntry,
        managedDownloadId = managedDownloadId,
        selectedLocalLocation = selectedLocalLocation,
        playerMoreOccurrence = playerMoreOccurrence,
    )
}

fun songActionsFor(
    request: SongActionRequest,
    isFavorite: Boolean,
): List<SongAction> = songActionsFor(
    request,
    if (isFavorite) AccountFavoriteMembership.Favorite else AccountFavoriteMembership.NotFavorite,
)

fun songActionsFor(
    request: SongActionRequest,
    favoriteMembership: AccountFavoriteMembership,
    allowQualityUpgrade: Boolean = false,
): List<SongAction> = buildList {
    if (request.capabilities.canPlayNext) {
        add(SongAction(SongActionId.PlayNext, "下一首播放", group = SongActionGroup.Playback))
    }
    if (request.capabilities.favoriteSong != null) {
        add(
            SongAction(
                SongActionId.Favorite,
                when (favoriteMembership) {
                    AccountFavoriteMembership.Favorite -> "已收藏"
                    AccountFavoriteMembership.NotFavorite -> "收藏"
                    AccountFavoriteMembership.PendingFavorite -> "收藏中 · 待确认"
                    AccountFavoriteMembership.PendingUnfavorite -> "取消收藏中 · 待确认"
                    AccountFavoriteMembership.Unknown -> "收藏状态未知"
                },
                group = SongActionGroup.PersonalLibrary,
                enabled = favoriteMembership != AccountFavoriteMembership.Unknown &&
                    favoriteMembership != AccountFavoriteMembership.PendingFavorite &&
                    favoriteMembership != AccountFavoriteMembership.PendingUnfavorite &&
                    request.capabilities.favoriteUnavailableReason == null,
                supportingText = request.capabilities.favoriteUnavailableReason,
                favoriteMembership = favoriteMembership,
            ),
        )
    }
    if (request.capabilities.canAddToPlaylist && request.capabilities.playlistSong != null) {
        add(SongAction(SongActionId.AddToPlaylist, "添加到歌单", group = SongActionGroup.PersonalLibrary))
    } else if (request.capabilities.playlistSong != null && request.capabilities.addToPlaylistUnavailableReason != null) {
        add(
            SongAction(
                SongActionId.AddToPlaylist,
                "添加到歌单",
                group = SongActionGroup.PersonalLibrary,
                enabled = false,
                supportingText = request.capabilities.addToPlaylistUnavailableReason,
            ),
        )
    }
    when (request.capabilities.downloadState) {
        SongDownloadState.Available -> add(
            SongAction(SongActionId.Download, "下载", group = SongActionGroup.PersonalLibrary),
        )
        is SongDownloadState.Transferring -> add(
            SongAction(SongActionId.PauseDownload, "暂停下载", group = SongActionGroup.PersonalLibrary),
        )
        is SongDownloadState.Paused -> add(
            SongAction(SongActionId.ResumeDownload, "继续下载", group = SongActionGroup.PersonalLibrary),
        )
        is SongDownloadState.FailedTransfer,
        is SongDownloadState.FailedPublication,
        -> add(SongAction(SongActionId.RetryDownload, "重试下载", group = SongActionGroup.PersonalLibrary))
        is SongDownloadState.CompletedManaged -> if (allowQualityUpgrade) {
            add(SongAction(SongActionId.Download, "升级音质", group = SongActionGroup.PersonalLibrary))
        }
        is SongDownloadState.Unverified,
        is SongDownloadState.Missing,
        is SongDownloadState.DeleteFailed,
        SongDownloadState.Starting,
        SongDownloadState.Restoring,
        is SongDownloadState.Resuming,
        SongDownloadState.Publishing,
        SongDownloadState.Deleting,
        -> Unit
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
    request.cloudOriginalDownload?.let {
        add(SongAction(SongActionId.CloudDownloadOriginal, "下载到本地", group = SongActionGroup.PersonalLibrary))
    }
    if (request.capabilities.canShare) {
        add(SongAction(SongActionId.Share, "分享", group = SongActionGroup.ExternalInformation))
    }
    if (request.capabilities.canShowInformation) {
        add(SongAction(SongActionId.SongInfo, "歌曲信息", group = SongActionGroup.ExternalInformation))
    }
    sourceRemovalAction(request)?.let(::add)
    request.cloudRemove?.let {
        add(
            SongAction(
                SongActionId.RemoveFromCloud,
                "从云盘移除",
                destructive = true,
                group = SongActionGroup.ContextRemoval,
            ),
        )
    }
    val canDeleteManaged = request.capabilities.downloadState is SongDownloadState.CompletedManaged ||
        request.capabilities.downloadState is SongDownloadState.Unverified ||
        request.capabilities.downloadState is SongDownloadState.DeleteFailed
    if (canDeleteManaged) {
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

fun playerMoreActionsFor(request: SongActionRequest): List<SongAction> =
    playerMoreActionsFor(request.toPlayerMoreActionRequest())

fun providerNativeSongActionsFor(request: ProviderNativeSongActionRequest): List<SongAction> = buildList {
    if (request.capabilities.canPlayNext) {
        add(SongAction(SongActionId.PlayNext, "下一首播放", group = SongActionGroup.Playback))
    }
    when (request.capabilities.downloadState) {
        SongDownloadState.Available ->
            add(SongAction(SongActionId.Download, "下载", group = SongActionGroup.PersonalLibrary))
        is SongDownloadState.Transferring ->
            add(SongAction(SongActionId.PauseDownload, "暂停下载", group = SongActionGroup.PersonalLibrary))
        is SongDownloadState.Paused ->
            add(SongAction(SongActionId.ResumeDownload, "继续下载", group = SongActionGroup.PersonalLibrary))
        is SongDownloadState.FailedTransfer,
        is SongDownloadState.FailedPublication,
        -> add(SongAction(SongActionId.RetryDownload, "重试下载", group = SongActionGroup.PersonalLibrary))
        is SongDownloadState.CompletedManaged,
        is SongDownloadState.Unverified,
        is SongDownloadState.DeleteFailed,
        -> add(
            SongAction(
                SongActionId.DeleteDownload,
                "删除下载",
                destructive = true,
                group = SongActionGroup.PersonalLibrary,
            ),
        )
        SongDownloadState.Starting,
        SongDownloadState.Restoring,
        is SongDownloadState.Resuming,
        SongDownloadState.Publishing,
        SongDownloadState.Deleting,
        is SongDownloadState.Missing,
        SongDownloadState.Unsupported,
        -> Unit
    }
    if (request.capabilities.canShare) {
        add(SongAction(SongActionId.Share, "分享", group = SongActionGroup.ExternalInformation))
    }
    if (request.capabilities.canShowInformation) {
        add(SongAction(SongActionId.SongInfo, "歌曲信息", group = SongActionGroup.ExternalInformation))
    }
}

fun playerMoreActionsFor(request: PlayerMoreActionRequest): List<SongAction> = buildList {
    when (request.capabilities.downloadState) {
        SongDownloadState.Available -> add(
            SongAction(SongActionId.Download, "下载", group = SongActionGroup.PersonalLibrary),
        )
        is SongDownloadState.CompletedManaged,
        is SongDownloadState.Unverified,
        is SongDownloadState.DeleteFailed,
        -> add(
            SongAction(
                SongActionId.DeleteDownload,
                "删除下载",
                destructive = true,
                group = SongActionGroup.PersonalLibrary,
            ),
        )
        is SongDownloadState.Transferring -> add(
            SongAction(SongActionId.PauseDownload, "暂停下载", group = SongActionGroup.PersonalLibrary),
        )
        is SongDownloadState.Paused -> add(
            SongAction(SongActionId.ResumeDownload, "继续下载", group = SongActionGroup.PersonalLibrary),
        )
        is SongDownloadState.FailedTransfer,
        is SongDownloadState.FailedPublication,
        -> add(SongAction(SongActionId.RetryDownload, "重试下载", group = SongActionGroup.PersonalLibrary))
        SongDownloadState.Starting,
        SongDownloadState.Restoring,
        is SongDownloadState.Resuming,
        SongDownloadState.Publishing,
        SongDownloadState.Deleting,
        is SongDownloadState.Missing,
        SongDownloadState.Unsupported,
        -> Unit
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
    if (request.song != null || request.nativeRemoteQualitySwitchAvailable) {
        add(SongAction(SongActionId.Quality, "音质", group = SongActionGroup.ExternalInformation))
    }
    request.toSongActionRequestOrNull()?.let(::sourceRemovalAction)?.let(::add)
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

fun isDownloadStructurallyRequestable(
    song: Song,
    quality: AudioQuality? = null,
): Boolean {
    val songRef = RemoteCatalogRef.parseCanonicalId(song.id) ?: return false
    return songRef.provider == RemoteCatalogProvider.Kugou &&
        songRef.entityKind == RemoteCatalogEntityKind.Song &&
        !song.hash.isNullOrBlank() &&
        (quality == null || quality.isProviderRequestable)
}

fun remoteSongActionRequest(
    song: Song,
    context: SongActionContext,
    anchor: SongOverflowAnchor? = null,
    sourceRemoval: SongSourceRemoval? = null,
): SongActionRequest = SongActionRequest(
    song = song,
    context = context,
    capabilities = SongActionCapabilities(
        favoriteSong = song,
        playlistSong = song,
        canAddToPlaylist = true,
        canDownload = isDownloadStructurallyRequestable(song),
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
        if (song.quality != AudioQuality.Standard && song.quality != AudioQuality.Unknown) {
            add(SongInformationField(SongInformationFieldId.Quality, "音质", song.quality.informationLabel()))
        }
    },
)

fun playbackPresentationInformation(presentation: PlaybackPresentation): SongInformation = SongInformation(
    origin = SongMediaOrigin.Remote,
    fields = buildList {
        add(SongInformationField(SongInformationFieldId.Title, "歌曲", presentation.title))
        add(SongInformationField(SongInformationFieldId.Artist, "歌手", presentation.artist))
        presentation.album?.takeIf(String::isNotBlank)?.let {
            add(SongInformationField(SongInformationFieldId.Album, "专辑", it))
        }
        presentation.durationMs?.let {
            add(SongInformationField(SongInformationFieldId.Duration, "时长", formatSongDuration(it)))
        }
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
    val onActionUnavailable: () -> Unit = {},
    val onProviderNativePlayNext: (PlaybackQueueEntry) -> Unit = {},
    val onProviderNativeDownload: (PlaybackQueueEntry) -> Unit = {},
    val onProviderNativeShare: (PlaybackQueueEntry) -> Unit = {},
)

data class ProviderNativeSongActionHandlers(
    val onPlayNext: (PlaybackQueueEntry) -> Unit,
    val onDownload: (PlaybackQueueEntry) -> Unit,
    val onShare: (PlaybackQueueEntry) -> Unit,
    val onShowInformation: (SongInformation) -> Unit,
    val onConfirmationRequired: (SongAction, () -> Unit) -> Unit,
)

fun songActionConfirmationMessage(action: SongAction, songTitle: String): String = when (action.id) {
    SongActionId.Download -> "确认下载“$songTitle”吗？"
    SongActionId.PauseDownload -> "暂停下载“$songTitle”吗？"
    SongActionId.ResumeDownload -> "继续下载“$songTitle”吗？"
    SongActionId.RetryDownload -> "重试下载“$songTitle”吗？"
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
    if (!action.enabled) return
    when (action.id) {
        SongActionId.PlayNext -> handlers.onPlayNext(request)
        SongActionId.Favorite -> request.capabilities.favoriteSong?.let(handlers.onToggleFavorite)
        SongActionId.AddToPlaylist -> request.capabilities.playlistSong?.let { song ->
            handlers.onAddToPlaylist(PlaylistAddRequest.single(song))
        }
        SongActionId.Download -> handlers.onConfirmationRequired(action) {
            handlers.onDownload(request.song)
        }
        SongActionId.PauseDownload ->
            (request.capabilities.downloadState as? SongDownloadState.Transferring)?.onPause?.invoke()
        SongActionId.ResumeDownload ->
            (request.capabilities.downloadState as? SongDownloadState.Paused)?.onResume?.invoke()
        SongActionId.RetryDownload -> when (val state = request.capabilities.downloadState) {
            is SongDownloadState.FailedTransfer -> state.onRetry()
            is SongDownloadState.FailedPublication -> state.onRetry()
            else -> Unit
        }
        SongActionId.DownloadToLocal -> Unit
        SongActionId.CloudDownloadOriginal -> request.cloudOriginalDownload?.invoke()
        SongActionId.Share -> handlers.onShare(request.song)
        SongActionId.SongInfo -> handlers.onShowInformation(request.information)
        SongActionId.Quality -> Unit
        SongActionId.DeleteDownload -> {
            val authority = request.playerMoreOccurrence
            if (authority?.authorize() == false) return
            val onDelete = when (val state = request.capabilities.downloadState) {
                is SongDownloadState.CompletedManaged -> state.onDeleteConfirmed
                is SongDownloadState.Unverified -> state.onDeleteConfirmed
                is SongDownloadState.Missing -> state.onDeleteConfirmed
                is SongDownloadState.DeleteFailed -> state.onDeleteConfirmed
                else -> null
            }
            if (onDelete != null) handlers.onConfirmationRequired(action) {
                if (authority?.authorize() != false) onDelete()
            }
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
        SongActionId.RemoveFromCloud -> request.cloudRemove?.invoke()
    }
}

fun dispatchSongAction(
    action: SongAction,
    request: PlayerMoreActionRequest,
    handlers: SongActionHandlers,
) {
    if (!action.enabled) return
    if (action.id == SongActionId.DeleteDownload) {
        val authority = request.playerMoreOccurrence
        if (authority == null) {
            handlers.onActionUnavailable()
            return
        }
    }
    if (action.id == SongActionId.SongInfo) {
        handlers.onShowInformation(request.information)
        return
    }
    request.providerNativeRequest?.let { providerNative ->
        val rebound = providerNative.copy(
            capabilities = request.capabilities,
            playerMoreOccurrence = request.playerMoreOccurrence,
        )
        dispatchProviderNativeSongAction(
            action,
            rebound,
            ProviderNativeSongActionHandlers(
                onPlayNext = handlers.onProviderNativePlayNext,
                onDownload = handlers.onProviderNativeDownload,
                onShare = handlers.onProviderNativeShare,
                onShowInformation = handlers.onShowInformation,
                onConfirmationRequired = handlers.onConfirmationRequired,
            ),
        )
        return
    }
    request.toSongActionRequestOrNull()?.let { canonicalRequest ->
        dispatchSongAction(action, canonicalRequest, handlers)
    }
}

fun dispatchProviderNativeSongAction(
    action: SongAction,
    request: ProviderNativeSongActionRequest,
    handlers: ProviderNativeSongActionHandlers,
) {
    if (!action.enabled) return
    fun occurrenceIsCurrent(): Boolean = request.playerMoreOccurrence?.authorize() != false
    when (action.id) {
        SongActionId.PlayNext -> if (occurrenceIsCurrent()) handlers.onPlayNext(request.playbackEntry)
        SongActionId.Download -> if (occurrenceIsCurrent()) handlers.onDownload(request.playbackEntry)
        SongActionId.PauseDownload ->
            if (occurrenceIsCurrent()) {
                (request.capabilities.downloadState as? SongDownloadState.Transferring)?.onPause?.invoke()
            }
        SongActionId.ResumeDownload ->
            if (occurrenceIsCurrent()) {
                (request.capabilities.downloadState as? SongDownloadState.Paused)?.onResume?.invoke()
            }
        SongActionId.RetryDownload -> when (val state = request.capabilities.downloadState) {
            is SongDownloadState.FailedTransfer -> if (occurrenceIsCurrent()) state.onRetry()
            is SongDownloadState.FailedPublication -> if (occurrenceIsCurrent()) state.onRetry()
            else -> Unit
        }
        SongActionId.DeleteDownload -> {
            if (!occurrenceIsCurrent()) return
            val onDelete = when (val state = request.capabilities.downloadState) {
                is SongDownloadState.CompletedManaged -> state.onDeleteConfirmed
                is SongDownloadState.Unverified -> state.onDeleteConfirmed
                is SongDownloadState.Missing -> state.onDeleteConfirmed
                is SongDownloadState.DeleteFailed -> state.onDeleteConfirmed
                else -> null
            }
            if (onDelete != null) handlers.onConfirmationRequired(action) {
                if (occurrenceIsCurrent()) onDelete()
            }
        }
        SongActionId.Share -> if (occurrenceIsCurrent()) handlers.onShare(request.playbackEntry)
        SongActionId.SongInfo -> handlers.onShowInformation(request.information)
        SongActionId.Favorite,
        SongActionId.AddToPlaylist,
        SongActionId.DownloadToLocal,
        SongActionId.CloudDownloadOriginal,
        SongActionId.Quality,
        SongActionId.RemoveFromPlaylist,
        SongActionId.RemoveRecent,
        SongActionId.RemoveLocal,
        SongActionId.RemoveFromCloud,
        -> Unit
    }
}
