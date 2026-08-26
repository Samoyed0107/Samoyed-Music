package com.kugouconcept.pad.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun FullPlayerPlaceholderScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpPage(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = KcpSpacing.xl),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(KcpRadii.pill))
                    .heightIn(min = KcpDimensions.minimumTouchTarget)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics { role = Role.Button }
                    .padding(horizontal = KcpSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                Text(
                    text = "←",
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                )
                Text(
                    text = "返回",
                    style = MaterialTheme.typography.labelLarge,
                    color = KcpTheme.colors.textPrimary,
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .align(Alignment.CenterHorizontally),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                KcpGlassSurface(
                    level = GlassLevel.Level1,
                    shape = RoundedCornerShape(KcpRadii.xxl),
                ) {
                    Box(
                        modifier = Modifier
                            .size(236.dp)
                            .padding(KcpSpacing.md)
                            .clip(RoundedCornerShape(KcpRadii.xl))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        Color(0xFFAADFF7),
                                        Color(0xFFD6D3F5),
                                        Color(0xFFFFE1EC),
                                    ),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = playerState.currentSong?.title?.take(1).orEmpty(),
                            style = MaterialTheme.typography.displaySmall,
                            color = Color.White.copy(alpha = 0.92f),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(KcpSpacing.xxl))

                Text(
                    text = playerState.currentSong?.title ?: "暂无歌曲",
                    style = MaterialTheme.typography.headlineMedium,
                    color = KcpTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = playerState.currentSong?.artist.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(KcpSpacing.xxl))

                Text(
                    text = "完整播放器临时占位",
                    style = MaterialTheme.typography.labelLarge,
                    color = KcpTheme.colors.accent,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = if (playerState.isPlaying) "Fake Player · 正在播放" else "Fake Player · 已暂停",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
