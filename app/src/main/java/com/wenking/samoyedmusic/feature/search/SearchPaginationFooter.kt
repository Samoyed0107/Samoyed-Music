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

@Composable
internal fun SearchPaginationFooter(
    pagination: SearchPaginationState,
    onLoadMore: () -> Unit,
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
        when {
            pagination.loadingMore -> Text(
                text = "正在加载更多…",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )

            pagination.appendError != null -> TextButton(onClick = onLoadMore) {
                Text("加载失败，重试")
            }

            pagination.hasMore -> TextButton(onClick = onLoadMore) {
                Text("加载更多")
            }

            else -> Text(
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
