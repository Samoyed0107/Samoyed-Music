package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Root owner for scanned/imported external-local assets only. */
@Stable
class Stage1ExternalLocalLibraryState(
    initialTracks: List<LocalExternalTrack> = emptyList(),
    initialScanState: LocalScanState = LocalScanState.LastScanned(),
) {
    var externalTracks by mutableStateOf(initialTracks.distinctBy(LocalExternalTrack::id))
        private set

    var scanState by mutableStateOf(initialScanState)
        private set

    fun removeTracks(trackIds: Collection<String>): Int {
        val ids = trackIds.toSet()
        val remaining = externalTracks.filterNot { it.id in ids }
        val removed = externalTracks.size - remaining.size
        if (removed > 0) externalTracks = remaining
        return removed
    }

    /** Projection-only publication. Durable membership remains owned by LocalImportRepository. */
    internal fun replaceProjection(tracks: List<LocalExternalTrack>) {
        externalTracks = tracks.distinctBy(LocalExternalTrack::id)
    }

    /** Current membership lookup; canonical Song identity alone is not membership evidence. */
    fun findAuthoritativeExternalTrack(songId: String): LocalExternalTrack? =
        externalTracks.firstOrNull { track ->
            track.id == songId && track.membershipAuthoritative
        }

    fun startScan() {
        scanState = scanState.start()
    }

    fun completeScan() {
        scanState = scanState.complete()
    }
}

/** Derived Local view. Source identities remain distinct and no display-text dedupe is performed. */
fun derivedLocalTracks(
    externalTracks: List<LocalExternalTrack>,
    managedDownloads: List<DownloadedKugouTrack>,
): List<LocalDownloadTrack> = buildList {
    val managedAssetKeys = managedDownloads.mapNotNullTo(hashSetOf(), DownloadedKugouTrack::mediaStoreAssetKey)
    addAll(
        externalTracks.filter { external ->
            external.mediaStoreAssetKey == null || external.mediaStoreAssetKey !in managedAssetKeys
        },
    )
    addAll(managedDownloads)
}

fun defaultStage1ExternalLocalLibraryState(): Stage1ExternalLocalLibraryState =
    Stage1ExternalLocalLibraryState()
