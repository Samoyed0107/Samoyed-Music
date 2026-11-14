package com.wenking.samoyedmusic.feature.player.motion

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.request.ImageRequest
import coil3.compose.AsyncImagePainter

/** A decoded Mini image is the synchronous placeholder while Full requests the same artwork at a larger size. */
internal fun playerArtworkRequest(context: Context, model: String?, identity: String): ImageRequest? {
    if (model == null) return null
    val cacheKey = "player-artwork:$identity"
    return ImageRequest.Builder(context).data(model)
        .memoryCacheKey(cacheKey)
        .placeholderMemoryCacheKey(cacheKey)
        .build()
}

@Composable
internal fun rememberPlayerArtworkRequest(model: String?, identity: String): ImageRequest? {
    val context = LocalContext.current
    return remember(context, model, identity) { playerArtworkRequest(context, model, identity) }
}

@Composable
internal fun rememberPlayerArtworkObserver(identity: String): (AsyncImagePainter.State) -> Unit {
    val motion = LocalPlayerMotion.current.takeIf { LocalPlayerMotionTarget.current }
    return remember(motion, identity) {
        { state ->
            if (motion != null) {
                val ready = state is AsyncImagePainter.State.Success ||
                    (state is AsyncImagePainter.State.Loading && state.painter != null)
                motion.fullImageIdentity = identity.takeIf { ready }
            }
        }
    }
}
