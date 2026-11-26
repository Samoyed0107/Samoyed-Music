package com.wenking.samoyedmusic.feature.player.motion

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalPlayerMotion = staticCompositionLocalOf<PlayerMotion?> { null }
internal val LocalPlayerMotionTarget = staticCompositionLocalOf { false }

/** Existing UI drawing and boundary frame copies only; no second composition, playback state or media session. */
internal class PlayerMotion(
    val state: PlayerMotionState,
    val background: GraphicsLayer,
    val full: GraphicsLayer,
    val mini: GraphicsLayer,
    val miniArt: GraphicsLayer,
    val fullArt: GraphicsLayer,
    private val scope: CoroutineScope,
) {
    var fullFrameReady by mutableStateOf(false)
    var miniFrameReady by mutableStateOf(false)
    var miniImage by mutableStateOf<ImageBitmap?>(null)
        private set
    var miniArtImage by mutableStateOf<ImageBitmap?>(null)
        private set
    var miniArtImageIdentity by mutableStateOf<String?>(null)
        private set
    var miniArtIdentity by mutableStateOf<String?>(null)
    var fullArtIdentity by mutableStateOf<String?>(null)
    var fullImageIdentity by mutableStateOf<String?>(null)
    var fullArtNeedsImage by mutableStateOf(false)
    var backgroundImage by mutableStateOf<ImageBitmap?>(null)
        private set
    var fullImage by mutableStateOf<ImageBitmap?>(null)
        private set
    private var backgroundCapture = 0
    private var fullCapture = 0
    var miniRadius = 8.dp
    var fullRadius = 20.dp
    var apple by mutableStateOf(false)

    fun open() {
        if (state.target == 1f) return
        if (!state.active) {
            fullFrameReady = false
            fullArtIdentity = null
            fullImageIdentity = null
            state.fullArtwork = null
        }
        state.open()
        val version = ++backgroundCapture
        val window = state.window
        miniImage = null
        miniArtImage = null
        miniArtImageIdentity = miniArtIdentity
        // Start all copies while the Mini and its recorded drawing nodes still exist.
        // The caller submits navigation without waiting for the captures.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val image = snapshot(background)
            if (version == backgroundCapture && state.window == window) backgroundImage = image
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val image = snapshot(mini)
            if (version == backgroundCapture && state.window == window) miniImage = image
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val image = snapshot(miniArt)
            if (version == backgroundCapture && state.window == window) miniArtImage = image
        }
    }

    fun captureFullFrame() {
        if (!fullFrameReady) return
        val version = ++fullCapture
        val window = state.window
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val image = snapshot(full)
            if (version == fullCapture && state.window == window) fullImage = image
        }
    }

    fun clearSnapshots() {
        backgroundCapture++
        fullCapture++
        backgroundImage = null
        fullImage = null
        miniImage = null
        miniArtImage = null
        miniArtImageIdentity = null
    }

    private suspend fun snapshot(layer: GraphicsLayer): ImageBitmap? = try {
        if (layer.size.width > 0 && layer.size.height > 0) layer.toImageBitmap() else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { null }
}

@Composable
internal fun rememberPlayerMotion(full: Boolean, immersive: Boolean, miniAllowed: Boolean): PlayerMotion {
    val state = remember { PlayerMotionState() }
    val background = rememberGraphicsLayer()
    val fullLayer = rememberGraphicsLayer()
    val mini = rememberGraphicsLayer()
    val miniArt = rememberGraphicsLayer()
    val fullArt = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val motion = remember { PlayerMotion(state, background, fullLayer, mini, miniArt, fullArt, scope) }
    LaunchedEffect(full, immersive, miniAllowed) { state.routeChanged(full, immersive, miniAllowed) }
    LaunchedEffect(full, immersive, state.active) {
        if (!full && !immersive && !state.active) motion.clearSnapshots()
    }
    LaunchedEffect(state.epoch, state.ready, motion.fullFrameReady) {
        if (!state.active || state.dragging) return@LaunchedEffect
        val version = state.epoch
        if (!state.ready || !motion.fullFrameReady) {
            // Layout can arrive one frame after navigation. Navigation itself never waits for this.
            delay(120)
            if (version == state.epoch && (!state.ready || !motion.fullFrameReady)) state.snapToRoute()
            return@LaunchedEffect
        }
        animate(state.progress, state.target, animationSpec = tween(320, easing = FastOutSlowInEasing)) { value, _ ->
            state.advance(version, value)
        }
        state.finish(version)
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                state.snapToRoute()
                motion.clearSnapshots()
                state.miniBounds = null
                state.miniArtwork = null
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return motion
}

/** Capture before this Nav entry leaves RESUMED, including system Back, without delaying the pop. */
@Composable
internal fun PlayerMotionDestination(content: @Composable () -> Unit) {
    val motion = LocalPlayerMotion.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, motion) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) motion?.captureFullFrame()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    CompositionLocalProvider(LocalPlayerMotionTarget provides true, content = content)
}

/** Records exactly one live Scaffold, then lets a temporary visual layer present the player during morph. */
@Composable
internal fun PlayerMotionScene(
    motion: PlayerMotion,
    full: Boolean,
    immersive: Boolean,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalPlayerMotion provides motion) {
        Box(
            Modifier.fillMaxSize()
                .onGloballyPositioned {
                    val bounds = it.boundsInWindow()
                    if (motion.state.window != null && motion.state.window != bounds) motion.clearSnapshots()
                    motion.state.updateWindow(bounds)
                }
                .drawWithContent {
                    when {
                        full -> {
                            motion.full.record { this@drawWithContent.drawContent() }
                            motion.fullFrameReady = true
                            if (!motion.state.active) drawLayer(motion.full)
                        }
                        immersive -> drawContent()
                        motion.state.active -> drawContent()
                        else -> {
                            motion.background.record { this@drawWithContent.drawContent() }
                            drawLayer(motion.background)
                        }
                    }
                },
        ) { content() }
    }
}

