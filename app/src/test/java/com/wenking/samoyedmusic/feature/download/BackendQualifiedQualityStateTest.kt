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
import com.wenking.samoyedmusic.feature.entitydetail.matchesCandidateBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendQualifiedQualityStateTest {
    @Test
    fun durableTruthIsQualifiedByBackendCanonicalSongAndResource() {
        val song = song(HASH)
        val standard = request(KugouBackend.STANDARD, HASH, AudioQuality.Standard)
        val lite = request(
            KugouBackend.LITE,
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            AudioQuality.HighQuality,
            canonicalBase = HASH,
        )
        val liteActive = request(
            KugouBackend.LITE,
            "cccccccccccccccccccccccccccccccc",
            AudioQuality.HiRes,
            canonicalBase = HASH,
        )
        val wrongResource = request(
            KugouBackend.LITE,
            "dddddddddddddddddddddddddddddddd",
            AudioQuality.SuperQuality,
            canonicalBase = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
        )
        val state = ManagedDownloadPersistentState(
            activeAttemptsById = mapOf(
                liteActive.stableId to attempt(liteActive),
                wrongResource.stableId to attempt(wrongResource),
            ),
            completedById = mapOf(
                standard.stableId to completed(standard),
                lite.stableId to completed(lite),
            ),
        )

        val standardState = qualityDurableStateFor(song, KugouBackend.STANDARD, state)
        val liteState = qualityDurableStateFor(song, KugouBackend.LITE, state)

        assertEquals(setOf(AudioQuality.Standard), standardState.completedResolvedQualities)
        assertEquals(setOf(AudioQuality.HighQuality), liteState.completedResolvedQualities)
        assertEquals(setOf(AudioQuality.HighQuality), liteState.completedRequestedQualities)
        assertEquals(setOf(AudioQuality.HiRes), liteState.activeRequestedQualities)
    }

    @Test
    fun nativeAlbumProjectionRequiresMatchingCanonicalBaseAnchor() {
        val current = ActiveManagedDownload(
            managedDownloadId = "managed",
            songId = "native-song",
            title = "Song",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 1L,
            requestedQuality = AudioQuality.HighQuality,
            resolvedQuality = null,
            phase = ManagedDownloadActivePhase.Paused,
            bytesTransferred = 1L,
            expectedBytes = 2L,
            progressFraction = 0.5,
            canonicalBaseContentKey = HASH,
        )
        assertTrue(current.matchesCandidateBase(HASH.uppercase()))
        assertTrue(!current.copy(canonicalBaseContentKey = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb").matchesCandidateBase(HASH))
        assertTrue(!current.copy(canonicalBaseContentKey = null).matchesCandidateBase(HASH))
    }

    private fun request(
        backend: KugouBackend,
        resource: String,
        quality: AudioQuality,
        canonicalBase: String? = null,
    ) = DownloadRequestIdentity(
        songRef = REF,
        requestedQuality = quality,
        providerContentKey = resource,
        backendProvenance = KugouBackendProvenance.Known(backend),
        canonicalBaseContentKey = canonicalBase,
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
