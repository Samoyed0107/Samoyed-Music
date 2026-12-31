package com.wenking.samoyedmusic.feature.localmusic

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.MediaStoreAudioPermissionContract
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.mediaStoreAudioContentUri
import com.wenking.samoyedmusic.feature.localmusic.data.persistence.AtomicFileLocalImportRepository
import com.wenking.samoyedmusic.feature.localmusic.data.persistence.LocalImportRepository
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedAssetRecord
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.StoredAssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun interface LocalProjectionRefreshHandle {
    suspend fun await()
}

/** Reloadable presentation projection over durable ImportedExternal membership. */
class LocalLibraryProjectionOwner internal constructor(
    private val repository: LocalImportRepository,
    private val permissionGranted: () -> Boolean,
    private val contentLocation: (MediaStoreAssetKey) -> String,
    private val ioDispatcher: CoroutineDispatcher,
    private val requestScope: CoroutineScope? = null,
    private val artworkVolumeRevision: (String) -> Long? = { 0L },
) : ViewModel() {
    val externalLibrary = Stage1ExternalLocalLibraryState()

    private val reloadGate = Mutex()
    private val scope: CoroutineScope get() = requestScope ?: viewModelScope
    private var durableRecords: List<ImportedAssetRecord> = emptyList()
    private var artworkRevisions: Map<String, Long?> = emptyMap()
    private var projectionGeneration: Long = 0L
    private var projectionFresh: Boolean = false

    internal var latestReloadJob: Job? = null
        private set

    init {
        reload()
    }

    /**
     * Hands committed durable-state convergence to the longer-lived projection owner.
     * The caller may stop awaiting, but that must not cancel the root-owned refresh.
     */
    internal fun onDurableStateChanged(): LocalProjectionRefreshHandle {
        val generation = markCurrentProjectionStaleForPlayback()
        val reload = launchRootOwnedReload(generation)
        return LocalProjectionRefreshHandle { reload.await().getOrThrow() }
    }

    /** Re-evaluates access without a MediaStore scan or membership mutation. */
    fun refreshPermissionAccess() {
        publish(durableRecords, projectionIsAuthoritative = projectionFresh)
    }

    internal fun reload(): Job = scope.launch {
        reloadAndAwait(projectionGeneration)
    }.also { latestReloadJob = it }

    private fun markCurrentProjectionStaleForPlayback(): Long {
        projectionGeneration += 1L
        projectionFresh = false
        publish(durableRecords, projectionIsAuthoritative = false)
        return projectionGeneration
    }

    private fun launchRootOwnedReload(generation: Long): Deferred<Result<Unit>> = scope.async {
        try {
            reloadAndAwait(generation)
            Result.success(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }.also { latestReloadJob = it }

    private suspend fun reloadAndAwait(generation: Long) {
        reloadGate.withLock {
            val records = withContext(ioDispatcher) { repository.listImported() }
                .sortedWith(compareBy({ it.key.volumeName }, { it.key.mediaStoreId }))
            val revisions = withContext(ioDispatcher) {
                records.map { it.key.volumeName }.distinct().associateWith { volume ->
                    runCatching { artworkVolumeRevision(volume) }.getOrDefault(0L)
                }
            }
            if (generation != projectionGeneration) return@withLock
            artworkRevisions = revisions
            durableRecords = records
            publish(records, projectionIsAuthoritative = true)
            projectionFresh = true
        }
    }

    private fun publish(
        records: List<ImportedAssetRecord>,
        projectionIsAuthoritative: Boolean,
    ) {
        val canReadExternalMedia = permissionGranted()
        externalLibrary.replaceProjection(
            records.map { record ->
                importedExternalTrack(
                    record = record,
                    permissionGranted = canReadExternalMedia,
                    contentLocation = contentLocation(record.key),
                    projectionIsAuthoritative = projectionIsAuthoritative,
                    artworkRevision = artworkRevisions[record.key.volumeName] ?: record.lastReconciledAtEpochMillis,
                )
            },
        )
    }

    override fun onCleared() {
        latestReloadJob?.cancel()
        super.onCleared()
    }

    companion object {
        fun productionFactory(context: Context): ViewModelProvider.Factory {
            val applicationContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(LocalLibraryProjectionOwner::class.java))
                    return LocalLibraryProjectionOwner(
                        repository = AtomicFileLocalImportRepository(applicationContext),
                        permissionGranted = { MediaStoreAudioPermissionContract.isGranted(applicationContext) },
                        contentLocation = ::mediaStoreAudioContentUri,
                        ioDispatcher = Dispatchers.IO,
                        artworkVolumeRevision = { volume ->
                            com.wenking.samoyedmusic.feature.localmusic.artwork.localArtworkVolumeRevision(applicationContext, volume)
                        },
                    ) as T
                }
            }
        }
    }
}

