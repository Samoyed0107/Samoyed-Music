package com.wenking.samoyedmusic.feature.localmusic.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Actual host Android image decoding only; this does NOT prove native audio tag extraction. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class EmbeddedArtworkThumbnailTest {
    @Test fun realPngBytesBecomeBoundedJpegWithoutKeepingOriginalBitmap() {
        val original = Bitmap.createBitmap(2048, 1024, Bitmap.Config.ARGB_8888)
        original.eraseColor(android.graphics.Color.BLUE)
        val png = ByteArrayOutputStream().use { output -> original.compress(Bitmap.CompressFormat.PNG, 100, output); output.toByteArray() }
        original.recycle()
        val thumbnail = requireNotNull(embeddedArtworkThumbnail(png))
        val decoded = requireNotNull(BitmapFactory.decodeByteArray(thumbnail, 0, thumbnail.size))
        try { assertTrue(decoded.width <= 512); assertTrue(decoded.height <= 512) } finally { decoded.recycle() }
        assertTrue(thumbnail.size < 2 * 1024 * 1024)
    }

    @Test fun absentCorruptUnsupportedAndOversizePicturesAreOptional() {
        for (bytes in listOf(byteArrayOf(), "broken".toByteArray(), "<svg/>".toByteArray(), ByteArray(16 * 1024 * 1024 + 1))) {
            assertNull(embeddedArtworkThumbnail(bytes))
        }
    }
}
