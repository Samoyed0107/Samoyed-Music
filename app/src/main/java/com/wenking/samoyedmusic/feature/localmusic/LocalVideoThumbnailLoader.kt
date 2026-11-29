package com.wenking.samoyedmusic.feature.localmusic

import android.os.CancellationSignal
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.loadMediaStoreVideoThumbnail
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/** Decodes a local video thumbnail for [contentUri], returning null if unavailable. */
internal fun interface LocalVideoThumbnailLoader {
    fun load(
        contentUri: String,
        widthPx: Int,
        heightPx: Int,
        cancellationSignal: CancellationSignal,
    ): ImageBitmap?
}

/** Bounded in-memory cache of decoded local video thumbnails keyed by contentUri. */
internal class LocalVideoThumbnailCache(maxEntries: Int = 40) {
    private val cache = object : LruCache<String, ImageBitmap>(maxEntries) {}

    @Synchronized
    fun get(contentUri: String): ImageBitmap? = cache.get(contentUri)

    @Synchronized
    fun put(contentUri: String, bitmap: ImageBitmap) {
        cache.put(contentUri, bitmap)
    }

    @Synchronized
    fun clear() {
        cache.evictAll()
    }
}

private val SharedLocalVideoThumbnailCache = LocalVideoThumbnailCache()

internal val LocalVideoThumbnailLoaderProvider = staticCompositionLocalOf<LocalVideoThumbnailLoader?> { null }
internal val LocalVideoThumbnailCacheProvider = staticCompositionLocalOf { SharedLocalVideoThumbnailCache }

@Composable
internal fun rememberLocalVideoThumbnail(
    contentUri: String,
    widthPx: Int = 480,
    heightPx: Int = 270,
): ImageBitmap? {
    if (contentUri.isBlank()) return null
    val context = LocalContext.current.applicationContext
    val overrideLoader = LocalVideoThumbnailLoaderProvider.current
    val cache = LocalVideoThumbnailCacheProvider.current
    val loader = remember(context, overrideLoader) {
        overrideLoader ?: LocalVideoThumbnailLoader { uri, width, height, signal ->
            loadMediaStoreVideoThumbnail(context, uri, width, height, signal)?.asImageBitmap()
        }
    }
    val cached = cache.get(contentUri)
    if (cached != null) return cached

    val loadedState by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = contentUri,
        key2 = cache,
        key3 = loader,
    ) {
        cache.get(contentUri)?.let { hit ->
            value = hit
            return@produceState
        }
        val signal = CancellationSignal()
        val cancellationHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) signal.cancel()
        }
        try {
            val loaded = withContext(Dispatchers.IO) {
                loadThumbnailSafely(loader, contentUri, widthPx, heightPx, signal)
            }
            if (loaded != null) {
                cache.put(contentUri, loaded)
            }
            value = loaded
        } finally {
            cancellationHandle?.dispose()
        }
    }
    return loadedState
}

internal fun loadThumbnailSafely(
    loader: LocalVideoThumbnailLoader,
    contentUri: String,
    widthPx: Int,
    heightPx: Int,
    cancellationSignal: CancellationSignal = CancellationSignal(),
): ImageBitmap? = try {
    loader.load(contentUri, widthPx, heightPx, cancellationSignal)
} catch (ce: CancellationException) {
    throw ce
} catch (_: SecurityException) {
    null
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
} catch (_: RuntimeException) {
    null
}
