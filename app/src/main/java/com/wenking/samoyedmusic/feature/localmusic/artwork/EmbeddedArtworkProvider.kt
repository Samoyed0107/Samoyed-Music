package com.wenking.samoyedmusic.feature.localmusic.artwork

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.mediaStoreAudioContentUri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Internal Coil/Media3-readable image location. Never exports the user's audio or file paths. */
class EmbeddedArtworkProvider : ContentProvider() {
    private val thumbnails by lazy { EmbeddedArtworkCache(File(requireNotNull(context).cacheDir, "embedded-artwork")) }
    // Artwork is optional; two workers and sixteen waiting pipes cap extraction/FD pressure.
    private val pipeWorkers = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(16))
    override fun onCreate(): Boolean = true
    override fun getType(uri: Uri): String? = if (localArtworkKey(uri.toString()) != null) "image/jpeg" else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r" || localArtworkKey(uri.toString()) == null) throw FileNotFoundException("Unknown artwork")
        val (readSide, writeSide) = ParcelFileDescriptor.createPipe()
        try {
            pipeWorkers.execute {
                ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { stream ->
                    try {
                        if (pipeReaderGone(writeSide)) return@use
                        thumbnail(uri) { pipeReaderGone(writeSide) }?.use { it.copyTo(stream) }
                    } catch (_: Exception) {
                        // Empty/unreadable image only; audio stays usable.
                    } catch (_: OutOfMemoryError) {
                        // Native embeddedPicture allocation is not caller-size-controllable.
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            runCatching { readSide.close() }
            runCatching { writeSide.close() }
            throw FileNotFoundException("Artwork queue busy")
        }
        return readSide
    }

    private fun thumbnail(uri: Uri, readerGone: () -> Boolean): InputStream? {
        val app = context ?: return null
        return localArtworkCandidates(uri.toString()).orEmpty().firstNotNullOfOrNull { key ->
            if (readerGone()) return null
            try {
                val audioUri = Uri.parse(mediaStoreAudioContentUri(key))
                val version = audioVersion(app, audioUri) ?: return@firstNotNullOfOrNull null
                // On Q even a replacement can have the same size and second-resolution mtime.
                // A refreshed library revision must also invalidate our on-disk positive/negative entry.
                val cacheVersion = embeddedArtworkCacheVersion(version, uri)
                thumbnails.open("${key.volumeName}:${key.mediaStoreId}", cacheVersion) {
                    if (readerGone()) throw IOException("Artwork reader closed")
                    stableArtworkExtraction(version, { audioVersion(app, audioUri) }) {
                        val bytes = readEmbeddedPicture(app, audioUri)
                        if (readerGone()) throw IOException("Artwork reader closed")
                        bytes?.let(::embeddedArtworkThumbnail)
                    }
                }
            } catch (_: Exception) {
                // A transient read failure never becomes a persistent '.none' entry.
                null
            }
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}

private fun pipeReaderGone(output: ParcelFileDescriptor): Boolean {
    val poll = StructPollfd().apply { fd = output.fileDescriptor }
    // poll reports error/hangup even with no requested events; no IO or wait.
    Os.poll(arrayOf(poll), 0)
    return poll.revents.toInt() and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL) != 0
}

internal fun embeddedArtworkCacheVersion(rowVersion: String, request: Uri): String =
    if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) "$rowVersion:${request.encodedQuery.orEmpty()}"
    else rowVersion

internal fun audioVersion(context: Context, audio: Uri): String? = context.contentResolver.query(
    audio,
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        arrayOf(MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.GENERATION_MODIFIED)
    } else {
        arrayOf(MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED)
    },
    null, null, null,
)?.use { cursor ->
    if (!cursor.moveToFirst()) return null
    (0 until cursor.columnCount).joinToString(":") { cursor.getString(it).orEmpty() }
}

/** Check the version even when extraction returns no picture, after the complete read/decode. */
internal fun stableArtworkExtraction(
    version: String, currentVersion: () -> String?, extract: () -> ByteArray?,
): ByteArray? {
    if (currentVersion() != version) throw IOException("Artwork source changed")
    val bytes = extract()
    if (currentVersion() != version) throw IOException("Artwork source changed")
    return bytes
}

/** Only a successful no-picture result is cacheable; errors escape to the image-only fallback. */
private fun readEmbeddedPicture(context: Context, uri: Uri): ByteArray? =
    MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(context, uri)
        retriever.embeddedPicture?.takeIf { it.size <= 16 * 1024 * 1024 }
    }

internal fun embeddedArtworkThumbnail(bytes: ByteArray): ByteArray? {
    if (bytes.isEmpty() || bytes.size > 16 * 1024 * 1024) return null
    return run {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth > 16384 || bounds.outHeight > 16384 ||
            bounds.outWidth.toLong() * bounds.outHeight > 64L * 1024 * 1024 ||
            bounds.outMimeType !in setOf("image/jpeg", "image/png", "image/webp")) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 512) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        try {
            ByteArrayOutputStream().use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)) throw IOException("Artwork encoding failed")
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}

/** One cheap generation read per storage volume on projection reload; no MediaStore rescan. */
internal fun localArtworkVolumeRevision(context: Context, volume: String): Long? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { MediaStore.getGeneration(context, volume) }.getOrDefault(0L)
    } else null // Projection uses each record's last reconciliation timestamp instead.
