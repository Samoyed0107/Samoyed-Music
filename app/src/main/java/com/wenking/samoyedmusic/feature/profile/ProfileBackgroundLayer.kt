package com.wenking.samoyedmusic.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage

/** Shared decorative image for P1 My and P2 Profile; parent provides default background and clip. */
internal fun preferredProfileBackgroundUrl(backgroundUrl: String?, staticBackgroundUrl: String?): String? {
    val background = backgroundUrl?.trim()?.ifEmpty { null }
    val still = staticBackgroundUrl?.trim()?.ifEmpty { null }
    // This app's Coil pipeline does not currently declare the animated GIF decoder.
    return if (background?.substringBefore('?')?.endsWith(".gif", ignoreCase = true) == true && still != null) {
        still
    } else {
        background ?: still
    }
}

@Composable
internal fun ProfileBackgroundLayer(
    backgroundUrl: String?,
    staticBackgroundUrl: String?,
    scrimColor: Color,
    modifier: Modifier = Modifier,
) {
    val background = backgroundUrl?.trim()?.ifEmpty { null }
    val still = staticBackgroundUrl?.trim()?.ifEmpty { null }
    val primary = preferredProfileBackgroundUrl(background, still)
    val backup = still?.takeIf { it != primary }
    var useBackup by remember(primary, backup) { mutableStateOf(false) }
    var loaded by remember(primary, backup) { mutableStateOf(false) }
    val currentUrl = if (useBackup) backup else primary
    if (currentUrl != null) {
        AsyncImage(
            model = currentUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
            onSuccess = { loaded = true },
            onError = {
                loaded = false
                if (!useBackup && backup != null) useBackup = true
            },
        )
        if (loaded) Box(modifier = modifier.background(scrimColor))
    }
}
