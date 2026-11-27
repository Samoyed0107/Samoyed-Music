package com.wenking.samoyedmusic.feature.splash

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.R
import kotlinx.coroutines.delay

/**
 * G00 frozen brand artwork. A short, interruptible visual overlay only;
 * it never owns navigation, login/session restoration or playback state.
 */
@Composable
fun SamoyedBrandSplash(
    onFinished: () -> Unit = {},
) {
    var visible by remember { mutableStateOf(true) }
    val entrance = remember { Animatable(0f) }
    val latestOnFinished by rememberUpdatedState(onFinished)
    LaunchedEffect(Unit) {
        // Frozen 380ms reveal + 240ms hold + 220ms exit; lifecycle replay is gated by MainActivity.
        entrance.animateTo(1f, animationSpec = tween(380, easing = FastOutSlowInEasing))
        delay(240L)
        visible = false
        delay(220L)
        latestOnFinished()
    }
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(animationSpec = tween(durationMillis = 220)),
    ) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.samoyed_splash_lockup),
                contentDescription = "Samoyed Music",
                modifier = Modifier
                    .fillMaxWidth(0.52f)
                    .widthIn(max = 560.dp)
                    .graphicsLayer {
                        alpha = entrance.value
                        scaleX = 0.92f + 0.08f * entrance.value
                        scaleY = 0.92f + 0.08f * entrance.value
                    },
                contentScale = ContentScale.Fit,
            )
        }
    }
}
