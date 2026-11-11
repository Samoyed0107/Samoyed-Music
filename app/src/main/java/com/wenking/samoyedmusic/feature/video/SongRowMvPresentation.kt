package com.wenking.samoyedmusic.feature.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.selectPrimaryVideoRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult

private const val SONG_ROW_MV_BATCH_SIZE = 50
private val POSITIVE_PROVIDER_ID = Regex("[1-9][0-9]*")

internal suspend fun loadSongRowMvTargets(
    providerAlbumAudioIds: List<String?>,
    repository: VideoRelationRepository,
    batchSize: Int = SONG_ROW_MV_BATCH_SIZE,
    onBatchResolved: (suspend (Map<String, SongRowMvTarget>) -> Unit)? = null,
): Map<String, SongRowMvTarget> {
    require(batchSize in 1..100)
    val ids = providerAlbumAudioIds
        .mapNotNull { it?.trim()?.takeIf(POSITIVE_PROVIDER_ID::matches) }
        .distinct()
    if (ids.isEmpty()) return emptyMap()

    val resolved = linkedMapOf<String, SongRowMvTarget>()
    ids.chunked(batchSize).forEach { chunk ->
        val songRefs = chunk.map { albumAudioId ->
            RemoteCatalogRef(
                provider = RemoteCatalogProvider.Kugou,
                entityKind = RemoteCatalogEntityKind.Song,
                nativeId = albumAudioId,
            )
        }
        when (val result = repository.loadRelations(songRefs)) {
            is RemoteDataResult.Failure -> Unit
            is RemoteDataResult.Success -> {
                songRefs.forEach { songRef ->
                    selectPrimaryVideoRef(result.value.relationsFor(songRef))?.let { videoRef ->
                        resolved[songRef.nativeId] = SongRowMvTarget(
                            songRef = songRef,
                            videoRef = videoRef,
                            video = result.value.videoFor(videoRef),
                        )
                    }
                }
                onBatchResolved?.invoke(resolved.toMap())
            }
        }
    }
    return resolved
}

data class SongRowMvTarget(
    val songRef: RemoteCatalogRef,
    val videoRef: RemoteCatalogRef,
    val video: Video?,
)

@Composable
internal fun rememberSongRowMvTargets(
    providerAlbumAudioIds: List<String?>,
): Map<String, SongRowMvTarget> {
    val normalizedIds = remember(providerAlbumAudioIds) {
        providerAlbumAudioIds.map { it?.trim() }
    }
    val repository = remember { defaultVideoRelationRepository() }
    var targets by remember(normalizedIds) { mutableStateOf<Map<String, SongRowMvTarget>>(emptyMap()) }
    LaunchedEffect(normalizedIds, repository) {
        targets = loadSongRowMvTargets(normalizedIds, repository)
    }
    return targets
}
