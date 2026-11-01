package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import coil3.compose.AsyncImage

@Composable
internal fun PlaylistHeader(
    detail: PlaylistDetail,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    showSaveAction: Boolean,
    isSaved: Boolean,
    onToggleSaved: () -> Unit,
    showDeleteAction: Boolean,
    onDeletePlaylist: () -> Unit,
    catalogActionsEnabled: Boolean = true,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 1_020.dp
        val coverSize = if (compact) 116.dp else 128.dp
        val horizontalGap = if (compact) KcpSpacing.sm else KcpSpacing.md
        Row(
            Modifier.fillMaxWidth().padding(bottom = KcpSpacing.xs),
            verticalAlignment = Alignment.Top,
        ) {
            LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
            Spacer(Modifier.width(horizontalGap))
            PlaylistArtwork(
                identity = detail.artworkIdentity,
                title = detail.title,
                size = coverSize,
                artworkUrl = detail.artworkUrl,
                neutralFallback = detail.playlist.origin == PlaylistOrigin.RemoteCatalog,
            )
            Spacer(Modifier.width(horizontalGap))
            Column(
                Modifier.weight(1f).heightIn(min = coverSize),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    detail.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(KcpSpacing.xxs))
                detail.description?.takeIf(String::isNotBlank)?.let { description ->
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = KcpTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(KcpSpacing.xxs))
                }
                if (!detail.creator.isNullOrBlank() || detail.tags.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                    ) {
                        detail.creator?.takeIf(String::isNotBlank)?.let { creator ->
                            PlaylistCreator(
                                creator = creator,
                                artworkUrl = detail.creatorArtworkUrl,
                                verified = detail.creatorVerified,
                                neutralFallback = detail.playlist.origin == PlaylistOrigin.RemoteCatalog,
                            )
                        }
                        PlaylistTags(detail.tags.take(if (compact) 3 else 4))
                    }
                    Spacer(Modifier.height(KcpSpacing.xxs))
                }
                if (catalogActionsEnabled) Row(
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlaylistAction("播放全部", LibraryIconGraphic.Play, detail.tracks.isNotEmpty(), onPlayAll)
                    PlaylistAction("下载", LibraryIconGraphic.Download, false, onDownload)
                    if (showSaveAction) {
                        PlaylistAction(
                            if (isSaved) "取消收藏" else "收藏",
                            LibraryIconGraphic.EmptyCollection,
                            false,
                            onToggleSaved,
                        )
                    }
                    if (showDeleteAction) {
                        PlaylistAction("删除", LibraryIconGraphic.EmptyCollection, false, onDeletePlaylist)
                    }
                    PlaylistAction("分享", LibraryIconGraphic.Share, false, onShare)
                }
            }
        }
    }
}

@Composable
internal fun PlaylistSongListHeader(label: String) {
    Row(
        Modifier.fillMaxWidth().height(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun PlaylistCreator(
    creator: String,
    artworkUrl: String?,
    verified: Boolean,
    neutralFallback: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
        Box(
            Modifier.size(24.dp).clip(CircleShape)
                .then(
                    if (neutralFallback) {
                        Modifier.background(KcpTheme.colors.surfaceElevated)
                    } else {
                        Modifier.background(Brush.linearGradient(listOf(Color(0xFFB9DFF4), Color(0xFFD8CCE9))))
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                creator.take(1),
                style = MaterialTheme.typography.labelMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            artworkUrl?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = creator,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Text(creator, style = MaterialTheme.typography.labelLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Medium)
        if (verified) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(KcpTheme.colors.accent), contentAlignment = Alignment.Center) {
                Text("✓", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PlaylistTags(tags: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
        tags.forEach { tag ->
            Box(
                Modifier.clip(RoundedCornerShape(KcpRadii.pill))
                    .border(1.dp, KcpTheme.colors.divider, RoundedCornerShape(KcpRadii.pill))
                    .padding(horizontal = KcpSpacing.xs, vertical = 1.dp),
            ) {
                Text(tag, style = MaterialTheme.typography.labelSmall, color = KcpTheme.colors.textSecondary)
            }
        }
    }
}

@Composable
private fun PlaylistAction(
    label: String,
    graphic: LibraryIconGraphic,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .background(if (emphasized) KcpTheme.colors.accentSoft else KcpTheme.colors.glassSubtle)
            .border(
                1.dp,
                if (emphasized) KcpTheme.colors.accent.copy(alpha = .14f) else KcpTheme.colors.glassBorder,
                RoundedCornerShape(KcpRadii.pill),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        LibraryIcon(graphic, if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textPrimary, Modifier.size(19.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun PlaylistArtwork(
    identity: String,
    title: String,
    size: Dp,
    cornerRadius: Dp = KcpRadii.lg,
    artworkUrl: String? = null,
    neutralFallback: Boolean = false,
) {
    val palettes = listOf(
        listOf(Color(0xFF254F78), Color(0xFF83B5D7), Color(0xFFF2C5D3)),
        listOf(Color(0xFF617D9B), Color(0xFFB5CCE2), Color(0xFFEBCBD6)),
        listOf(Color(0xFF355A65), Color(0xFF8DB7AF), Color(0xFFF0D5B5)),
        listOf(Color(0xFF504970), Color(0xFFA3A4D1), Color(0xFFF1D5DF)),
    )
    val colors = palettes[(identity.hashCode() and Int.MAX_VALUE) % palettes.size]
    Box(
        Modifier.size(size).clip(RoundedCornerShape(cornerRadius)).then(
            if (neutralFallback) {
                Modifier.background(KcpTheme.colors.surfaceElevated)
            } else {
                Modifier.background(Brush.linearGradient(colors))
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (!neutralFallback) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Color.White.copy(alpha = .34f), this.size.minDimension * .08f, Offset(this.size.width * .76f, this.size.height * .22f))
                drawLine(Color.White.copy(alpha = .28f), Offset(0f, this.size.height * .72f), Offset(this.size.width, this.size.height * .58f), this.size.minDimension * .015f, StrokeCap.Round)
            }
        }
        Text(
            if (neutralFallback) "♪" else title.take(1),
            style = if (size >= 100.dp) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleLarge,
            color = if (neutralFallback) KcpTheme.colors.textSecondary else Color.White.copy(alpha = .84f),
            fontWeight = FontWeight.SemiBold,
        )
        metadataArtworkModel(artworkUrl)?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}
