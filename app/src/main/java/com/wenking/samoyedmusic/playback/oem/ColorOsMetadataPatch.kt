// Isolated draft: public AndroidX Media3 metadata API, NOT a second session.
// Caller must check the exact live occurrence and generation on Player application thread.
package com.wenking.samoyedmusic.playback.oem

import android.os.Bundle
import androidx.media3.common.MediaItem

internal object ColorOsMetadataPatch {
    private const val LYRIC_INFO = "lyricInfo"

    fun attachIfCurrent(
        item: MediaItem,
        liveMediaId: String?,
        capturedMediaId: String,
        lyricInfo: String?,
    ): MediaItem? {
        if (liveMediaId == null || liveMediaId != capturedMediaId ||
            item.mediaId != capturedMediaId
        ) return null
        val extras = Bundle(item.mediaMetadata.extras ?: Bundle())
        val previous = extras.getString(LYRIC_INFO)
        if (previous == lyricInfo) return item
        if (lyricInfo.isNullOrBlank()) extras.remove(LYRIC_INFO)
        else extras.putString(LYRIC_INFO, lyricInfo)
        return item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build())
            .build()
    }
}
