package com.wenking.samoyedmusic.feature.video.download.data.mediastore

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.wenking.samoyedmusic.feature.video.download.VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI
import com.wenking.samoyedmusic.feature.video.download.VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH
import com.wenking.samoyedmusic.feature.video.download.VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPendingLookup
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPublicationIntent
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPublisher
import com.wenking.samoyedmusic.feature.video.download.VideoOwnedMediaStoreAsset
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import java.io.File
import java.io.IOException

internal const val MANAGED_VIDEO_DOWNLOAD_RELATIVE_PATH = "Movies/Samoyed Music/Downloads/"

class MediaStoreVideoDownloadPublisher internal constructor(
    private val contentResolver: ContentResolver,
) : VideoDownloadPublisher {
    constructor(context: Context) : this(context.applicationContext.contentResolver)

    override fun createPending(intent: VideoDownloadPublicationIntent): VideoOwnedMediaStoreAsset {
        require(intent.expectedTotalBytes > 0L)
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        require(intent.collectionUri == collection.toString())
        require(intent.collectionUri == VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI)
        require(intent.volumeName == VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME)
        require(intent.relativePath == MANAGED_VIDEO_DOWNLOAD_RELATIVE_PATH)
        require(intent.relativePath == VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH)
        val uri = contentResolver.insert(
            collection,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, intent.pendingDisplayName)
                put(MediaStore.MediaColumns.MIME_TYPE, intent.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, intent.relativePath)
                put(MediaStore.Video.Media.TITLE, intent.presentation.title)
                intent.presentation.durationMs?.let { put(MediaStore.Video.Media.DURATION, it) }
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        ) ?: throw IOException("MediaStore.Video did not return a URI for managed Video publication.")
        return VideoOwnedMediaStoreAsset(
            volumeName = intent.volumeName,
            mediaStoreId = uri.lastPathSegment?.toLongOrNull(),
            contentUri = uri.toString(),
        )
    }

    override fun findPending(intent: VideoDownloadPublicationIntent): VideoDownloadPendingLookup {
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        require(intent.collectionUri == collection.toString())
        require(intent.volumeName == VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME)
        require(intent.relativePath == MANAGED_VIDEO_DOWNLOAD_RELATIVE_PATH)
        val ids = mutableListOf<Long>()
        val cursor = contentResolver.query(
            collection,
            arrayOf(MediaStore.Video.Media._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = ?",
            arrayOf(intent.relativePath, intent.pendingDisplayName, "1"),
            null,
        ) ?: throw IOException("MediaStore.Video pending reconciliation query was unavailable.")
        cursor.use {
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            while (cursor.moveToNext()) ids += cursor.getLong(idColumn)
        }
        return when (ids.size) {
            0 -> VideoDownloadPendingLookup.None
            1 -> {
                val id = ids.single()
                VideoDownloadPendingLookup.One(
                    VideoOwnedMediaStoreAsset(
                        volumeName = intent.volumeName,
                        mediaStoreId = id,
                        contentUri = ContentUris.withAppendedId(collection, id).toString(),
                    ),
                )
            }
            else -> VideoDownloadPendingLookup.Ambiguous(ids.size)
        }
    }

    override fun copyIntoPending(asset: VideoOwnedMediaStoreAsset, privatePartial: File): Long {
        val uri = Uri.parse(asset.contentUri)
        val output = contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("Unable to open pending MediaStore.Video row.")
        return privatePartial.inputStream().use { input ->
            output.use { destination ->
                val copied = input.copyTo(destination)
                destination.flush()
                copied
            }
        }
    }

    override fun finalizePending(
        asset: VideoOwnedMediaStoreAsset,
        intent: VideoDownloadPublicationIntent,
        byteSize: Long,
    ): VideoPublishedAsset {
        val mediaStoreId = asset.mediaStoreId
            ?: throw IOException("Pending MediaStore.Video URI has no canonical numeric row id.")
        val uri = Uri.parse(asset.contentUri)
        val finalized = contentResolver.update(
            uri,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, intent.finalDisplayName)
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            },
            null,
            null,
        )
        if (finalized != 1) throw IOException("MediaStore.Video finalization did not update exactly one row.")
        return VideoPublishedAsset(
            volumeName = asset.volumeName,
            mediaStoreId = mediaStoreId,
            contentUri = asset.contentUri,
            byteSize = byteSize,
        )
    }

    override fun delete(asset: VideoOwnedMediaStoreAsset): Boolean = try {
        contentResolver.delete(Uri.parse(asset.contentUri), null, null) > 0
    } catch (_: SecurityException) {
        false
    } catch (_: RuntimeException) {
        false
    }
}
