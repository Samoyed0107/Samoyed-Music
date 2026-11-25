package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

@Composable
internal fun RemotePlaylistDetailDestination(
    canonicalPlaylistId: String,
    onBack: () -> Unit,
    artworkUrlHint: String? = null,
    liteSearchSnapshot: LitePlaylistSearchSnapshot? = null,
    modifier: Modifier = Modifier,
    stateOwner: RemotePlaylistStateOwner = viewModel(factory = RemotePlaylistStateOwner.productionFactory(LocalContext.current)),
    content: @Composable (PlaylistDetail) -> Unit,
) {
    if (canonicalPlaylistId.startsWith("lite-public-search-specialid:") &&
        liteSearchSnapshot?.matches(canonicalPlaylistId) != true) {
        RemotePlaylistStatus(
            message = "搜索来源信息已失效，请返回搜索结果重新打开。",
            onBack = onBack,
            modifier = modifier,
        )
        return
    }
    LaunchedEffect(canonicalPlaylistId, liteSearchSnapshot) {
        if (canonicalPlaylistId.startsWith("lite-public-search-specialid:")) {
            stateOwner.ensureSelectedPlaylist(canonicalPlaylistId, liteSearchSnapshot)
        } else {
            stateOwner.ensurePlaylist(canonicalPlaylistId)
        }
    }
    when (val state = stateOwner.state) {
        RemotePlaylistState.Idle -> RemotePlaylistStatus(
            message = "正在加载歌单…",
            onBack = onBack,
            modifier = modifier,
        )
        is RemotePlaylistState.Loading -> RemotePlaylistStatus(
            message = "正在加载歌单…",
            onBack = onBack,
            modifier = modifier,
        )
        is RemotePlaylistState.Content -> {
            if (state.detail.songListUnavailable || state.appendError != null) {
                Column(modifier = modifier.fillMaxSize()) {
                    if (state.detail.songListUnavailable) {
                        Text(
                            "歌曲列表暂时不可用；歌单简介来自搜索结果。",
                            color = KcpTheme.colors.textSecondary,
                        )
                    } else {
                        Text(
                            "后续歌曲加载失败；已加载歌曲仍可使用。",
                            color = KcpTheme.colors.textSecondary,
                        )
                    }
                    TextButton(onClick = { stateOwner.retry(canonicalPlaylistId) }) {
                        Text(if (state.detail.songListUnavailable) "重试歌曲列表" else "继续加载")
                    }
                    androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                        content(state.detail.withTrustedArtworkHint(artworkUrlHint))
                    }
                }
            } else {
                content(state.detail.withTrustedArtworkHint(artworkUrlHint))
            }
        }
        is RemotePlaylistState.Empty -> RemotePlaylistStatus(
            message = "这个歌单暂时没有歌曲。",
            onBack = onBack,
            modifier = modifier,
        )
        is RemotePlaylistState.Error -> RemotePlaylistStatus(
            message = remotePlaylistErrorMessage(state.error),
            onBack = onBack,
            actionLabel = "重试",
            onAction = { stateOwner.retry(canonicalPlaylistId) },
            modifier = modifier,
        )
    }
}

@Composable
private fun RemotePlaylistStatus(
    message: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    KcpPage(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = LocalMiniPlayerClearance.current)
                .verticalScroll(rememberScrollState())
                .padding(vertical = KcpSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textSecondary,
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
            TextButton(onClick = onBack) { Text("返回") }
        }
    }
}

private fun remotePlaylistErrorMessage(error: com.wenking.samoyedmusic.core.remote.RemoteDataError): String = when (error) {
    com.wenking.samoyedmusic.core.remote.RemoteDataError.Network -> "网络连接失败。"
    com.wenking.samoyedmusic.core.remote.RemoteDataError.Timeout -> "请求超时。"
    com.wenking.samoyedmusic.core.remote.RemoteDataError.AuthRequired -> "当前歌单需要登录后访问。"
    com.wenking.samoyedmusic.core.remote.RemoteDataError.AccessDenied -> "当前歌单不可访问。"
    com.wenking.samoyedmusic.core.remote.RemoteDataError.NotFound -> "歌单不存在或已下架。"
    com.wenking.samoyedmusic.core.remote.RemoteDataError.RateLimited -> "请求过于频繁，请稍后重试。"
    com.wenking.samoyedmusic.core.remote.RemoteDataError.InvalidResponse -> "歌单数据暂时无法解析。"
    is com.wenking.samoyedmusic.core.remote.RemoteDataError.ProviderFailure -> "服务暂时无法返回歌单。"
    is com.wenking.samoyedmusic.core.remote.RemoteDataError.Unknown -> "歌单暂时无法加载。"
}
