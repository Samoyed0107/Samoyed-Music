package com.wenking.samoyedmusic.feature.download.data.mediastore

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.wenking.samoyedmusic.core.transfer.queryOwnedPending
import com.wenking.samoyedmusic.feature.download.ManagedDownloadMediaStoreGateway
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPublicationRequest
import com.wenking.samoyedmusic.feature.download.MediaStoreAssetInspection
import com.wenking.samoyedmusic.feature.download.MediaStoreDeleteResult
import com.wenking.samoyedmusic.feature.download.MediaStorePublicationTicket
import com.wenking.samoyedmusic.feature.download.managedDownloadDisplayName
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.mediaStoreAudioContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import java.io.IOException

internal const val MANAGED_DOWNLOAD_RELATIVE_PATH = "Music/Samoyed Music/Downloads/"

class MediaStoreDownloadPublisher internal constructor(
    private val contentResolver: ContentResolver,
    private val ownerPackageName: String,
) : ManagedDownloadMediaStoreGateway {
    constructor(context: Context) : this(context.applicationContext.contentResolver, context.applicationContext.packageName)

    override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket {
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = contentResolver.insert(collection, mediaStorePendingValues(request))
            ?: throw IOException("MediaStore did not return a URI for managed download publication.")
        val id = uri.lastPathSegment?.toLongOrNull()
            ?: run {
                runCatching { contentResolver.delete(uri, null, null) }
                throw IOException("MediaStore returned an invalid managed download URI.")
            }
        return MediaStorePublicationTicket(MediaStoreAssetKey(MediaStore.VOLUME_EXTERNAL_PRIMARY, id))
    }

    override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long {
        val uri = Uri.parse(mediaStoreAudioContentUri(ticket.assetKey))
        val output = contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("Unable to open pending MediaStore row for managed download publication.")
        return privatePartial.inputStream().use { input ->
            output.use { destination ->
                val copied = input.copyTo(destination)
                destination.flush()
                copied
            }
        }
    }

    override fun finalize(ticket: MediaStorePublicationTicket): Int {
        val uri = Uri.parse(mediaStoreAudioContentUri(ticket.assetKey))
        return contentResolver.update(
            uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null,
            null,
        )
    }

    override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection {
        val uri = Uri.parse(mediaStoreAudioContentUri(assetKey))
        return try {
            val cursor = contentResolver.query(
                uri,
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.IS_PENDING,
                    MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                ),
                null,
                null,
                null,
            ) ?: return MediaStoreAssetInspection.Unverified("MediaStore query returned no cursor.")
            cursor.use {
                if (!it.moveToFirst()) return MediaStoreAssetInspection.Missing
                val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                if (id != assetKey.mediaStoreId) return MediaStoreAssetInspection.Unverified("MediaStore identity mismatch.")
                MediaStoreAssetInspection.Present(
                    sizeBytes = it.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        .takeIf { index -> index >= 0 && !it.isNull(index) }
                        ?.let(it::getLong),
                    isPending = it.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                        .takeIf { index -> index >= 0 && !it.isNull(index) }
                        ?.let(it::getInt) == 1,
                    ownerPackageName = it.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
                        .takeIf { index -> index >= 0 && !it.isNull(index) }
                        ?.let(it::getString),
                    relativePath = it.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                        .takeIf { index -> index >= 0 && !it.isNull(index) }
                        ?.let(it::getString),
                )
            }
        } catch (error: SecurityException) {
            MediaStoreAssetInspection.Unverified(error.message)
        } catch (error: RuntimeException) {
            MediaStoreAssetInspection.Unverified(error.message)
        }
    }

    override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult {
        val uri = Uri.parse(mediaStoreAudioContentUri(assetKey))
        return try {
            when (contentResolver.delete(uri, null, null)) {
                1 -> MediaStoreDeleteResult.Deleted
                0 -> MediaStoreDeleteResult.Missing
                else -> MediaStoreDeleteResult.Failure("Unexpected MediaStore delete count.")
            }
        } catch (error: SecurityException) {
            MediaStoreDeleteResult.Failure(error.message)
        } catch (error: RuntimeException) {
            MediaStoreDeleteResult.Failure(error.message)
        }
    }

    override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>): Int {
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return try {
            val cursor = contentResolver.queryOwnedPending(
                collection,
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.MediaColumns.IS_PENDING,
                ),
                "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.IS_PENDING}=?",
                arrayOf(MANAGED_DOWNLOAD_RELATIVE_PATH, "1"),
                ownerPackageName,
            ) ?: return 0
            val candidates = cursor.use { source ->
                buildList {
                    while (source.moveToNext()) {
                        val owner = source.getString(source.getColumnIndexOrThrow(MediaStore.MediaColumns.OWNER_PACKAGE_NAME))
                        val path = source.getString(source.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH))
                        val pending = source.getInt(source.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_PENDING)) == 1
                        val id = source.getLong(source.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                        val key = MediaStoreAssetKey(MediaStore.VOLUME_EXTERNAL_PRIMARY, id)
                        if (owner == ownerPackageName && path == MANAGED_DOWNLOAD_RELATIVE_PATH && pending && key !in knownTickets) {
                            add(key)
                        }
                    }
                }
            }
            candidates.count { key ->
                delete(key) is MediaStoreDeleteResult.Deleted
            }
        } catch (_: SecurityException) {
            0
        } catch (_: RuntimeException) {
            0
        }
    }
}

internal fun mediaStorePendingValues(request: ManagedDownloadPublicationRequest): ContentValues = ContentValues().apply {
    put(MediaStore.MediaColumns.DISPLAY_NAME, managedDownloadDisplayName(request))
    put(MediaStore.MediaColumns.MIME_TYPE, request.artifact.mimeType)
    put(MediaStore.MediaColumns.RELATIVE_PATH, MANAGED_DOWNLOAD_RELATIVE_PATH)
    put(MediaStore.Audio.Media.TITLE, request.presentation.title)
    put(MediaStore.Audio.Media.ARTIST, request.presentation.artist)
    request.presentation.album?.takeIf(String::isNotBlank)?.let { put(MediaStore.Audio.Media.ALBUM, it) }
    put(MediaStore.Audio.Media.IS_MUSIC, 1)
    put(MediaStore.MediaColumns.IS_PENDING, 1)
}
