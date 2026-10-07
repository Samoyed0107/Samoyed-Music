package com.wenking.samoyedmusic.feature.discover

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.recognition.AndroidRecognitionAudioSource
import com.wenking.samoyedmusic.feature.recognition.RecognitionCanonicalMapper
import com.wenking.samoyedmusic.feature.recognition.RecognitionRepository
import com.wenking.samoyedmusic.feature.recognition.RecognitionResolvedMatch
import com.wenking.samoyedmusic.feature.recognition.RecognitionState
import com.wenking.samoyedmusic.feature.recognition.RecognitionStateOwner

@Composable
internal fun RecognitionScreen(
    onBack: () -> Unit,
    backendPreferenceState: KugouBackendPreferenceState,
    onPauseCanonicalAudio: () -> Unit,
    onMatchedSong: (RecognitionResolvedMatch) -> Unit,
    onMatchedArtist: (ArtistRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val owner = remember(context.applicationContext, scope) {
        RecognitionStateOwner(
            repository = RecognitionRepository(
                audioSource = AndroidRecognitionAudioSource(context.applicationContext),
                mapper = RecognitionCanonicalMapper(),
            ),
            scope = scope,
        )
    }
    val state = owner.states.collectAsState().value
    val pendingPermissionGate = remember { RecognitionPendingPermissionGate() }
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        completeRecognitionPermissionRequest(
            granted = granted,
            pendingPermissionGate = pendingPermissionGate,
            onCapture = owner::start,
            onDenied = owner::permissionDenied,
        )
    }
    val startRecognition: () -> Unit = {
        val requestedBackend = backendPreferenceState.backend
        beginRecognitionStart(
            requestedBackend = requestedBackend,
            permissionGranted =
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED,
            pendingPermissionGate = pendingPermissionGate,
            onPauseCanonicalAudio = onPauseCanonicalAudio,
            onCapture = owner::start,
            onPermissionRequired = {
                microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
        )
    }
    DisposableEffect(lifecycleOwner, owner, pendingPermissionGate) {
        val observer = LifecycleEventObserver { _, event ->
            handleRecognitionLifecycleEvent(
                event = event,
                onInvalidatePendingPermission = pendingPermissionGate::invalidate,
                onStopActiveRecognition = owner::cancelActive,
            )
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            pendingPermissionGate.invalidate()
            owner.cancelActive()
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
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                RecognitionStateContent(
                    state = state,
                    onStart = startRecognition,
                    onCancel = owner::cancel,
                    onReset = owner::reset,
                    onMatchedSong = onMatchedSong,
                    onMatchedArtist = onMatchedArtist,
                )
            }
        }
    }
}

internal class RecognitionPendingPermissionGate {
    private data class PendingAuthority(
        val token: Long,
        val requestedBackend: KugouBackend,
    )

    private var nextToken: Long = 0L
    private var inFlightToken: Long? = null
    private var activeAuthority: PendingAuthority? = null

    internal val hasUnresolvedRequest: Boolean
        get() = inFlightToken != null

    internal val requestedBackend: KugouBackend?
        get() = activeAuthority?.requestedBackend

    fun begin(requestedBackend: KugouBackend): Boolean {
        if (inFlightToken != null) return false
        check(nextToken != Long.MAX_VALUE) { "Recognition permission token exhausted." }
        nextToken += 1L
        inFlightToken = nextToken
        activeAuthority = PendingAuthority(nextToken, requestedBackend)
        return true
    }

    fun invalidate() {
        activeAuthority = null
    }

    fun complete(): KugouBackend? {
        val completingToken = inFlightToken ?: return null
        inFlightToken = null
        val authority = activeAuthority
        activeAuthority = null
        return authority
            ?.takeIf { it.token == completingToken }
            ?.requestedBackend
    }
}

internal fun beginRecognitionStart(
    requestedBackend: KugouBackend,
    permissionGranted: Boolean,
    pendingPermissionGate: RecognitionPendingPermissionGate,
    onPauseCanonicalAudio: () -> Unit,
    onCapture: (KugouBackend) -> Unit,
    onPermissionRequired: (KugouBackend) -> Unit,
) {
    if (pendingPermissionGate.hasUnresolvedRequest) return
    onPauseCanonicalAudio()
    if (permissionGranted) {
        onCapture(requestedBackend)
    } else if (pendingPermissionGate.begin(requestedBackend)) {
        onPermissionRequired(requestedBackend)
    }
}

