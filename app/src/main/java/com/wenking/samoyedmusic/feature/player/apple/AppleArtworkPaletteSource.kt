package com.wenking.samoyedmusic.feature.player.apple

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.util.LruCache
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Bounded non-durable derived-color cache. The current artwork and URL are the authority. */
private val artworkPalettes = LruCache<String, ApplePalette>(48)

/**
 * Fetches only a tiny decoded image through the app's existing Coil loader.
 * A change to the artwork identity cancels the old request via produceState's keys.
 * Only verified bitmap pixels may replace the deterministic visual fallback.
 */
@Composable
fun rememberAppleArtworkPalette(song: PlaybackPresentation?): ApplePalette {
    val context = LocalContext.current.applicationContext
    val artworkModel = metadataArtworkModel(song?.artworkUrl)
    val artworkKey = metadataArtworkIdentity(song?.artworkSeed.orEmpty(), song?.artworkUrl)
    val fallback = remember(song?.artworkSeed, song?.artworkUrl) { applePaletteFor(song) }
    val palette by produceState(initialValue = fallback, artworkKey, artworkModel, context) {
        value = fallback
        if (artworkModel == null) return@produceState
        val cached = synchronized(artworkPalettes) { artworkPalettes.get(artworkKey) }
        if (cached != null) {
            value = cached
            return@produceState
        }
        try {
            val request = ImageRequest.Builder(context)
                .data(artworkModel)
                .size(96, 96)
                .build()
            val result = SingletonImageLoader.get(context).execute(request)
            if (result !is SuccessResult) return@produceState
            val sampled = withContext(Dispatchers.Default) {
                val decoded = result.image.toBitmap()
                // Hardware bitmaps cannot be read with getPixel. Never mutate or
                // recycle the decoded image owned by Coil's shared bitmap cache.
                val software = if (decoded.config == Bitmap.Config.HARDWARE) {
                    decoded.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    decoded
                } ?: return@withContext null
                try {
                    val width = software.width
                    val height = software.height
                    if (width <= 0 || height <= 0) return@withContext null
                    val stepX = max(1, width / 24)
                    val stepY = max(1, height / 24)
                    val pixels = IntArray(((width + stepX - 1) / stepX) * ((height + stepY - 1) / stepY))
                    var next = 0
                    for (y in 0 until height step stepY) {
                        for (x in 0 until width step stepX) {
                            pixels[next++] = software.getPixel(x, y)
                        }
                    }
                    applePaletteFromPixels(pixels.copyOf(next))
                } finally {
                    if (software !== decoded) software.recycle()
                }
            }
            if (isActive && sampled != null) {
                synchronized(artworkPalettes) { artworkPalettes.put(artworkKey, sampled) }
                value = sampled
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Network, artwork and decoder errors retain the safe static fallback.
        }
    }
    return palette
}

/**
 * Pure sampling/color math; no UIKit, Android graphics dependency, or provider calls.
 * Base is deliberately dark so white player controls and lyric text remain legible.
 */
internal fun applePaletteFromPixels(pixels: IntArray): ApplePalette? {
    var count = 0
    var redSum = 0L
    var greenSum = 0L
    var blueSum = 0L
    var accent: Int? = null
    var accentScore = -1f
    for (argb in pixels) {
        val alpha = (argb ushr 24) and 255
        if (alpha < 180) continue
        val red = (argb ushr 16) and 255
        val green = (argb ushr 8) and 255
        val blue = argb and 255
        val maximum = max(red, max(green, blue))
        val minimum = min(red, min(green, blue))
        val saturation = if (maximum == 0) 0f else (maximum - minimum).toFloat() / maximum
        val luminance = (red * 0.2126f + green * 0.7152f + blue * 0.0722f) / 255f
        val score = saturation * (1f - abs(luminance - 0.52f))
        if (score > accentScore && maximum > 40) {
            accent = argb
            accentScore = score
        }
        redSum += red
        greenSum += green
        blueSum += blue
        count++
    }
    if (count == 0) return null
    val primary = rgb(redSum / count, greenSum / count, blueSum / count)
    val highlight = accent?.let { color ->
        rgb(
            ((color ushr 16) and 255).toLong(),
            ((color ushr 8) and 255).toLong(),
            (color and 255).toLong(),
        )
    } ?: primary
    return ApplePalette(
        backgroundStops = listOf(
            0.00f to toned(primary, 0.30f, 0.12f),
            0.30f to toned(highlight, 0.34f, 0.09f),
            0.65f to toned(primary, 0.20f, 0.06f),
            1.00f to toned(highlight, 0.13f, 0.05f),
        ),
        glowDepth = toned(primary, 0.65f, 0.12f),
        glowSunset = toned(highlight, 0.87f, 0.08f),
        glowCool = toned(primary, 0.80f, 0.12f),
    )
}

private fun rgb(red: Long, green: Long, blue: Long) =
    Color((red.coerceIn(0L, 255L) / 255f), (green.coerceIn(0L, 255L) / 255f), (blue.coerceIn(0L, 255L) / 255f))

private fun toned(color: Color, scale: Float, floor: Float): Color = Color(
    red = (color.red * scale + floor).coerceIn(0f, 1f),
    green = (color.green * scale + floor).coerceIn(0f, 1f),
    blue = (color.blue * scale + floor).coerceIn(0f, 1f),
)
