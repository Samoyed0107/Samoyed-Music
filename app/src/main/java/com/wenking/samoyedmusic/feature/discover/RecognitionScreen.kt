package com.wenking.samoyedmusic.feature.discover

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import kotlinx.coroutines.delay

private const val RECOGNITION_STAGE_DELAY_MS = 850L

@Composable
fun RecognitionScreen(
    onBack: () -> Unit,
    onMatchedSong: (RecognitionMatch) -> Unit,
    onMatchedArtist: (ArtistRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    var state by remember { mutableStateOf<RecognitionUiState>(RecognitionUiState.Idle) }
    val dispatch: (RecognitionEvent) -> Unit = { event ->
        state = reduceRecognitionState(state, event)
    }
    LaunchedEffect(state) {
        deterministicRecognitionAdvance(
            state = state,
            match = FakeDiscoverData.recognitionMatch,
        )?.let { event ->
            delay(RECOGNITION_STAGE_DELAY_MS)
            dispatch(event)
        }
    }

    KcpPage(modifier = modifier, contentLane = KcpContentLane.Editorial) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(64.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
                Text(
                    text = "听歌识曲",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = RECOGNITION_DEMO_DISCLOSURE,
                    modifier = Modifier
                        .clip(RoundedCornerShape(KcpRadii.pill))
                        .background(KcpTheme.colors.glassSubtle)
                        .padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.xs),
                    style = MaterialTheme.typography.labelMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                RecognitionStateContent(
                    state = state,
                    dispatch = dispatch,
                    onMatchedSong = onMatchedSong,
                    onMatchedArtist = onMatchedArtist,
                )
            }
        }
    }
}

@Composable
private fun RecognitionStateContent(
    state: RecognitionUiState,
    dispatch: (RecognitionEvent) -> Unit,
    onMatchedSong: (RecognitionMatch) -> Unit,
    onMatchedArtist: (ArtistRef) -> Unit,
) {
    Column(
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(KcpSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        RecognitionOrb(
            state = state,
            onStart = { dispatch(RecognitionEvent.Start) },
        )
        Text(
            text = recognitionTitle(state),
            style = MaterialTheme.typography.headlineMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = recognitionMessage(state),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )

        when (state) {
            RecognitionUiState.Idle,
            RecognitionUiState.Listening,
            RecognitionUiState.Matching,
            -> Unit

            is RecognitionUiState.Matched -> RecognitionMatchedActions(
                result = state.result,
                onSong = onMatchedSong,
                onArtist = onMatchedArtist,
                onRetry = { dispatch(RecognitionEvent.Reset) },
            )
            RecognitionUiState.NoMatch,
            is RecognitionUiState.Error,
            RecognitionUiState.PermissionRelated,
            -> Button(onClick = { dispatch(RecognitionEvent.Reset) }) { Text("返回识曲首页") }
        }
    }
}

@Composable
private fun RecognitionMatchedActions(
    result: RecognitionMatch,
    onSong: (RecognitionMatch) -> Unit,
    onArtist: (ArtistRef) -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KcpRadii.lg))
            .background(KcpTheme.colors.glassSubtle)
            .clickable(role = Role.Button) { onSong(result) }
            .semantics {
                role = Role.Button
                contentDescription = "播放${result.song.title}并打开完整播放器"
            }
            .padding(KcpSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(KcpRadii.md))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF86ADD2), Color(0xFFE5C3D0)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text("♪", style = MaterialTheme.typography.headlineMedium, color = Color.White)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
            ) {
                Text(
                    text = result.song.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = result.song.artist,
                    modifier = if (result.artistRef != null) {
                        Modifier
                            .clip(RoundedCornerShape(KcpRadii.sm))
                            .clickable(role = Role.Button) { onArtist(result.artistRef) }
                            .semantics {
                                role = Role.Button
                                contentDescription = "打开歌手${result.song.artist}"
                            }
                            .padding(vertical = KcpSpacing.xs)
                    } else {
                        Modifier
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (result.artistRef != null) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
                )
            }
            Button(onClick = { onSong(result) }) { Text("播放") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
            OutlinedButton(onClick = onRetry) { Text("重新识别") }
        }
    }
}

@Composable
private fun RecognitionOrb(
    state: RecognitionUiState,
    onStart: () -> Unit,
) {
    val active = state == RecognitionUiState.Listening || state == RecognitionUiState.Matching
    val accent = KcpTheme.colors.accent
    val startInteraction = if (state == RecognitionUiState.Idle) {
        Modifier
            .clickable(role = Role.Button, onClick = onStart)
            .semantics {
                role = Role.Button
                contentDescription = RECOGNITION_ORB_START_DESCRIPTION
            }
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .size(176.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    if (active) {
                        listOf(Color(0xFFDCEBFF), Color(0xFFCAD8FF), Color(0xFFF7F9FF))
                    } else {
                        listOf(Color.White, Color(0xFFE9F1FF), Color(0xFFF8F9FE))
                    },
                ),
            )
            .then(startInteraction),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(72.dp)) {
            val stroke = 4.dp.toPx()
            drawRoundRect(
                color = accent,
                topLeft = Offset(size.width * .34f, size.height * .12f),
                size = androidx.compose.ui.geometry.Size(size.width * .32f, size.height * .48f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width * .16f),
                style = Stroke(stroke),
            )
            drawArc(
                color = accent,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(size.width * .22f, size.height * .34f),
                size = androidx.compose.ui.geometry.Size(size.width * .56f, size.height * .38f),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            drawLine(
                color = accent,
                start = Offset(size.width * .5f, size.height * .72f),
                end = Offset(size.width * .5f, size.height * .88f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = accent,
                start = Offset(size.width * .36f, size.height * .88f),
                end = Offset(size.width * .64f, size.height * .88f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

internal fun recognitionTitle(state: RecognitionUiState): String = when (state) {
    RecognitionUiState.Idle -> "识别身边正在播放的音乐"
    RecognitionUiState.Listening -> "正在聆听"
    RecognitionUiState.Matching -> "正在匹配"
    is RecognitionUiState.Matched -> "识别成功"
    RecognitionUiState.NoMatch -> "暂未识别到歌曲"
    is RecognitionUiState.Error -> "识别遇到问题"
    RecognitionUiState.PermissionRelated -> "麦克风权限说明"
}

internal fun recognitionMessage(state: RecognitionUiState): String = when (state) {
    RecognitionUiState.Idle -> "让设备靠近声源，保持环境安静"
    RecognitionUiState.Listening -> "请保持声源清晰"
    RecognitionUiState.Matching -> "正在从演示内容中查找结果"
    is RecognitionUiState.Matched -> "已匹配到歌曲与歌手信息"
    RecognitionUiState.NoMatch -> "换一个清晰片段后再试一次"
    is RecognitionUiState.Error -> state.message
    RecognitionUiState.PermissionRelated -> "识曲通常需要麦克风权限；演示模式不会采集或上传音频"
}
