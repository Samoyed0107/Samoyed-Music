package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.library.components.*

@Composable
internal fun LocalHeader(
    selectedSection: LocalDownloadSection,
    onSectionSelected: (LocalDownloadSection) -> Unit,
    onBack: () -> Unit,
    onMore: (() -> Unit)?,
) {
    Box(Modifier.fillMaxWidth().height(LibraryDensity.topUtilityHeight)) {
        LibraryCircleAction(LibraryIconGraphic.Back, "返回我的", onBack, Modifier.align(Alignment.CenterStart))
        LibrarySegmentedControl(
            LocalDownloadSection.entries,
            selectedSection,
            LocalDownloadSection::label,
            onSectionSelected,
            Modifier.align(Alignment.Center).width(320.dp),
        )
        if (onMore != null) {
            LibraryCircleAction(LibraryIconGraphic.More, "本地音乐更多操作", onMore, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
internal fun LocalBackground(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawCircle(Color(0xFFB9E5FF).copy(alpha = .16f), size.minDimension * .48f, Offset(size.width * .2f, size.height * .18f))
        drawCircle(Color(0xFFD8D4FF).copy(alpha = .12f), size.minDimension * .42f, Offset(size.width * .84f, size.height * .22f))
        drawCircle(Color.White.copy(alpha = .28f), size.minDimension * .5f, Offset(size.width * .5f, size.height * .86f))
    }
}

@Composable
internal fun LocalArtwork(track: LocalDownloadTrack) {
    val colors = when (track.artworkStyle) {
        LocalArtworkStyle.Autumn -> listOf(Color(0xFFF6C96E), Color(0xFFD77948), Color(0xFF87A264))
        LocalArtworkStyle.Concert -> listOf(Color(0xFF172350), Color(0xFF8B315E), Color(0xFFF58A49))
        LocalArtworkStyle.Coast -> listOf(Color(0xFFB9E9F8), Color(0xFF77BFD7), Color(0xFFF8D5BE))
        LocalArtworkStyle.BlueHour -> listOf(Color(0xFF172D4C), Color(0xFF5979A6), Color(0xFFC2D6E8))
        LocalArtworkStyle.Missing -> listOf(Color(0xFFE6F1FF), Color(0xFFDDE8F8), Color(0xFFF3F7FC))
    }
    Box(
        Modifier.size(LibraryDensity.songArtworkSize).clip(RoundedCornerShape(KcpRadii.sm))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (track.artworkStyle == LocalArtworkStyle.Missing) "♪" else track.title.take(1),
            style = MaterialTheme.typography.titleLarge,
            color = if (track.artworkStyle == LocalArtworkStyle.Missing) KcpTheme.colors.accent.copy(alpha = .45f) else Color.White.copy(alpha = .9f),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun LocalScanEntry(onScanSongs: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.md),
            modifier = Modifier.widthIn(max = 560.dp).height(52.dp),
        ) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = KcpSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                Text("♫", color = KcpTheme.colors.accent)
                Column(Modifier.weight(1f)) {
                    Text(
                        "扫描设备中的歌曲",
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        LOCAL_IMPORT_DURATION_EXPLANATION,
                        style = MaterialTheme.typography.labelMedium,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
                LibraryCircleAction(LibraryIconGraphic.Refresh, "扫描歌曲", onScanSongs, glass = false)
            }
        }
    }
}

@Composable
internal fun LocalPermissionRecoveryBanner(
    presentation: LocalPermissionRecoveryPresentation,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.md),
        modifier = modifier.fillMaxWidth().widthIn(max = 680.dp).heightIn(min = 52.dp),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = KcpSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            Text(
                presentation.message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            TextButton(onClick = onAction) { Text(presentation.actionLabel) }
        }
    }
}

@Composable
internal fun LocalGroupArtwork(style: LocalArtworkStyle) {
    val colors = when (style) {
        LocalArtworkStyle.Autumn -> listOf(Color(0xFFF6C96E), Color(0xFFD77948))
        LocalArtworkStyle.Concert -> listOf(Color(0xFF172350), Color(0xFF8B315E))
        LocalArtworkStyle.Coast -> listOf(Color(0xFFB9E9F8), Color(0xFF77BFD7))
        LocalArtworkStyle.BlueHour -> listOf(Color(0xFF172D4C), Color(0xFF5979A6))
        LocalArtworkStyle.Missing -> listOf(Color(0xFFE6F1FF), Color(0xFFDDE8F8))
    }
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(KcpRadii.md)).background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text("♪", color = Color.White.copy(alpha = .9f), fontWeight = FontWeight.SemiBold)
    }
}
