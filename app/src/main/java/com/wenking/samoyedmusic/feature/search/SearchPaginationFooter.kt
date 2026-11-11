package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

internal enum class SearchPaginationFooterMode {
    Loading,
    Retry,
    LoadMore,
    End,
}

internal fun searchPaginationMetadataPending(
    visibleLoadedCount: Int,
    resultCount: Int,
    appending: Boolean,
): Boolean = appending || visibleLoadedCount < resultCount

internal fun searchPaginationFooterMode(
    pagination: SearchPaginationState,
    @Suppress("UNUSED_PARAMETER") metadataAppending: Boolean,
): SearchPaginationFooterMode = when {
    pagination.loadingMore -> SearchPaginationFooterMode.Loading
    pagination.appendError != null -> SearchPaginationFooterMode.Retry
    pagination.hasMore -> SearchPaginationFooterMode.LoadMore
    else -> SearchPaginationFooterMode.End
}

@Composable
internal fun SearchPaginationFooter(
    pagination: SearchPaginationState,
    onLoadMore: () -> Unit,
    metadataAppending: Boolean = false,
    visibleLoadedCount: Int = pagination.loadedCount,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = KcpSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        Text(
            text = "已加载 ${pagination.loadedCount} / ${pagination.providerTotal}",
            style = MaterialTheme.typography.bodySmall,
            color = KcpTheme.colors.textSecondary,
        )
        when (searchPaginationFooterMode(pagination, metadataAppending)) {
            SearchPaginationFooterMode.Loading -> Text(
                text = "正在加载更多…",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )

            SearchPaginationFooterMode.Retry -> TextButton(onClick = onLoadMore) {
                Text("加载失败，重试")
            }

            SearchPaginationFooterMode.LoadMore -> TextButton(onClick = onLoadMore) {
                Text("加载更多")
            }

            SearchPaginationFooterMode.End -> Text(
                text = when (pagination.terminalReason()) {
                    SearchPaginationEndReason.AllAdvertisedLoaded -> "已全部加载"
                    SearchPaginationEndReason.NoMoreAvailable -> "暂无更多可获取结果"
                    SearchPaginationEndReason.ClientPageLimit -> "已达加载上限"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}
