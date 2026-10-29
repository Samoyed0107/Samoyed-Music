package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendQualifiedQualityStateTest {
    @Test
    fun durableTruthIsQualifiedByBackendCanonicalSongAndResource() {
        val song = song(HASH)
        val standard = request(KugouBackend.STANDARD, HASH, AudioQuality.Standard)
        val lite = request(KugouBackend.LITE, HASH, AudioQuality.HighQuality)
        val wrongResource = request(KugouBackend.LITE, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", AudioQuality.HiRes)
        val state = ManagedDownloadPersistentState(
            activeAttemptsById = mapOf(wrongResource.stableId to attempt(wrongResource)),
            completedById = mapOf(
                standard.stableId to completed(standard),
                lite.stableId to completed(lite),
            ),
        )

        val standardState = qualityDurableStateFor(song, KugouBackend.STANDARD, state)
        val liteState = qualityDurableStateFor(song, KugouBackend.LITE, state)

        assertEquals(setOf(AudioQuality.Standard), standardState.completedResolvedQualities)
        assertEquals(setOf(AudioQuality.HighQuality), liteState.completedResolvedQualities)
        assertTrue(liteState.activeRequestedQualities.isEmpty())
    }

    private fun request(backend: KugouBackend, resource: String, quality: AudioQuality) = DownloadRequestIdentity(
        songRef = REF,
        requestedQuality = quality,
        providerContentKey = resource,
        backendProvenance = KugouBackendProvenance.Known(backend),
    )

    private fun attempt(request: DownloadRequestIdentity) = ManagedDownloadAttempt(
        managedDownloadId = request.stableId,
        requestIdentity = request,
        presentation = PRESENTATION,
        partialPath = "partial-${request.stableId}",
        phase = ManagedDownloadAttemptPhase.Paused,
        updatedAtEpochMillis = 1L,
    )

    private fun completed(request: DownloadRequestIdentity) = CompletedDownload(
        managedDownloadId = request.stableId,
        requestIdentity = request,
        songRef = REF,
        requestedQuality = request.requestedQuality,
        resolvedQuality = request.requestedQuality,
        providerRenditionHash = request.providerContentKey,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        mimeType = "audio/mpeg",
        mediaStoreAssetKey = MediaStoreAssetKey("external_primary", request.stableId.hashCode().toLong().let(Math::abs)),
        byteSize = 8L,
        completedAtEpochMillis = 2L,
        presentation = PRESENTATION,
        availability = ManagedDownloadAvailability.Available,
    )

    private fun song(hash: String) = Song(
        id = REF.canonicalId(), hash = hash, title = "Song", artist = "Artist", album = null,
        artworkUrl = null, durationMs = 1L, quality = AudioQuality.Standard, playbackAccess = PlaybackAccess.Free,
    )

    private companion object {
        val REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123")
        const val HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val PRESENTATION = ManagedDownloadPresentationMetadata("Song", "Artist", null, null, 1L)
    }
}
