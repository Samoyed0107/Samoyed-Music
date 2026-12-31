package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import android.content.ContentUris
import android.provider.MediaStore
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey

/** Physical access location for a MediaStore identity. The URI is not identity. */
fun mediaStoreAudioContentUri(key: MediaStoreAssetKey): String =
    ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(key.volumeName), key.mediaStoreId).toString()
