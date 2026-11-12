package com.wenking.samoyedmusic.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import android.security.NetworkSecurityPolicy
import android.util.Log
import com.wenking.samoyedmusic.BuildConfig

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
    val preferred = preferredProfileBackgroundUrl(background, still)
    val preferredSource = resolveProfileBackgroundImageSource(preferred)
    val stillSource = resolveProfileBackgroundImageSource(still?.takeIf { it != preferred })
    // An unresolvable primary URL must not prevent a known-valid static fallback.
    // Try the exact same URL over HTTPS only when Android blocks cleartext HTTP.
    // Do not enable global HTTP traffic or invent a CDN endpoint.
    val cleartextPolicy: (String) -> Boolean = { host ->
        NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)
    }
    val rawPrimary = preferredSource.url ?: stillSource.url
    val selectedTransport = chooseProfileBackgroundTransport(rawPrimary, cleartextPolicy)
    val fallbackTransport = chooseProfileBackgroundTransport(
        stillSource.url?.takeIf { it != rawPrimary },
        cleartextPolicy,
    )
    val primary = selectedTransport.url
    val backup = fallbackTransport.url?.takeIf { it != primary }
    var useBackup by remember(primary, backup) { mutableStateOf(false) }
    var loaded by remember(primary, backup) { mutableStateOf(false) }
    val currentUrl = if (useBackup) backup else primary
    LaunchedEffect(preferred, still, primary, backup) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "SamoyedProfileBg",
                "source_kind=" + preferredSource.kind + " static_kind=" + stillSource.kind +
                    " requestable=" + (primary != null) + " fallback_available=" + (backup != null) +
                    " http_allowed=" + selectedTransport.cleartextAllowed +
                    " https_probe=" + selectedTransport.httpsUpgradeAttempted,
            )
        }
    }
    if (currentUrl != null) {
        AsyncImage(
            model = currentUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
            onSuccess = {
                loaded = true
                if (BuildConfig.DEBUG) {
                    Log.d(
                        "SamoyedProfileBg",
                        "image_loaded source=" + if (useBackup) "fallback" else "primary",
                    )
                }
            },
            onError = { state ->
                loaded = false
                if (BuildConfig.DEBUG) {
                    val category = classifyProfileBackgroundLoadFailure(state.result.throwable)
                    Log.d(
                        "SamoyedProfileBg",
                        "image_failed source=" + (if (useBackup) "fallback" else "primary") +
                            " reason=" + category,
                    )
                }
                if (!useBackup && backup != null) useBackup = true
            },
        )
        if (loaded) Box(modifier = modifier.background(scrimColor))
    }
}
