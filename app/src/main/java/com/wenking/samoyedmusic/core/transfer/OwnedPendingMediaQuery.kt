package com.wenking.samoyedmusic.core.transfer

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore

/** Collection lookups need to opt in to pending rows; never widen the legacy query to other owners. */
internal fun ContentResolver.queryOwnedPending(
    collection: Uri,
    projection: Array<String>,
    selection: String,
    selectionArgs: Array<String>,
    ownerPackageName: String,
): Cursor? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return query(collection, projection, selection, selectionArgs, null)
    }
    val ownSelection = "($selection) AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?"
    val ownArgs = selectionArgs + ownerPackageName
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return query(collection, projection, Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, ownSelection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, ownArgs)
        }, null)
    }
    @Suppress("DEPRECATION") // Q has no QUERY_ARG_MATCH_PENDING.
    val visiblePending = MediaStore.setIncludePending(collection)
    return query(visiblePending, projection, ownSelection, ownArgs, null)
}
