package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StandardPreferredRenditionTest {
    private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")

    private fun completion(
        requested: AudioQuality,
        resolved: AudioQuality,
        id: Long,
        backend: KugouBackend = KugouBackend.STANDARD,
        availability: ManagedDownloadAvailability = ManagedDownloadAvailability.Available,
    ): CompletedDownload {
        val request = DownloadRequestIdentity(
            ref, requested, "1234567890abcdef1234567890abcdef",
            backendProvenance = KugouBackendProvenance.Known(backend),
        )
        return CompletedDownload(
            request.stableId, request, ref, requested, resolved, "1234567890abcdef1234567890abcdef",
            DownloadContainerFamily.Mp3, "mp3", "audio/mpeg",
            MediaStoreAssetKey("external_primary", id), 10L, id,
            ManagedDownloadPresentationMetadata("Song", "Artist", null, null, 100_000L),
            availability,
        )
    }

    @Test fun preferredRenditionUsesResolvedQualityNotRequestedTier() {
        val hq = completion(AudioQuality.HighQuality, AudioQuality.HighQuality, 1L)
        val falseHires = completion(AudioQuality.HiRes, AudioQuality.Standard, 2L)
        val sq = completion(AudioQuality.SuperQuality, AudioQuality.SuperQuality, 3L)
        assertEquals(sq, preferredAvailableStandardCompletedForSong(ref.canonicalId(), listOf(hq, falseHires, sq)))
    }

    @Test fun missingSqFallsBackToStillAvailableHq() {
        val hq = completion(AudioQuality.HighQuality, AudioQuality.HighQuality, 1L)
        val missingSq = completion(
            AudioQuality.SuperQuality, AudioQuality.SuperQuality, 2L,
            availability = ManagedDownloadAvailability.Missing,
        )
        assertEquals(hq, preferredAvailableStandardCompletedForSong(ref.canonicalId(), listOf(hq, missingSq)))
    }

    @Test fun neitherLiteNorUnverifiedStandardMayWin() {
        val lite = completion(AudioQuality.HiRes, AudioQuality.HiRes, 1L, backend = KugouBackend.LITE)
        val unverified = completion(
            AudioQuality.SuperQuality, AudioQuality.SuperQuality, 2L,
            availability = ManagedDownloadAvailability.Unverified,
        )
        assertNull(preferredAvailableStandardCompletedForSong(ref.canonicalId(), listOf(lite, unverified)))
    }

    @Test fun durableRecoveryStillChoosesHighestAvailableResolvedQuality() {
        val stateFile = MemoryStateFile()
        val writer = AtomicFileManagedDownloadRepository(stateFile)
        val hq = completion(AudioQuality.HighQuality, AudioQuality.HighQuality, 11L)
        val falseHires = completion(AudioQuality.HiRes, AudioQuality.Standard, 12L)
        val sq = completion(AudioQuality.SuperQuality, AudioQuality.SuperQuality, 13L)
        writer.putCompleted(hq)
        writer.putCompleted(falseHires)
        writer.putCompleted(sq)

        val recovered = AtomicFileManagedDownloadRepository(stateFile).listCompleted()

        assertEquals(sq, preferredAvailableStandardCompletedForSong(ref.canonicalId(), recovered))
    }

    private class MemoryStateFile : ManagedDownloadStateFile {
        private var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) {
            this.payload = payload
        }
    }
}
