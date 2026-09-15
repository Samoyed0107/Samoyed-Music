package com.wenking.samoyedmusic.feature.localmusic.domain

import java.nio.charset.StandardCharsets
import java.util.Base64

const val LOCAL_MEDIASTORE_SONG_ID_PREFIX = "local_mediastore_v1:"

/** Stable content identity for one imported MediaStore asset. */
fun canonicalLocalSongId(key: MediaStoreAssetKey): String {
    val encodedVolume = Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(key.volumeName.toByteArray(StandardCharsets.UTF_8))
    return "$LOCAL_MEDIASTORE_SONG_ID_PREFIX$encodedVolume:${key.mediaStoreId}"
}
