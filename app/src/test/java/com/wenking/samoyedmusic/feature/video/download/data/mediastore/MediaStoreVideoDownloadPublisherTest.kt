package com.wenking.samoyedmusic.feature.video.download.data.mediastore

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPendingLookup
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPublicationIntent
import com.wenking.samoyedmusic.feature.video.download.VideoOwnedPublicationLookup
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MediaStoreVideoDownloadPublisherTest {
    @Test
    fun nullQueryIsLookupUnavailableNotProvenNone() {
        ShadowContentResolver.registerProviderInternal("media", NullQueryContentProvider())
        val publisher = MediaStoreVideoDownloadPublisher(RuntimeEnvironment.getApplication())

        try {
            val lookup = publisher.findPending(publicationIntent())
            assertFalse("null query must not be ProvenNone", lookup == VideoDownloadPendingLookup.None)
            fail("null query must report lookup unavailable")
        } catch (failure: IOException) {
            assertTrue(failure.message.orEmpty().contains("query", ignoreCase = true))
        }
    }

    @Test
    fun successfulQueryWithZeroRowsIsProvenNone() {
        val publisher = MediaStoreVideoDownloadPublisher(RuntimeEnvironment.getApplication())

        assertEquals(VideoDownloadPendingLookup.None, publisher.findPending(publicationIntent()))
    }

    @Test
    fun pendingCopyFinalizeAndStrictDeleteUseOwnedVideoRow() {
        val publisher = MediaStoreVideoDownloadPublisher(RuntimeEnvironment.getApplication())
        val intent = publicationIntent()
        val partial = tempFile("abcdefgh")

        val owned = publisher.createPending(intent)
        assertEquals(VideoDownloadPendingLookup.One(owned), publisher.findPending(intent))
        assertEquals(VideoOwnedPublicationLookup.Pending(owned), publisher.inspectOwned(owned, intent))
        val copied = publisher.copyIntoPending(owned, partial)
        val published = publisher.finalizePending(owned, intent, copied)

        assertEquals(8L, copied)
        assertEquals(owned.volumeName, published.volumeName)
        assertEquals(owned.mediaStoreId, published.mediaStoreId)
        assertEquals(owned.contentUri, published.contentUri)
        assertEquals(8L, published.byteSize)
        assertEquals(VideoDownloadPendingLookup.None, publisher.findPending(intent))
        RuntimeEnvironment.getApplication().contentResolver.update(
            Uri.parse(published.contentUri),
            ContentValues().apply { put(MediaStore.MediaColumns.SIZE, copied) },
            null,
            null,
        )
        assertEquals(VideoOwnedPublicationLookup.Published(published), publisher.inspectOwned(owned, intent))
        RuntimeEnvironment.getApplication().contentResolver.query(
            Uri.parse(published.contentUri),
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(
                intent.finalDisplayName,
                cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)),
            )
        }
        assertTrue(publisher.delete(owned))
        assertFalse(publisher.delete(owned))
        assertEquals(VideoOwnedPublicationLookup.Missing, publisher.inspectOwned(owned, intent))
    }

    private fun publicationIntent(): VideoDownloadPublicationIntent {
        val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-1")
        val identity = VideoDownloadIdentity.from(
            VideoRendition(
                videoRef = videoRef,
                providerFamily = RemoteCatalogProvider.Kugou,
                codecFamily = "AVC_H264",
                providerTier = "hd",
                width = 1280,
                height = 720,
                bitrate = 1_000_000L,
                filesize = 8L,
                providerHash = "hash-a",
                containerFamily = "mp4",
            ),
            expectedTotalBytes = 8L,
        )
        return VideoDownloadPublicationIntent(
            managedVideoDownloadId = identity.managedVideoDownloadId,
            publicationToken = "0123456789abcdef0123456789abcdef",
            collectionUri = "content://media/external_primary/video/media",
            volumeName = "external_primary",
            relativePath = "Movies/Samoyed Music/Downloads/",
            pendingDisplayName = ".samoyed_pending_0123456789abcdef0123456789abcdef.mp4",
            finalDisplayName = "Test MV.mp4",
            containerFamily = "mp4",
            extension = "mp4",
            mimeType = "video/mp4",
            presentation = VideoDownloadPresentation("Test MV", 120_000L),
            expectedTotalBytes = 8L,
        )
    }

    private fun tempFile(content: String): File {
        val dir = Files.createTempDirectory("video-mediastore-publisher").toFile().apply { deleteOnExit() }
        return File(dir, "video.part").apply {
            writeText(content)
            deleteOnExit()
        }
    }

    private class NullQueryContentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }
}
