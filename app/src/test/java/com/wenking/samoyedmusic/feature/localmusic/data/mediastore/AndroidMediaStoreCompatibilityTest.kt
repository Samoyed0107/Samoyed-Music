package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import com.wenking.samoyedmusic.core.transfer.queryOwnedPending
import com.wenking.samoyedmusic.feature.download.data.mediastore.MANAGED_DOWNLOAD_RELATIVE_PATH
import com.wenking.samoyedmusic.feature.download.data.mediastore.MediaStoreDownloadPublisher
import com.wenking.samoyedmusic.feature.localmusic.artwork.audioVersion
import com.wenking.samoyedmusic.feature.localmusic.artwork.embeddedArtworkCacheVersion
import com.wenking.samoyedmusic.feature.localmusic.artwork.localArtworkVolumeRevision
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.video.download.data.mediastore.MediaStoreVideoDownloadPublisher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 30, 31, 33])
class AndroidMediaStoreCompatibilityTest {
    private val sdk get() = Build.VERSION.SDK_INT
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun scanUsesOnlyAvailableColumnsAndKeepsVolumeIdentityAndRecordingFolder() {
        install { _, names, _ ->
            assertEquals(sdk >= 31, "is_recording" in names)
            row(names, mapOf("_id" to 23L, "_display_name" to "fixture.mp3",
                "relative_path" to "Recordings/", "is_music" to 1, "is_recording" to 1))
        }
        val row = AndroidMediaStoreAudioGateway(app.contentResolver, app).rows("external_primary").rows.single()
        assertEquals(if (sdk >= 31) true else null, row.isRecording)
        assertEquals(FolderCategory.Recordings, classifyFolderCategory(row))
        assertNull(row.artist)
        assertEquals("content://media/external_primary/audio/media/23",
            mediaStoreAudioContentUri(MediaStoreAssetKey("external_primary", row.mediaStoreId)))
    }

    @Test fun artworkUsesSupportedRowVersionsAndQReconciliationChangesDiskCacheKey() {
        var modified = 17L
        var generation = 9L
        install { _, names, _ ->
            assertEquals(sdk >= 30, "generation_modified" in names)
            row(names, mapOf("_size" to 41L, "date_modified" to modified, "generation_modified" to generation))
        }
        val audio = Uri.parse("content://media/external_primary/audio/media/23")
        val first = requireNotNull(audioVersion(app, audio))
        assertEquals(if (sdk == 29) "41:17" else "41:17:9", first)
        generation++
        if (sdk == 29) {
            assertNull(localArtworkVolumeRevision(app, "external_primary"))
            assertEquals(first, audioVersion(app, audio))
            assertNotEquals(embeddedArtworkCacheVersion(first, Uri.parse("content://art/23?r=5")),
                embeddedArtworkCacheVersion(first, Uri.parse("content://art/23?r=6")))
            modified++
        }
        assertNotEquals(first, audioVersion(app, audio))
    }

    @Test fun scopedPendingRecoveryKeepsOwnerAndPlatformVisibilityWithoutChangingModernNames() {
        val owner = app.packageName
        val video = MediaStoreVideoDownloadPublisher(app)
        val name = video.pendingDisplayName("opaque-token", "mp4")
        assertEquals(if (sdk < 33) "samoyed_pending_opaque-token.mp4" else ".samoyed_pending_opaque-token.mp4", name)
        val collection = MediaStore.Video.Media.getContentUri("external_primary")
        var calls = 0
        install { uri, names, args ->
            calls++
            val selection = args.getString(ContentResolver.QUERY_ARG_SQL_SELECTION).orEmpty()
            val values = args.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS).orEmpty().toList()
            assertTrue(selection.contains("is_pending"))
            assertEquals(if (sdk < 33) listOf("1", owner) else listOf("1"), values)
            assertEquals(sdk < 33, selection.contains("owner_package_name"))
            when (sdk) {
                29 -> assertEquals("1", uri.getQueryParameter("includePending"))
                30, 31, 32 -> assertEquals(MediaStore.MATCH_ONLY, args.getInt(MediaStore.QUERY_ARG_MATCH_PENDING))
                else -> assertEquals(collection, uri)
            }
            row(names, mapOf("_id" to 23L))
        }
        app.contentResolver.queryOwnedPending(collection, arrayOf("_id"), "is_pending=?", arrayOf("1"), owner)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals(23L, it.getLong(0))
        }
        assertEquals(1, calls)
    }

    @Test fun orphanCleanupKeepsTrackedForeignPublishedAndOutOfScopeRows() {
        val deleted = mutableListOf<Uri>()
        val owner = app.packageName
        val path = MANAGED_DOWNLOAD_RELATIVE_PATH
        // Intentionally over-return rows to exercise the publisher's second ownership check.
        install(remove = { uri -> deleted += uri; 1 }) { _, names, _ ->
            MatrixCursor(names).apply {
                fun candidate(id: Long, pkg: String = owner, dir: String = path, pending: Int = 1) {
                    val row = mapOf("_id" to id, "owner_package_name" to pkg,
                        "relative_path" to dir, "is_pending" to pending)
                    addRow(Array<Any?>(names.size) { row[names[it]] })
                }
                candidate(41)
                candidate(42)
                candidate(43, pkg = "other.package")
                candidate(44, pending = 0)
                candidate(45, dir = "Music/Elsewhere/")
            }
        }
        val count = MediaStoreDownloadPublisher(app).cleanupOwnedPendingOrphans(setOf(MediaStoreAssetKey("external_primary", 42)))
        assertEquals(1, count)
        assertEquals(listOf("content://media/external_primary/audio/media/41"), deleted.map(Uri::toString))
    }

    private fun row(names: Array<String>, fields: Map<String, Any?>): MatrixCursor =
        MatrixCursor(names).apply { addRow(Array<Any?>(names.size) { fields[names[it]] }) }

    private fun install(
        remove: (Uri) -> Int = { error("unexpected delete") },
        read: (Uri, Array<String>, Bundle) -> Cursor,
    ) {
        ShadowContentResolver.registerProviderInternal("media", object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, args: Bundle?, signal: CancellationSignal?): Cursor =
                read(uri, requireNotNull(projection).toList().toTypedArray(), args ?: Bundle())
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
                read(uri, requireNotNull(projection).toList().toTypedArray(), Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs?.toList()?.toTypedArray())
                })
            override fun insert(uri: Uri, values: ContentValues?): Uri? = error("unexpected insert")
            override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<out String>?) = 0
            override fun delete(uri: Uri, where: String?, args: Array<out String>?) = remove(uri)
            override fun getType(uri: Uri): String? = null
        })
    }
}
