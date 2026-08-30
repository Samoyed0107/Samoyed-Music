package com.kugouconcept.pad.feature.entitydetail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.*
import com.kugouconcept.pad.feature.library.components.*
import kotlinx.coroutines.delay

@Composable
fun SingleVideoPlaybackScreen(
    video: VideoDetail,
    controller: FakeVideoPlaybackController,
    onBack: () -> Unit,
    onFullscreen: (String) -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(video.id) { controller.prepare(video) }
    val state = controller.state
    var notice by remember { mutableStateOf<String?>(null) }
    KcpPage(modifier, KcpContentLane.Default) {
        DetailAtmosphere(Modifier.matchParentSize())
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.sm)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack, glass = false)
                LibraryCircleAction(LibraryIconGraphic.More, "视频更多操作", { notice = "暂无更多可用操作" }, glass = false)
            }
            Spacer(Modifier.height(KcpSpacing.xs))
            VideoFrame(
                video = video,
                state = state,
                onToggle = controller::togglePlayPause,
                onFullscreen = { onFullscreen(video.id) },
                modifier = Modifier.fillMaxWidth().weight(1f).heightIn(min = 300.dp),
            )
            Spacer(Modifier.height(KcpSpacing.lg))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                EntityArtwork(video.artworkIdentity, video.title, 76.dp)
                Spacer(Modifier.width(KcpSpacing.lg))
                Column(Modifier.weight(1f)) {
                    Text("${video.title}  MV", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                    Text("${video.artist}  ›", style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textSecondary)
                    Text("专辑 · ${video.album}", style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
                    DetailNotice(notice)
                }
                DetailAction(
                    if (isFavorite) "已收藏" else "收藏",
                    LibraryIconGraphic.EmptyCollection,
                    onFavoriteToggle,
                    isFavorite,
                )
                Spacer(Modifier.width(KcpSpacing.md))
                DetailAction("分享", LibraryIconGraphic.Share, { notice = "分享面板准备就绪" })
            }
        }
    }
}

@Composable
fun FullscreenVideoPlaybackScreen(
    video: VideoDetail,
    controller: FakeVideoPlaybackController,
    onBack: () -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(video.id) { controller.prepare(video); controller.showControls() }
    val state = controller.state
    LaunchedEffect(state.videoId, state.controlsVisible, state.isPlaying) {
        if (state.controlsVisible && state.isPlaying) {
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
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = .12f)).clickable(onClick = onFavoriteToggle),
                    contentAlignment = Alignment.Center,
                ) { Text(if (isFavorite) "♥" else "♡", color = Color.White, style = MaterialTheme.typography.titleLarge) }
                Spacer(Modifier.width(KcpSpacing.sm))
                Box(Modifier.height(48.dp).clip(RoundedCornerShape(KcpRadii.md)).background(Color.White.copy(alpha = .12f)).padding(horizontal = KcpSpacing.md), contentAlignment = Alignment.Center) { Text("1080P", color = Color.White, style = MaterialTheme.typography.titleMedium) }
            }
            Box(Modifier.align(Alignment.Center).size(104.dp).clip(CircleShape).background(Color.Black.copy(alpha = .24f)), contentAlignment = Alignment.Center) {
                LibraryIcon(if (state.isPlaying) LibraryIconGraphic.Pause else LibraryIconGraphic.Play, Color.White, Modifier.size(44.dp))
            }
            VideoProgress(video, state, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = KcpSpacing.xxl, vertical = KcpSpacing.lg), Color.White)
        }
    }
}

@Composable
private fun VideoFrame(
    video: VideoDetail,
    state: VideoPlaybackUiState,
    onToggle: () -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier,
) {
    Box(modifier.clip(RoundedCornerShape(KcpRadii.lg)).background(Color(0xFF18334B)).clickable(onClick = onToggle)) {
        CinematicVideoArtwork(video, Modifier.matchParentSize())
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(96.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .78f)))))
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.md), verticalAlignment = Alignment.CenterVertically) {
            LibraryIcon(if (state.isPlaying) LibraryIconGraphic.Pause else LibraryIconGraphic.Play, Color.White, Modifier.size(28.dp))
            Spacer(Modifier.width(KcpSpacing.lg))
            VideoProgress(video, state, Modifier.weight(1f), Color.White)
            Spacer(Modifier.width(KcpSpacing.lg))
            Box(Modifier.size(48.dp).clickable(onClick = onFullscreen), contentAlignment = Alignment.Center) { Text("⛶", color = Color.White, style = MaterialTheme.typography.headlineMedium) }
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
private fun VideoProgress(video: VideoDetail, state: VideoPlaybackUiState, modifier: Modifier, tint: Color) {
    val progress = if (video.durationMs > 0) state.positionMs.toFloat() / video.durationMs else 0f
    val accent = KcpTheme.colors.accent
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(formatLibraryDuration(state.positionMs), color = tint, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(KcpSpacing.sm))
        Canvas(Modifier.weight(1f).height(14.dp)) {
            val y = size.height / 2f
            drawLine(tint.copy(alpha = .35f), Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
            drawLine(accent, Offset(0f, y), Offset(size.width * progress.coerceIn(0f, 1f), y), 4.dp.toPx())
            drawCircle(Color.White, 7.dp.toPx(), Offset(size.width * progress.coerceIn(0f, 1f), y))
        }
        Spacer(Modifier.width(KcpSpacing.sm))
        Text(formatLibraryDuration(video.durationMs), color = tint, style = MaterialTheme.typography.bodyMedium)
    }
}
