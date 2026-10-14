package com.wenking.samoyedmusic.feature.video

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

class Media3LocalRuntimeFixtureProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? =
        if (uri.lastPathSegment in setOf("a", "b")) "video/mp4" else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Fixture provider is read-only.")
        val context = requireNotNull(context)
        val name = uri.lastPathSegment
        if (name !in setOf("a", "b")) {
            throw FileNotFoundException("Unknown local Media3 fixture.")
        }
        val target = File(context.cacheDir, "media3-local-runtime/$name.mp4")
        if (!target.isFile) {
            throw FileNotFoundException("Generated local Media3 fixture is absent.")
        }
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