internal fun importedExternalTrack(
    record: ImportedAssetRecord,
    permissionGranted: Boolean,
    contentLocation: String,
    projectionIsAuthoritative: Boolean = true,
    artworkRevision: Long = record.lastReconciledAtEpochMillis,
): LocalExternalTrack {
    val metadata = record.metadata
    val title = metadata.title.normalizedOrNull()
        ?: metadata.fileName.normalizedOrNull()
        ?: "未知音频"
    val artist = metadata.artist.normalizedOrNull() ?: "未知歌手"
    val persistedAlbum = metadata.album.normalizedOrNull()
    val album = persistedAlbum ?: "未知专辑"
    val playable = projectionIsAuthoritative &&
        record.lastKnownAvailability == StoredAssetAvailability.Available &&
        permissionGranted
    val backingAvailability = when {
        record.lastKnownAvailability == StoredAssetAvailability.Missing -> LocalBackingFileAvailability.Missing
        playable -> LocalBackingFileAvailability.Available
        else -> LocalBackingFileAvailability.Unavailable
    }
    val canonicalSong = Song(
        id = canonicalLocalSongId(record.key),
        hash = null,
        title = title,
        artist = artist,
        album = persistedAlbum,
        artworkUrl = if (playable) com.wenking.samoyedmusic.feature.localmusic.artwork.localEmbeddedArtworkUri(record.key, artworkRevision) else null,
        durationMs = metadata.durationMs,
        quality = AudioQuality.Unknown,
        playbackAccess = PlaybackAccess.Free,
        artistRef = null,
    )
    return LocalExternalTrack(
        id = canonicalSong.id,
        title = title,
        artist = artist,
        album = album,
        durationMs = metadata.durationMs ?: 0L,
        quality = AudioQuality.Unknown,
        artworkStyle = LocalArtworkStyle.Missing,
        format = metadata.declaredFormat.normalizedOrNull(),
        fileSizeLabel = null,
        addedTimeLabel = "已导入",
        localLocation = contentLocation,
        kugouSongMapping = null,
        audioAssetCapability = LocalAudioAssetCapability(
            backingFileAvailability = backingAvailability,
            sizeBytes = null,
        ),
        canonicalPlaybackSong = canonicalSong,
        mediaStoreAssetKey = record.key,
        membershipAuthoritative = projectionIsAuthoritative,
        isPlayable = playable,
        availabilityLabel = availabilityLabel(record.lastKnownAvailability, permissionGranted),
    )
}

internal const val LOCAL_MEDIA_PERMISSION_REQUIRED_LABEL = "需要媒体访问权限"

private fun availabilityLabel(
    availability: StoredAssetAvailability,
    permissionGranted: Boolean,
): String? = when {
    availability == StoredAssetAvailability.Available && !permissionGranted -> LOCAL_MEDIA_PERMISSION_REQUIRED_LABEL
    availability == StoredAssetAvailability.Available -> null
    availability == StoredAssetAvailability.VolumeUnavailable -> "存储卷不可用"
    availability == StoredAssetAvailability.Missing -> "文件缺失"
    availability == StoredAssetAvailability.IneligibleDuration -> "时长不符合导入条件"
    availability == StoredAssetAvailability.UnsupportedFormat -> "格式不支持"
    availability == StoredAssetAvailability.UnknownFormatSupport -> "格式支持情况未知"
    availability == StoredAssetAvailability.PlaybackFailed -> "播放不可用"
    else -> null
}

private fun String?.normalizedOrNull(): String? = this?.trim()?.takeIf(String::isNotEmpty)
