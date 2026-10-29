package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackRecentContext
import com.wenking.samoyedmusic.playback.PlaybackSourceContext

/**
 * Rebuilds a Recent row as one source-aware queue occurrence. Local rows require a current
 * authoritative MediaStore location; remote rows deliberately never inspect download membership.
 */
internal fun ProductionRecentSongEntry.toPlaybackQueueEntryOrNull(
    resolveLocalLocation: (MediaStoreAssetKey) -> String?,
): PlaybackQueueEntry? {
    val localKey = localAssetKey
    if (localKey != null) {
        val currentLocation = resolveLocalLocation(localKey)?.takeIf(String::isNotBlank) ?: return null
        return PlaybackQueueEntry(
            song = song,
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation(currentLocation),
            recentContext = PlaybackRecentContext(localMediaStoreAssetKey = localKey),
        )
    }

    val remoteRef = RemoteCatalogRef.parseCanonicalId(song.id)
        ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Song }
        ?: return null
    val binding = remoteBinding ?: return null
    return PlaybackQueueEntry(
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
        remoteBinding = binding,
        recentContext = recentContext,
    )
}
