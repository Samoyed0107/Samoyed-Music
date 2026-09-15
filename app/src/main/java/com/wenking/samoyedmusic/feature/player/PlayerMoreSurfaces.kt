package com.wenking.samoyedmusic.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.playback.PlaybackQualityAvailability
import com.wenking.samoyedmusic.playback.PlaybackQualityInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerQualityInformationSurface(
    qualityInfo: PlaybackQualityInfo,
    onDismiss: () -> Unit,
) {
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val compact = with(LocalDensity.current) { windowWidthPx.toDp() < 600.dp }
    val content: @Composable () -> Unit = {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(KcpRadii.lg),
            modifier = if (compact) Modifier.fillMaxWidth() else Modifier.widthIn(min = 420.dp, max = 540.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(KcpSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                Text(
                    "音质",
                    style = MaterialTheme.typography.headlineSmall,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "当前音质：${qualityInfo.currentQuality.playerQualityLabel()}",
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                )
                Text(
                    qualityInfo.playbackAccess.qualityAccessDescription(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
                HorizontalDivider(color = KcpTheme.colors.divider)
                qualityInfo.capabilities.forEach { capability ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            capability.quality.playerQualityLabel(),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = KcpTheme.colors.textPrimary,
                        )
                        Text(
                            when (capability.availability) {
                                PlaybackQualityAvailability.Current -> "当前"
                                PlaybackQualityAvailability.Unknown -> "能力信息不可用"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (capability.availability == PlaybackQualityAvailability.Current) {
                                KcpTheme.colors.accent
                            } else {
                                KcpTheme.colors.textSecondary
                            },
                        )
                    }
                }
                Text(
                    "当前仅展示真实可得的音质信息，不提供播放源切换。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
    if (compact) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = KcpTheme.colors.glassStrong,
        ) { content() }
    } else {
        Dialog(onDismissRequest = onDismiss, content = content)
    }
}

fun AudioQuality.playerQualityLabel(): String = when (this) {
    AudioQuality.Standard -> "标准"
    AudioQuality.HighQuality -> "HQ"
    AudioQuality.SuperQuality -> "SQ"
    AudioQuality.HiRes -> "Hi-Res"
    AudioQuality.Unknown -> "未知"
}

private fun PlaybackAccess.qualityAccessDescription(): String = when (this) {
    PlaybackAccess.Free -> "当前歌曲可播放；其他音质是否可用需由实际能力数据确认。"
    PlaybackAccess.VipRequired -> "当前歌曲播放受账号权限约束；不据此推断 SQ 或 Hi-Res 权限。"
    is PlaybackAccess.Unavailable -> reason?.takeIf(String::isNotBlank) ?: "当前歌曲暂不可播放。"
    PlaybackAccess.Unresolved -> "当前歌曲可尝试播放；实际播放能力将在需要时解析。"
}
