package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.purchased.KugouPurchasedReadRepository
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedCatalogSnapshot
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedReadResult
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedSongRecord
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.playback.PlayerUiState

internal class AccountPurchasedCatalogState {
    var result by mutableStateOf<PurchasedReadResult<PurchasedCatalogSnapshot>?>(null)
}

/** One provider read per account session, shared by both lazy purchased pages. */
@Composable
internal fun rememberPurchasedCatalogState(
    context: AuthenticatedRequestContext?,
    active: Boolean,
): AccountPurchasedCatalogState {
    val authorityKey = context?.let {
        "${it.accountIdentity}:${it.sessionGeneration}:${it.sessionNamespace}"
    }
    val cache = remember(authorityKey) { AccountPurchasedCatalogState() }
    LaunchedEffect(authorityKey, active) {
        if (active && context != null && cache.result == null) {
            cache.result = KugouPurchasedReadRepository().readCatalog(context)
        }
    }
    return cache
}

/**
 * Stage C — F05 (已购数字专辑 1354:7740) & F06 (已购付费单曲 1354:8039)
 *
 * Implements truthful Purchased UI matching Figma authority:
 * - F05 Digital Album Grid: 5 columns using AlbumGridCard
 * - F06 Purchased Single Table: shared Song Row and Pad toolbar/header
 * - Truthful empty and loading states backed by KugouPurchasedReadRepository
 * - Resident Mini Player 84dp bottom coordinate spacing
 */
@Composable
internal fun PadPurchasedContent(
    selectedCategory: AccountPurchasedCategory,
    context: AuthenticatedRequestContext?,
    catalogState: AccountPurchasedCatalogState,
    playerState: PlayerUiState,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onAlbumClick: (String) -> Unit = {},
    onVideoClick: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val horizontalPadding = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else 24.dp
    val gridSpacing = if (isPhone) 12.dp else 16.dp
    val bottomSpacerHeight = if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp

    if (context == null) {
        LibraryEmptyState(
            title = "需要有效账号会话",
            message = "登录后可查看已购买的数字专辑与付费单曲。",
            modifier = modifier.fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, top = 48.dp),
        )
        return
    }

    when (val result = catalogState.result) {
        null -> {
            Box(
                modifier = modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
        is PurchasedReadResult.Failure -> {
            LibraryEmptyState(
                title = "已购内容暂无法加载",
                message = "服务提供方返回异常，请稍后重试。",
                modifier = modifier.fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, top = 48.dp),
            )
        }
        is PurchasedReadResult.Success -> {
            val snapshot = result.value
            when (selectedCategory) {
                AccountPurchasedCategory.Albums -> {
                    if (snapshot.albums.isEmpty()) {
                        LibraryEmptyState(
                            title = "暂无已购数字专辑",
                            message = "购买数字专辑后会显示在这里。",
                            modifier = modifier.fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, top = 48.dp),
                        )
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(if (isPhone) 2 else 5),
                            modifier = modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                            verticalArrangement = Arrangement.spacedBy(gridSpacing),
                        ) {
                            items(snapshot.albums, key = { it.identity.albumId }) { album ->
                                AlbumGridCard(
                                    title = album.title ?: "数字专辑",
                                    subtitle = album.artist ?: "已购专辑",
                                    artworkUrl = album.artworkUri,
                                    onClick = { onAlbumClick(album.identity.albumId.toString()) },
                                )
                            }
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Spacer(Modifier.height(bottomSpacerHeight))
                            }
                        }
                    }
                }
                AccountPurchasedCategory.Songs -> {
                    val songs = remember(snapshot.songs) {
                        snapshot.songs.map { it.asPurchasedSong() }
                    }
                    if (songs.isEmpty()) {
                        LibraryEmptyState(
                            title = "暂无已购付费单曲",
                            message = "购买付费单曲后会显示在这里。",
                            modifier = modifier.fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, top = 48.dp),
                        )
                    } else {
                        PadFavoritesSongsView(
                            songs = songs,
                            playerState = playerState,
                            onPlayQueue = onPlayQueue,
                            onQueueNext = onQueueNext,
                            onPlayPause = onPlayPause,
                            onSongActionRequest = onSongActionRequest,
                            downloadLibrary = downloadLibrary,
                            onAddToPlaylist = onAddToPlaylist,
                            onVideoClick = onVideoClick,
                            // Purchase entitlement does not itself prove current audio
                            // resolution or playlist/favorite mutation capability.
                            allowPlayback = false,
                            allowActions = false,
                            modifier = modifier,
                        )
                    }
                }
            }
        }
    }
}

internal fun PurchasedSongRecord.asPurchasedSong(): Song = Song(
    id = evidence.trackIdentity.providerCatalogRef.canonicalId(),
    hash = evidence.trackIdentity.baseHash,
    title = title ?: "已购单曲",
    artist = artist ?: "未知歌手",
    album = albumName,
    artworkUrl = artworkUri,
    durationMs = null,
    quality = reportedQualities.firstOrNull() ?: AudioQuality.Unknown,
    // A purchase record is entitlement evidence, not a resolved playback source.
    playbackAccess = PlaybackAccess.Unresolved,
    providerAlbumAudioId = evidence.trackIdentity.albumAudioId.toString(),
    providerAlbumId = evidence.trackIdentity.albumId?.toString(),
)
