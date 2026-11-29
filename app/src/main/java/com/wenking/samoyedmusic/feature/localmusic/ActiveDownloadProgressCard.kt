package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic

internal enum class ActiveDownloadBadgeKind {
    Song,
    Video,
}

internal data class ActiveDownloadPrimaryAction(
    val label: String,
    val icon: LibraryIconGraphic,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
internal fun ActiveDownloadProgressCard(
    badgeKind: ActiveDownloadBadgeKind,
    title: String,
    subtitle: String?,
    statusLabel: String,
    progressFraction: Float?,
    progressLabel: String?,
    showIndeterminateProgress: Boolean,
    primaryAction: ActiveDownloadPrimaryAction?,
    canCancel: Boolean,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
    failureDetail: String? = null,
    commandNotice: String? = null,
) {
    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    val isPhone = CompactPageVisualPolicy.isPhoneCompact(screenWidth)
    val fontScale = LocalDensity.current.fontScale
    val cardRadius = if (isPhone) 14.dp else 16.dp
    val innerPadding = if (isPhone) 12.dp else 16.dp
    val sectionGap = if (isPhone) 8.dp else 10.dp

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cardRadius),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
        border = BorderStroke(1.dp, Color(0xFFE0EBF5).copy(alpha = 0.9f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(sectionGap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isPhone) 10.dp else 12.dp),
            ) {
                ActiveDownloadLeadingBadge(
                    kind = badgeKind,
                    compactForLargeFont = isPhone && fontScale >= 1.3f,
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = KcpTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = KcpTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isPhone) 4.dp else 6.dp),
                ) {
                    primaryAction?.let { action ->
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable(
                                    enabled = action.enabled,
                                    role = Role.Button,
                                    onClick = action.onClick,
                                )
                                .semantics { contentDescription = action.label }
                                .alpha(if (action.enabled) 1f else 0.4f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(KcpTheme.colors.accentSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                LibraryIcon(
                                    graphic = action.icon,
                                    tint = KcpTheme.colors.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    if (canCancel && onCancel != null) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable(
                                    role = Role.Button,
                                    onClick = onCancel,
                                )
                                .semantics { contentDescription = "取消" },
                            contentAlignment = Alignment.Center,
                        ) {
                            LibraryIcon(
                                graphic = LibraryIconGraphic.Close,
                                tint = Color(0xFF73859E),
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = statusLabel,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                progressLabel?.let { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = KcpTheme.colors.accent,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            when {
                progressFraction != null -> LinearProgressIndicator(
                    progress = { progressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = KcpTheme.colors.accent,
                    trackColor = Color(0xFFE6EEF6),
                )
                showIndeterminateProgress -> LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = KcpTheme.colors.accent,
                    trackColor = Color(0xFFE6EEF6),
                )
            }

            failureDetail?.takeIf(String::isNotBlank)?.let { detail ->
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            commandNotice?.takeIf(String::isNotBlank)?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.labelMedium,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ActiveDownloadLeadingBadge(
    kind: ActiveDownloadBadgeKind,
    compactForLargeFont: Boolean,
) {
    when (kind) {
        ActiveDownloadBadgeKind.Song -> {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(KcpTheme.colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "♪",
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        ActiveDownloadBadgeKind.Video -> {
            val badgeWidth = if (compactForLargeFont) 56.dp else 64.dp
            val badgeHeight = if (compactForLargeFont) 32.dp else 36.dp
            Box(
                modifier = Modifier
                    .width(badgeWidth)
                    .height(badgeHeight)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(width = 22.dp, height = 16.dp)) {
                    val stroke = 1.6.dp.toPx()
                    val w = size.width
                    val h = size.height
                    drawRoundRect(
                        color = Color(0xFFCBD5E1),
                        topLeft = Offset(0f, 0f),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                        style = Stroke(width = stroke),
                    )
                    val playPath = Path().apply {
                        moveTo(w * 0.40f, h * 0.28f)
                        lineTo(w * 0.68f, h * 0.50f)
                        lineTo(w * 0.40f, h * 0.72f)
                        close()
                    }
                    drawPath(playPath, color = Color(0xFFCBD5E1))
                }
            }
        }
    }
}
