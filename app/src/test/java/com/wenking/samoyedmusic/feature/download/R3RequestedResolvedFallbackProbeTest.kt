package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.mediaStoreAudioContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadOption
import com.wenking.samoyedmusic.feature.playlist.standardUpgradeOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Verification-only R3 probe; the original committed R2 tests remain unchanged. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class R3RequestedResolvedFallbackProbeTest {
    private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")
    private val contentHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val standardHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

    @Test
    fun restoredHiResRequestWithStandardBytesCannotDisplaceHqOrClaimHiResDownloaded() {
        val stateFile = MemoryStateFile()
        val writer = AtomicFileManagedDownloadRepository(stateFile)
        val hq = completion(AudioQuality.HighQuality, AudioQuality.HighQuality, 11L,
            "cccccccccccccccccccccccccccccccc")
        val fallback = completion(AudioQuality.HiRes, AudioQuality.Standard, 12L, standardHash)
        writer.putCompleted(hq)
        writer.putCompleted(fallback)

        val restoredRepository = AtomicFileManagedDownloadRepository(stateFile)
        val restored = restoredRepository.listCompleted()
        assertEquals(2, restored.size)
        val restoredFallback = requireNotNull(restoredRepository.getCompleted(fallback.managedDownloadId))
        assertEquals(fallback, restoredFallback)
        assertEquals(AudioQuality.HiRes, restoredFallback.requestedQuality)
        assertEquals(AudioQuality.HiRes, restoredFallback.requestIdentity.requestedQuality)
        assertEquals(AudioQuality.Standard, restoredFallback.resolvedQuality)
        assertEquals(standardHash, restoredFallback.providerRenditionHash)
        assertEquals(contentHash, restoredFallback.requestIdentity.providerContentKey)

        val preferred = requireNotNull(preferredAvailableStandardCompletedForSong(ref.canonicalId(), restored))
        assertEquals(hq, preferred)
        assertEquals("content://media/external_primary/audio/media/11",
            mediaStoreAudioContentUri(preferred.mediaStoreAssetKey))
        val preferredTrack = requireNotNull(completedDownloadLocalTrack(preferred))
        assertEquals(hq.mediaStoreAssetKey, preferredTrack.mediaStoreAssetKey)
        assertEquals(hq.managedDownloadId, preferredTrack.managedDownloadId)
        assertEquals("content://media/external_primary/audio/media/11", preferredTrack.localLocation)
        assertEquals(AudioQuality.HighQuality, preferredTrack.song.quality)

        val fallbackTrack = requireNotNull(completedDownloadLocalTrack(restoredFallback))
        assertEquals(AudioQuality.Standard, fallbackTrack.song.quality)
        assertEquals("Standard", fallbackTrack.downloadedQualityLabel)
        assertEquals("content://media/external_primary/audio/media/12", fallbackTrack.localLocation)
        assertNotEquals(preferredTrack.localLocation, fallbackTrack.localLocation)

        val actualQualities = restored.map(CompletedDownload::resolvedQuality).toSet()
        val requestedQualities = restored.map(CompletedDownload::requestedQuality).toSet()
        assertFalse(AudioQuality.HiRes in actualQualities)
        val advertised = AudioQuality.providerRequestable.map { quality ->
            PlaylistDownloadOption(quality, quality.name, null, requiresPrivilege = false)
        }
        val admissions = AudioQuality.providerRequestable.associateWith { quality ->
            StandardDownloadQualityAdmission.Authorized(quality, exactFileSizeBytes = null)
        }
        val options = standardUpgradeOptions(
            advertised,
            actualQualities,
            requestedQualities,
            admissions = admissions,
        ).associateBy(PlaylistDownloadOption::quality)
        assertFalse(options.getValue(AudioQuality.HiRes).enabled)
        assertEquals("该请求曾降级为其他音质，需先管理原完成记录",
            options.getValue(AudioQuality.HiRes).unavailableReason)
        assertEquals("该音质已下载", options.getValue(AudioQuality.HighQuality).unavailableReason)
        assertTrue(options.getValue(AudioQuality.SuperQuality).enabled)

        val actualStandardRequest = request(AudioQuality.Standard)
        assertNotEquals(fallback.requestIdentity.stableId, hq.requestIdentity.stableId)
        assertNotEquals(fallback.requestIdentity.stableId, actualStandardRequest.stableId)
        assertNotEquals(fallback.requestIdentity.ownershipKey, actualStandardRequest.ownershipKey)
        assertTrue(restoredRepository.hasBlockingIdentity(fallback.requestIdentity))
        assertTrue(restoredRepository.hasBlockingIdentity(hq.requestIdentity))
        assertFalse(restoredRepository.hasBlockingIdentity(actualStandardRequest))
    }

    private fun request(quality: AudioQuality) = DownloadRequestIdentity(
        ref, quality, contentHash,
        backendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
    )

    private fun completion(requested: AudioQuality, resolved: AudioQuality, assetId: Long, hash: String): CompletedDownload {
        val identity = request(requested)
        return CompletedDownload(
            identity.stableId, identity, ref, requested, resolved, hash,
            DownloadContainerFamily.Mp3, "mp3", "audio/mpeg",
            MediaStoreAssetKey("external_primary", assetId), 10L, assetId,
            ManagedDownloadPresentationMetadata("Song", "Artist", null, null, 100_000L),
            ManagedDownloadAvailability.Available,
        )
    }

    private class MemoryStateFile : ManagedDownloadStateFile {
        private var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) { this.payload = payload }
    }
}