@Composable
internal fun Modifier.miniMotionCard(): Modifier {
    val motion = LocalPlayerMotion.current ?: return this
    DisposableEffect(motion) {
        onDispose { motion.miniFrameReady = false }
    }
    return onGloballyPositioned { motion.state.miniBounds = it.boundsInWindow() }
        .drawWithContent {
            motion.mini.record { this@drawWithContent.drawContent() }
            motion.miniFrameReady = true
            drawLayer(motion.mini)
        }
}

@Composable
internal fun Modifier.playerMotionArtwork(identity: String, radius: Dp, mini: Boolean = false, needsImage: Boolean = false): Modifier {
    val motion = LocalPlayerMotion.current ?: return this
    if (!mini && !LocalPlayerMotionTarget.current) return this
    val layer = if (mini) motion.miniArt else motion.fullArt
    return onGloballyPositioned {
        if (mini) {
            motion.state.miniArtwork = it.boundsInWindow()
            motion.miniRadius = radius
        } else {
            motion.state.fullArtwork = it.boundsInWindow()
            motion.fullRadius = radius
            motion.fullArtNeedsImage = needsImage
        }
    }.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        if (mini) motion.miniArtIdentity = identity else motion.fullArtIdentity = identity
        drawLayer(layer)
    }
}

/** No pointer/semantics owner: only the existing destination handles controls, gestures and Back. */
@Composable
internal fun PlayerMorphOverlay(motion: PlayerMotion, fullRoute: Boolean, artworkIdentity: String, apple: Boolean) {
    SideEffect { if (fullRoute) motion.apple = apple }
    if (!motion.state.active) return
    val shellColor = if (motion.apple) Color(0xFF21363D) else Color(0xFFEEF4FB)
    val paint = remember { Paint() }
    Canvas(Modifier.fillMaxSize()) {
        val state = motion.state
        val window = state.window ?: return@Canvas
        val origin = -window.topLeft
        val shell = (state.containerBounds ?: state.miniBounds)?.translate(origin) ?: return@Canvas
        val backdrop = motion.backgroundImage
        if (backdrop != null) drawImage(backdrop)
        else if (motion.background.size.width > 0 && motion.background.size.height > 0) drawLayer(motion.background)
        val radius = 14.dp.toPx() * (1f - state.progress)
        val shellPath = Path().apply { addRoundRect(RoundRect(shell, CornerRadius(radius))) }
        clipPath(shellPath) {
            drawRect(shellColor, shell.topLeft, shell.size)
            val fullAlpha = ((state.progress - 0.22f) / 0.78f).coerceIn(0f, 1f)
            val targetArt = state.fullArtwork?.translate(origin)
            if (motion.fullFrameReady && targetArt != null) {
                val hole = Path().apply { addRect(targetArt) }
                clipPath(hole, ClipOp.Difference) {
                    withAlpha(fullAlpha, paint) {
                        val frame = motion.fullImage
                        if (!fullRoute && frame != null) drawImage(frame) else drawLayer(motion.full)
                    }
                }
            }
            // Source text/control display list fades early; artwork has a separate single pixel owner.
            val source = state.miniBounds?.translate(origin)
            val sourceArt = state.miniArtwork?.translate(origin)
            if (source != null && sourceArt != null) {
                val hole = Path().apply { addRect(sourceArt) }
                clipPath(hole, ClipOp.Difference) {
                    withAlpha((1f - state.progress / 0.24f).coerceIn(0f, 1f), paint) {
                        withTransform({ translate(source.left, source.top) }) {
                            val frame = motion.miniImage
                            if (motion.miniFrameReady) drawLayer(motion.mini)
                            else if (frame != null && motion.miniArtImageIdentity == artworkIdentity) {
                                drawImage(frame)
                            }
                        }
                    }
                }
            }
            val art = (state.artworkBounds ?: state.miniArtwork)?.translate(origin)
            val layer = when {
                motion.fullArtIdentity == artworkIdentity &&
                    (!motion.fullArtNeedsImage || motion.fullImageIdentity == artworkIdentity) -> motion.fullArt
                motion.miniFrameReady && motion.miniArtIdentity == artworkIdentity -> motion.miniArt
                else -> null
            }
            // A changed occurrence must never fly a stale cover.
            val frame = motion.miniArtImage?.takeIf {
                layer == null && motion.miniArtImageIdentity == artworkIdentity
            }
            val artWidth = frame?.width ?: layer?.size?.width ?: 0
            val artHeight = frame?.height ?: layer?.size?.height ?: 0
            if (art != null && artWidth > 0 && artHeight > 0) {
                val artRadius = motion.miniRadius.toPx() * (1f - state.progress) + motion.fullRadius.toPx() * state.progress
                val artPath = Path().apply { addRoundRect(RoundRect(art, CornerRadius(artRadius))) }
                clipPath(artPath) {
                    withTransform({
                        translate(art.left, art.top)
                        scale(art.width / artWidth, art.height / artHeight, Offset.Zero)
                    }) {
                        if (frame != null) drawImage(frame)
                        else if (layer != null) drawLayer(layer)
                    }
                }
            }
        }
    }
}

private inline fun DrawScope.withAlpha(alpha: Float, paint: Paint, block: DrawScope.() -> Unit) {
    if (alpha <= 0f) return
    paint.alpha = alpha
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(Offset.Zero, size), paint)
    try { block() } finally { canvas.restore() }
}
