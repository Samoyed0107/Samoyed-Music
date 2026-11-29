package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal
import android.util.Size

/**
 * Loads a local video thumbnail via MediaStore/ContentResolver using Android API 29+ loadThumbnail.
 * Placed in data/mediastore so UI layers stay decoupled from raw MediaStore/ContentResolver APIs.
 */
internal fun loadMediaStoreVideoThumbnail(
    context: Context,
    contentUri: String,
    widthPx: Int,
    heightPx: Int,
    cancellationSignal: CancellationSignal,
): Bitmap? {
    val resolver: ContentResolver = context.contentResolver
    return resolver.loadThumbnail(
        Uri.parse(contentUri),
        Size(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1)),
        cancellationSignal,
    )
}
