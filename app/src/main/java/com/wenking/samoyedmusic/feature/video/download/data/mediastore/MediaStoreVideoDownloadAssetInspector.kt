package com.wenking.samoyedmusic.feature.video.download.data.mediastore

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.library.ExactVideoDownloadAssetInspector
import com.wenking.samoyedmusic.feature.video.download.library.ExactVideoDownloadAssetQuery
import com.wenking.samoyedmusic.feature.video.download.library.ExactVideoDownloadAssetQueryResult
import com.wenking.samoyedmusic.feature.video.download.library.ExactVideoDownloadAssetRow
import com.wenking.samoyedmusic.feature.video.download.library.ExactVideoDownloadReadability
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetInspector

class MediaStoreVideoDownloadAssetInspector internal constructor(
    query: ExactVideoDownloadAssetQuery,
) : VideoDownloadAssetInspector {
    private val delegate = ExactVideoDownloadAssetInspector(query)

    constructor(context: Context) : this(
        ContentResolverExactVideoDownloadAssetQuery(context.applicationContext.contentResolver),
    )

    override fun inspect(completed: CompletedVideoDownload): VideoDownloadAssetAvailability =
        delegate.inspect(completed)
}

private class ContentResolverExactVideoDownloadAssetQuery(
    private val contentResolver: ContentResolver,
) : ExactVideoDownloadAssetQuery {
    override fun canonicalContentUri(volumeName: String, mediaStoreId: Long): String =
        ContentUris.withAppendedId(
            MediaStore.Video.Media.getContentUri(volumeName),
            mediaStoreId,
        ).toString()

    override fun queryExact(contentUri: String): ExactVideoDownloadAssetQueryResult = try {
        val uri = Uri.parse(contentUri)
        val cursor = contentResolver.query(
            uri,
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.DISPLAY_NAME,
            ),
            null,
            null,
            null,
        ) ?: return ExactVideoDownloadAssetQueryResult.Failed(
            "Exact MediaStore Video query was unavailable.",
        )

        cursor.use {
            if (!it.moveToFirst()) return ExactVideoDownloadAssetQueryResult.Missing
            val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
            val size = it.optionalLong(MediaStore.MediaColumns.SIZE)
            val mimeType = it.optionalString(MediaStore.MediaColumns.MIME_TYPE)
            val displayName = it.optionalString(MediaStore.MediaColumns.DISPLAY_NAME)
            if (it.moveToNext()) {
                return ExactVideoDownloadAssetQueryResult.Inconsistent(
                    "Exact MediaStore Video URI unexpectedly resolved to multiple rows.",
                )
            }
            ExactVideoDownloadAssetQueryResult.Found(
                ExactVideoDownloadAssetRow(
                    mediaStoreId = id,
                    byteSize = size,
                    mimeType = mimeType,
                    displayName = displayName,
                ),
            )
        }
    } catch (failure: Throwable) {
        if (failure is Error) throw failure
        ExactVideoDownloadAssetQueryResult.Failed(
            "Exact MediaStore Video query failed: ${failure.message ?: failure::class.java.simpleName}",
        )
    }

    override fun openReadOnly(contentUri: String): ExactVideoDownloadReadability = try {
        val descriptor = contentResolver.openFileDescriptor(Uri.parse(contentUri), "r")
            ?: return ExactVideoDownloadReadability.Unreadable("Read-only MediaStore descriptor was unavailable.")
        descriptor.use { }
        ExactVideoDownloadReadability.Readable
    } catch (failure: Throwable) {
        if (failure is Error) throw failure
        ExactVideoDownloadReadability.Unreadable(
            "Read-only MediaStore open failed: ${failure.message ?: failure::class.java.simpleName}",
        )
    }
}

private fun android.database.Cursor.optionalLong(columnName: String): Long? {
    val index = getColumnIndex(columnName)
    return if (index < 0 || isNull(index)) null else getLong(index)
}

private fun android.database.Cursor.optionalString(columnName: String): String? {
    val index = getColumnIndex(columnName)
    return if (index < 0 || isNull(index)) null else getString(index)
}
