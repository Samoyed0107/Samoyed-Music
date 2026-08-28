package com.kugouconcept.pad.feature.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.AudioQuality

@Composable
fun LibrarySongTableHeader(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(LibraryDensity.tableHeaderHeight)
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(KcpTheme.colors.glassSubtle.copy(alpha = 0.50f))
            .padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun RowScope.LibraryTableHeaderCell(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.labelLarge,
        color = KcpTheme.colors.textSecondary,
        maxLines = 1,
    )
}

@Composable
fun RowScope.LibraryMetadataCell(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.bodyMedium,
        color = KcpTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun RowScope.LibraryQualityCell(
    quality: AudioQuality,
    modifier: Modifier,
    showStandard: Boolean = true,
) {
    Box(
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        contentAlignment = Alignment.CenterStart,
    ) {
        LibraryQualityBadge(quality = quality, showStandard = showStandard)
    }
}

@Composable
fun LibrarySongRow(
    rowNumber: Int,
    title: String,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    onPlayPause: () -> Unit,
    onOverflow: () -> Unit,
    artwork: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    titleWeight: Float = 2.2f,
    titleTrailing: @Composable RowScope.() -> Unit = {},
    metadata: @Composable RowScope.() -> Unit = {},
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(LibraryDensity.songRowHeight)
                .clip(RoundedCornerShape(KcpRadii.sm))
                .background(
                    if (isCurrentSong) KcpTheme.colors.accentSoft.copy(alpha = 0.46f)
                    else Color.Transparent,
                )
                .padding(horizontal = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(LibraryDensity.indexColumnWidth)
                    .padding(horizontal = KcpSpacing.xs),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (isCurrentSong) {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.Equalizer,
                        tint = KcpTheme.colors.accent,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Text(
                        text = rowNumber.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .weight(titleWeight)
                    .padding(horizontal = KcpSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                artwork()
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = if (isCurrentSong) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    titleTrailing()
                }
            }
            metadata()
            LibraryRowActions(
                title = title,
                isPlaying = isPlaying,
                onPlayPause = onPlayPause,
                onOverflow = onOverflow,
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = LibraryDensity.indexColumnWidth + KcpSpacing.xs),
            color = KcpTheme.colors.divider.copy(alpha = 0.45f),
            thickness = 0.5.dp,
        )
    }
}

@Composable
fun LibraryQualityBadge(
    quality: AudioQuality,
    modifier: Modifier = Modifier,
    showStandard: Boolean = true,
) {
    if (quality == AudioQuality.Standard && !showStandard) return
    val label = when (quality) {
        AudioQuality.Standard -> "标准"
        AudioQuality.HighQuality -> "HQ"
        AudioQuality.SuperQuality -> "SQ"
        AudioQuality.HiRes -> "Hi-Res"
    }
    val color = when (quality) {
        AudioQuality.Standard -> Color(0xFF6D8093)
        AudioQuality.HighQuality -> Color(0xFF4D9277)
        AudioQuality.SuperQuality -> Color(0xFFB08248)
        AudioQuality.HiRes -> Color(0xFF7564A8)
    }
    Box(
        modifier = modifier
            .border(1.dp, color.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
fun LibraryRowActions(
    title: String,
    isPlaying: Boolean,
    onPlayPause: () -> Unit,
    onOverflow: () -> Unit,
) {
    Row(
        modifier = Modifier.width(LibraryDensity.actionsColumnWidth),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        LibraryRowAction(
            graphic = if (isPlaying) LibraryIconGraphic.Pause else LibraryIconGraphic.Play,
            contentDescription = if (isPlaying) "暂停$title" else "播放$title",
            emphasized = true,
            onClick = onPlayPause,
        )
        LibraryRowAction(
            graphic = LibraryIconGraphic.More,
            contentDescription = "${title}的更多操作",
            emphasized = false,
            onClick = onOverflow,
        )
    }
}

@Composable
private fun LibraryRowAction(
    graphic: LibraryIconGraphic,
    contentDescription: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(KcpDimensions.minimumTouchTarget)
            .clip(CircleShape)
            .background(
                if (emphasized) KcpTheme.colors.glassStrong.copy(alpha = 0.86f)
                else Color.Transparent,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(
            graphic = graphic,
            tint = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}
