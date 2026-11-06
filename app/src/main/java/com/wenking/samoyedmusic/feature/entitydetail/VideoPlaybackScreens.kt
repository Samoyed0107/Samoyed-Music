package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.*
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.feature.video.formatVideoPlaybackTime
import kotlinx.coroutines.delay

@Composable
fun SingleVideoPlaybackScreen(
    video: VideoDetail,
    controller: FakeVideoPlaybackController,
    onBack: () -> Unit,
    onFullscreen: (String) -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: (() -> Unit)?,
    onShare: () -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(video.id) { controller.prepare(video) }
    val state = controller.state
    KcpPage(modifier, KcpContentLane.Default) {
        DetailAtmosphere(Modifier.matchParentSize())
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.sm)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack, glass = false)
            }
            Spacer(Modifier.height(KcpSpacing.xs))
            VideoFrame(
                video = video,
                state = state,
                onToggle = controller::togglePlayPause,
                onOpenQualityPicker = controller::openQualityPicker,
                onDismissQualityPicker = controller::dismissQualityPicker,
                onQualitySelected = controller::selectQuality,
                onSeek = controller::seekTo,
                onFullscreen = { onFullscreen(video.id) },
                modifier = Modifier.fillMaxWidth().weight(1f).heightIn(min = 300.dp),
            )
            Spacer(Modifier.height(KcpSpacing.lg))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                EntityArtwork(video.artworkIdentity, video.title, 76.dp)
                Spacer(Modifier.width(KcpSpacing.lg))
                Column(Modifier.weight(1f)) {
                    Text("${video.title}  MV", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                    VideoArtistTargets(video = video, onArtistClick = onArtistClick)
                    Text("专辑 · ${video.album}", style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
                }
                if (onFavoriteToggle != null) {
                    DetailAction(
                        if (isFavorite) "已收藏" else "收藏",
                        LibraryIconGraphic.EmptyCollection,
                        onFavoriteToggle,
                        isFavorite,
                    )
                }
                Spacer(Modifier.width(KcpSpacing.md))
                DetailAction("分享", LibraryIconGraphic.Share, onShare)
            }
        }
    }
}

@Composable
private fun VideoArtistTargets(
    video: VideoDetail,
    onArtistClick: (ArtistRef) -> Unit,
) {
    if (video.artistRefs.isEmpty()) {
        Text(
            text = video.artist,
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textSecondary,
        )
        return
    }

    val canonicalLabel = video.artistRefs.joinToString("、", transform = ArtistRef::name)
    if (canonicalLabel != video.artist) {
        Text(
            text = video.artist,
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textSecondary,
        )
        Text(
            text = "可查看的歌手",
            style = MaterialTheme.typography.labelMedium,
            color = KcpTheme.colors.textSecondary,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs)) {
        video.artistRefs.forEachIndexed { index, artistRef ->
            if (index > 0) {
                Text("、", style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textSecondary)
            }
            Text(
                text = artistRef.name,
                modifier = Modifier
                    .clip(RoundedCornerShape(KcpRadii.sm))
                    .clickable(role = Role.Button) { onArtistClick(artistRef) }
                    .semantics {
                        role = Role.Button
                        contentDescription = "打开歌手${artistRef.name}"
                    }
                    .padding(vertical = KcpSpacing.xxs),
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.accent,
            )
        }
    }
}

@Composable
fun FullscreenVideoPlaybackScreen(
    video: VideoDetail,
    controller: FakeVideoPlaybackController,
    onBack: () -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(video.id) { controller.prepare(video); controller.showControls() }
    val state = controller.state
    LaunchedEffect(state.videoId, state.controlsVisible, state.isPlaying, state.qualityPickerVisible) {
        if (state.controlsVisible && state.isPlaying && !state.qualityPickerVisible) {
            delay(2_800L)
            controller.hideControls()
        }
    }
    Box(
        modifier.fillMaxSize().background(Color.Black).clickable {
            if (state.controlsVisible) controller.togglePlayPause() else controller.showControls()
        },
    ) {
        CinematicVideoArtwork(video, Modifier.matchParentSize())
        if (state.controlsVisible) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .42f), Color.Transparent, Color.Black.copy(alpha = .45f)))))
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(KcpSpacing.lg), verticalAlignment = Alignment.CenterVertically) {
                LibraryCircleAction(LibraryIconGraphic.Back, "退出全屏", onBack, glass = false)
                Spacer(Modifier.width(KcpSpacing.sm))
                Column(Modifier.weight(1f)) { Text(video.title, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.SemiBold); Text(video.artist, color = Color.White.copy(alpha = .78f)) }
                if (onFavoriteToggle != null) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = .12f)).clickable(onClick = onFavoriteToggle),
                        contentAlignment = Alignment.Center,
                    ) { Text(if (isFavorite) "♥" else "♡", color = Color.White, style = MaterialTheme.typography.titleLarge) }
                    Spacer(Modifier.width(KcpSpacing.sm))
                }
                VideoQualityControl(
                    qualities = state.availableQualities,
                    selectedQuality = state.selectedQuality,
                    pickerVisible = state.qualityPickerVisible,
                    onOpenPicker = controller::openQualityPicker,
                    onDismissPicker = controller::dismissQualityPicker,
                    onQualitySelected = controller::selectQuality,
                    tint = Color.White,
                )
            }
            Box(Modifier.align(Alignment.Center).size(104.dp).clip(CircleShape).background(Color.Black.copy(alpha = .24f)), contentAlignment = Alignment.Center) {
                LibraryIcon(if (state.isPlaying) LibraryIconGraphic.Pause else LibraryIconGraphic.Play, Color.White, Modifier.size(44.dp))
            }
            VideoProgress(
                state = state,
                onSeek = controller::seekTo,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = KcpSpacing.xxl, vertical = KcpSpacing.lg),
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun VideoFrame(
    video: VideoDetail,
    state: VideoPlaybackUiState,
    onToggle: () -> Unit,
    onOpenQualityPicker: () -> Unit,
    onDismissQualityPicker: () -> Unit,
    onQualitySelected: (VideoQuality) -> Unit,
    onSeek: (Long) -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier,
) {
    Box(modifier.clip(RoundedCornerShape(KcpRadii.lg)).background(Color(0xFF18334B)).clickable(onClick = onToggle)) {
        CinematicVideoArtwork(video, Modifier.matchParentSize())
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(96.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .78f)))))
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.md), verticalAlignment = Alignment.CenterVertically) {
            LibraryIcon(if (state.isPlaying) LibraryIconGraphic.Pause else LibraryIconGraphic.Play, Color.White, Modifier.size(28.dp))
            Spacer(Modifier.width(KcpSpacing.lg))
            VideoProgress(state, onSeek, Modifier.weight(1f), Color.White)
            Spacer(Modifier.width(KcpSpacing.lg))
            VideoQualityControl(
                qualities = state.availableQualities,
                selectedQuality = state.selectedQuality,
                pickerVisible = state.qualityPickerVisible,
                onOpenPicker = onOpenQualityPicker,
                onDismissPicker = onDismissQualityPicker,
                onQualitySelected = onQualitySelected,
                tint = Color.White,
            )
            if (state.availableQualities.isNotEmpty()) Spacer(Modifier.width(KcpSpacing.sm))
            Box(Modifier.size(48.dp).clickable(onClick = onFullscreen), contentAlignment = Alignment.Center) { Text("⛶", color = Color.White, style = MaterialTheme.typography.headlineMedium) }
        }
    }
}

