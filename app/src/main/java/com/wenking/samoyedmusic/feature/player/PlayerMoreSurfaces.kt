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
import com.wenking.samoyedmusic.playback.PlaybackQualityInfo
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId

data class PlayerQualitySelectorContext(
    val occurrenceId: PlaybackQueueEntryId,
    val qualityInfo: PlaybackQualityInfo,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerQualityInformationSurface(
    context: PlayerQualitySelectorContext,
    onQualityRequested: (AudioQuality) -> Unit,
    onDismiss: () -> Unit,
) {
    val qualityInfo = context.qualityInfo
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
                Text(
                    "请求播放音质（由提供方最终解析）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
                playbackQualityRequestChoices().forEach { quality ->
                    TextButton(
                        onClick = { onQualityRequested(quality) },
                        enabled = qualityInfo.manualSwitchSupported,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            quality.playerQualityLabel(),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
                if (!qualityInfo.manualSwitchSupported) {
                    Text(
                        "当前播放源不支持切换播放音质。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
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

internal fun playbackQualityRequestChoices(): List<AudioQuality> = AudioQuality.providerRequestable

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