internal fun completeRecognitionPermissionRequest(
    granted: Boolean,
    pendingPermissionGate: RecognitionPendingPermissionGate,
    onCapture: (KugouBackend) -> Unit,
    onDenied: () -> Unit,
) {
    val requestedBackend = pendingPermissionGate.complete() ?: return
    if (granted) onCapture(requestedBackend) else onDenied()
}

internal fun handleRecognitionLifecycleEvent(
    event: Lifecycle.Event,
    onInvalidatePendingPermission: () -> Unit,
    onStopActiveRecognition: () -> Unit,
) {
    if (event == Lifecycle.Event.ON_STOP) {
        onInvalidatePendingPermission()
        onStopActiveRecognition()
    }
}

@Composable
private fun RecognitionStateContent(
    state: RecognitionState,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onReset: () -> Unit,
    onMatchedSong: (RecognitionResolvedMatch) -> Unit,
    onMatchedArtist: (ArtistRef) -> Unit,
) {
    Column(
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(KcpSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        RecognitionOrb(
            state = state,
            onStart = onStart,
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
            RecognitionState.Idle -> Unit
            RecognitionState.Capturing,
            RecognitionState.Matching,
            -> OutlinedButton(onClick = onCancel) { Text("停止识曲") }

            is RecognitionState.Matched -> {
                state.matches.firstOrNull()?.let { match ->
                    RecognitionMatchedActions(
                        result = match,
                        onSong = onMatchedSong,
                        onArtist = onMatchedArtist,
                        onRetry = onReset,
                    )
                }
            }
            RecognitionState.NoMatch,
            RecognitionState.PermissionDenied,
            RecognitionState.AudioUnavailable,
            RecognitionState.NetworkFailure,
            is RecognitionState.ProviderFailure,
            RecognitionState.TimedOut,
            RecognitionState.Cancelled,
            -> Button(onClick = onReset) { Text("返回识曲首页") }
        }
    }
}

@Composable
private fun RecognitionMatchedActions(
    result: RecognitionResolvedMatch,
    onSong: (RecognitionResolvedMatch) -> Unit,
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
                    modifier = if (result.song.artistRef != null) {
                        Modifier
                            .clip(RoundedCornerShape(KcpRadii.sm))
                            .clickable(role = Role.Button) { onArtist(result.song.artistRef) }
                            .semantics {
                                role = Role.Button
                                contentDescription = "打开歌手${result.song.artist}"
                            }
                            .padding(vertical = KcpSpacing.xs)
                    } else {
                        Modifier
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (result.song.artistRef != null) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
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
    state: RecognitionState,
    onStart: () -> Unit,
) {
    val active = state == RecognitionState.Capturing || state == RecognitionState.Matching
    val accent = KcpTheme.colors.accent
    val startInteraction = if (state == RecognitionState.Idle) {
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

internal fun recognitionTitle(state: RecognitionState): String = when (state) {
    RecognitionState.Idle -> "识别身边正在播放的音乐"
    RecognitionState.Capturing -> "正在聆听"
    RecognitionState.Matching -> "正在匹配"
    is RecognitionState.Matched -> "识别成功"
    RecognitionState.NoMatch -> "暂未识别到歌曲"
    RecognitionState.PermissionDenied -> "需要麦克风权限"
    RecognitionState.AudioUnavailable -> "无法使用麦克风"
    RecognitionState.NetworkFailure -> "网络连接失败"
    is RecognitionState.ProviderFailure -> "识别服务暂时不可用"
    RecognitionState.TimedOut -> "识别超时"
    RecognitionState.Cancelled -> "识曲已停止"
}

internal fun recognitionMessage(state: RecognitionState): String = when (state) {
    RecognitionState.Idle -> "让设备靠近声源，保持环境安静"
    RecognitionState.Capturing -> "请保持声源清晰"
    RecognitionState.Matching -> "正在识别采集到的音乐片段"
    is RecognitionState.Matched -> "已匹配到歌曲信息"
    RecognitionState.NoMatch -> "换一个清晰片段后再试一次"
    RecognitionState.PermissionDenied -> "听歌识曲需要麦克风权限；授权后才能采集音频进行识别"
    RecognitionState.AudioUnavailable -> "当前无法初始化麦克风，请检查系统录音状态后重试"
    RecognitionState.NetworkFailure -> "网络连接失败，请检查网络后重试"
    is RecognitionState.ProviderFailure -> state.message?.takeIf(String::isNotBlank) ?: "识别服务暂时不可用，请稍后重试"
    RecognitionState.TimedOut -> "本次识别没有在限定时间内完成，请重试"
    RecognitionState.Cancelled -> "本次识曲已取消"
}