@Composable
private fun VideoQualityControl(
    qualities: List<VideoQuality>,
    selectedQuality: VideoQuality?,
    pickerVisible: Boolean,
    onOpenPicker: () -> Unit,
    onDismissPicker: () -> Unit,
    onQualitySelected: (VideoQuality) -> Unit,
    tint: Color,
) {
    val contract = videoQualityPickerContract(qualities, selectedQuality)
    if (contract.mode == VideoQualityControlMode.Hidden) return
    val selected = requireNotNull(contract.selectedQuality)
    Box {
        val interaction = if (contract.mode == VideoQualityControlMode.Selectable) {
            Modifier.clickable(onClick = onOpenPicker)
        } else {
            Modifier
        }
        Box(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(KcpRadii.md))
                .background(Color.White.copy(alpha = .12f))
                .then(interaction)
                .padding(horizontal = KcpSpacing.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text(selected.label, color = tint, style = MaterialTheme.typography.bodyMedium)
        }
        DropdownMenu(
            expanded = pickerVisible && contract.mode == VideoQualityControlMode.Selectable,
            onDismissRequest = onDismissPicker,
        ) {
            Text(
                "当前清晰度",
                modifier = Modifier.padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.xs),
                style = MaterialTheme.typography.labelMedium,
                color = KcpTheme.colors.textSecondary,
            )
            contract.options.asReversed().forEach { quality ->
                DropdownMenuItem(
                    text = { Text(if (quality == selected) "✓ ${quality.label}" else "  ${quality.label}") },
                    onClick = {
                        onQualitySelected(quality)
                    },
                )
            }
        }
    }
}

@Composable
private fun CinematicVideoArtwork(video: VideoDetail, modifier: Modifier) {
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFFBFD6E7), Color(0xFFF0BEA4), Color(0xFF284D68))))
        drawCircle(Color(0xFFFFE7C8).copy(alpha = .72f), size.minDimension * .09f, Offset(size.width * .78f, size.height * .22f))
        repeat(10) { index ->
            val x = size.width * (.05f + index * .1f)
            val h = size.height * (.12f + (index % 4) * .04f)
            drawRect(Color(0xFF17304A).copy(alpha = .75f), Offset(x, size.height * .64f - h), androidx.compose.ui.geometry.Size(size.width * .065f, h))
        }
        drawCircle(Color(0xFF172638).copy(alpha = .88f), size.minDimension * .18f, Offset(size.width * .48f, size.height * .46f))
        drawRect(Color(0xFF172638).copy(alpha = .88f), Offset(size.width * .39f, size.height * .48f), androidx.compose.ui.geometry.Size(size.width * .18f, size.height * .36f))
    }
}

@Composable
private fun VideoProgress(
    state: VideoPlaybackUiState,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
    tint: Color,
) {
    val duration = state.durationMs.coerceAtLeast(0L)
    val sliderMaximum = duration.coerceAtLeast(1L).toFloat()
    val accent = KcpTheme.colors.accent
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(formatVideoPlaybackTime(state.positionMs), color = tint, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(KcpSpacing.sm))
        Slider(
            value = state.positionMs.coerceIn(0L, duration).toFloat(),
            onValueChange = { onSeek(it.toLong()) },
            valueRange = 0f..sliderMaximum,
            enabled = duration > 0L,
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = "视频播放进度" },
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = accent,
                inactiveTrackColor = tint.copy(alpha = .35f),
            ),
        )
        Spacer(Modifier.width(KcpSpacing.sm))
        Text(formatLibraryDuration(duration), color = tint, style = MaterialTheme.typography.bodyMedium)
    }
}
