package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import coil3.compose.AsyncImage

@Composable
fun LibraryBrowseCount(
    label: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = label,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.xs),
        style = MaterialTheme.typography.titleMedium,
        color = KcpTheme.colors.textPrimary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
fun LibraryArtistBrowseRow(
    name: String,
    artworkIdentity: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LibraryEntityRow(
        modifier = modifier,
        height = 72.dp,
        onClick = onClick,
        artwork = {
            LibraryEntityArtwork(
                identity = artworkIdentity,
                label = name,
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
            )
        },
        title = name,
        subtitle = null,
    )
}

@Composable
fun LibraryAlbumBrowseRow(
    title: String,
    artist: String,
    songCount: Int?,
    artworkIdentity: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LibraryEntityRow(
        modifier = modifier,
        height = 88.dp,
        onClick = onClick,
        artwork = {
            LibraryEntityArtwork(
                identity = artworkIdentity,
                label = title,
                modifier = Modifier.size(68.dp),
                shape = RoundedCornerShape(10.dp),
            )
        },
        title = title,
        subtitle = listOfNotNull(
            artist.takeIf(String::isNotBlank),
            songCount?.let { "${it}首" },
        ).joinToString(" · "),
    )
}

@Composable
fun LibraryPlaylistBrowseRow(
    title: String,
    songCount: Int?,
    sourceName: String?,
    artworkIdentity: String,
    artworkUrl: String? = null,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LibraryEntityRow(
        modifier = modifier,
        height = 80.dp,
        onClick = onClick,
        artwork = {
            LibraryEntityArtwork(
                identity = artworkIdentity,
                label = title,
                artworkUrl = artworkUrl,
                modifier = Modifier.size(64.dp),
                shape = RoundedCornerShape(10.dp),
            )
        },
        title = title,
        subtitle = listOfNotNull(
            songCount?.let { "${it}首" },
            sourceName?.takeIf(String::isNotBlank)?.let { "来自 $it" },
        ).joinToString(" · "),
    )
}

@Composable
fun LibraryVideoBrowseRow(
    title: String,
    artist: String,
    durationLabel: String?,
    artworkIdentity: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LibraryEntityRow(
        modifier = modifier,
        height = 76.dp,
        onClick = onClick,
        artwork = {
            Box {
                LibraryEntityArtwork(
                    identity = artworkIdentity,
                    label = title,
                    modifier = Modifier
                        .width(126.dp)
                        .height(64.dp),
                    shape = RoundedCornerShape(10.dp),
                )
                Text(
                    text = "MV",
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xB8000000))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        },
        title = title,
        subtitle = listOfNotNull(
            artist.takeIf(String::isNotBlank),
            durationLabel,
        ).joinToString(" · "),
    )
}

@Composable
fun LibraryCollectionRemovalConfirmation(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(title, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Text(message, color = KcpTheme.colors.textSecondary)
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = Color(0xFFD94B55))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = KcpTheme.colors.textSecondary)
            }
        },
        containerColor = KcpTheme.colors.glassStrong,
        shape = RoundedCornerShape(KcpRadii.xl),
    )
}

@Composable
private fun LibraryEntityRow(
    height: androidx.compose.ui.unit.Dp,
    onClick: (() -> Unit)?,
    artwork: @Composable () -> Unit,
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
) {
    val interaction = if (onClick == null) {
        Modifier
    } else {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    }
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.md),
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(KcpRadii.md))
            .then(interaction),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
        ) {
            artwork()
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryEntityArtwork(
    identity: String,
    label: String,
    shape: androidx.compose.ui.graphics.Shape,
    artworkUrl: String? = null,
    modifier: Modifier = Modifier,
) {
    val palettes = listOf(
        listOf(Color(0xFF83B8D8), Color(0xFFE6C5D2)),
        listOf(Color(0xFF6D84B4), Color(0xFFD7E8F0)),
        listOf(Color(0xFFB79CC8), Color(0xFF7BAFC8)),
        listOf(Color(0xFF54758E), Color(0xFFE9B591)),
        listOf(Color(0xFF8DB7A5), Color(0xFFD9E7C6)),
    )
    val colors = palettes[(identity.hashCode() and Int.MAX_VALUE) % palettes.size]
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.take(1),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White.copy(alpha = .9f),
            fontWeight = FontWeight.SemiBold,
        )
        artworkUrl?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = label,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}
