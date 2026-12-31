package com.wenking.samoyedmusic.feature.video.download.data.mediastore

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.wenking.samoyedmusic.core.transfer.queryOwnedPending
import com.wenking.samoyedmusic.feature.video.download.VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI
import com.wenking.samoyedmusic.feature.video.download.VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH
import com.wenking.samoyedmusic.feature.video.download.VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPendingLookup
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPublicationIntent
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPublisher
import com.wenking.samoyedmusic.feature.video.download.VideoOwnedPublicationLookup
import com.wenking.samoyedmusic.feature.video.download.VideoOwnedMediaStoreAsset
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import java.io.File
import java.io.IOException

internal const val MANAGED_VIDEO_DOWNLOAD_RELATIVE_PATH = "Movies/Samoyed Music/Downloads/"

class MediaStoreVideoDownloadPublisher(context: Context) : VideoDownloadPublisher {
    private val contentResolver = context.applicationContext.contentResolver
    private val ownerPackageName = context.applicationContext.packageName

    // Some pre-T providers rewrite dot-prefixed names. IS_PENDING already hides unfinished rows.
    override fun pendingDisplayName(token: String, extension: String): String =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) "samoyed_pending_$token.$extension"
        else super.pendingDisplayName(token, extension)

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
        val cursor = contentResolver.queryOwnedPending(
            collection,
            arrayOf(MediaStore.Video.Media._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = ?",
            arrayOf(intent.relativePath, intent.pendingDisplayName, "1"),
            ownerPackageName,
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

    override fun inspectOwned(
        asset: VideoOwnedMediaStoreAsset,
        intent: VideoDownloadPublicationIntent,
    ): VideoOwnedPublicationLookup {
        require(asset.volumeName == intent.volumeName)
        val uri = Uri.parse(asset.contentUri)
        val cursor = contentResolver.query(
            uri,
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.IS_PENDING,
                MediaStore.MediaColumns.SIZE,
            ),
            null,
            null,
            null,
        ) ?: throw IOException("MediaStore.Video owned-publication query was unavailable.")
        cursor.use {
            if (!cursor.moveToFirst()) return VideoOwnedPublicationLookup.Missing
            val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
            val displayName = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME))
            val relativePath = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH))
            val pending = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_PENDING))
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val byteSize = if (cursor.isNull(sizeColumn)) null else cursor.getLong(sizeColumn)
            if (cursor.moveToNext()) {
                return VideoOwnedPublicationLookup.Inconsistent("Owned MediaStore.Video URI resolved to multiple rows.")
            }
            if (asset.mediaStoreId != null && asset.mediaStoreId != id) {
                return VideoOwnedPublicationLookup.Inconsistent("Owned MediaStore.Video row id changed.")
            }
            if (relativePath != intent.relativePath) {
                return VideoOwnedPublicationLookup.Inconsistent("Owned MediaStore.Video row moved outside managed relative path.")
            }
            val canonicalOwned = VideoOwnedMediaStoreAsset(
                volumeName = asset.volumeName,
                mediaStoreId = id,
                contentUri = asset.contentUri,
            )
            return when (pending) {
                1 -> if (displayName == intent.pendingDisplayName) {
                    VideoOwnedPublicationLookup.Pending(canonicalOwned)
                } else {
                    VideoOwnedPublicationLookup.Inconsistent("Pending MediaStore.Video display name no longer matches durable intent.")
                }
                0 -> if (displayName == intent.finalDisplayName && byteSize == intent.expectedTotalBytes) {
                    VideoOwnedPublicationLookup.Published(
                        VideoPublishedAsset(
                            volumeName = asset.volumeName,
                            mediaStoreId = id,
                            contentUri = asset.contentUri,
                            byteSize = byteSize,
                        ),
                    )
                } else {
                    VideoOwnedPublicationLookup.Inconsistent("Finalized MediaStore.Video evidence does not match durable intent.")
                }
                else -> VideoOwnedPublicationLookup.Inconsistent("MediaStore.Video IS_PENDING has an unsupported value: $pending")
            }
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
