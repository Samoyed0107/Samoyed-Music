package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LiteAlbumNativeDownloadTest {
    private val hash = "0123456789abcdef0123456789abcdef"
    private val identity = ProviderNativeAlbumDownloadIdentity(41, 52, 63)
    private val presentation = ManagedDownloadPresentationMetadata("Track", "Artist", "Album", null, 120000)
    private fun candidate() = LiteAlbumDownloadCandidate(identity, hash.uppercase(), presentation)
    private fun capabilities(access: DownloadAccess, returnedHash: String = hash) = DownloadQualityCapabilityRepository { query ->
        assertNull(query.songRef)
        assertEquals(identity, query.nativeAlbum)
        assertEquals(hash, query.providerContentHash)
        DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(AudioQuality.Standard, returnedHash, access)))
    }

    @Test fun verifiedNativeIdentityPreservesAllDomainsAndNormalizedStandardHash() = runBlocking {
        val result = checkLiteAlbumStandardDownload(candidate(), capabilities(DownloadAccess.Free)) as LiteAlbumDownloadCheck.Verified
        assertNull(result.request.songRef)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), result.request.nativeAlbum!!.provenance)
        assertEquals(41L, result.request.nativeAlbum.albumId)
        assertEquals(52L, result.request.nativeAlbum.albumAudioId)
        assertEquals(63L, result.request.nativeAlbum.audioId)
        assertEquals(hash, result.request.providerContentKey)
        assertEquals(AudioQuality.Standard, result.request.requestedQuality)
    }

    @Test fun freeAdmissionUsesSharedRequestAndPresentation() = runBlocking {
        var calls = 0
        val result = admitLiteAlbumStandardDownloads(listOf(candidate(), candidate()), capabilities(DownloadAccess.Free)) { request, metadata ->
            calls++
            assertNull(request.songRef)
            assertEquals(identity, request.nativeAlbum)
            assertEquals(presentation, metadata)
            ManagedDownloadAdmissionOutcome.Admitted
        }
        assertEquals(1, calls)
        assertEquals(1, result.managed.requestedCount)
        assertEquals(1, result.managed.newlyAdmittedCount)
    }

    @Test fun vipAuthAndUnavailableKeepTheirEntitlementAndNeverAdmit() = runBlocking {
        listOf(DownloadAccess.VipRequired, DownloadAccess.AuthRequired, DownloadAccess.Unavailable(), DownloadAccess.Unresolved).forEach { access ->
            val result = admitLiteAlbumStandardDownloads(listOf(candidate()), capabilities(access)) { _, _ -> error("must not admit") }
            assertEquals(1, result.managed.notRequestableCount)
            assertEquals(if (access == DownloadAccess.VipRequired) 1 else 0, result.vipRequiredCount)
            assertEquals(if (access == DownloadAccess.AuthRequired) 1 else 0, result.authRequiredCount)
        }
    }

    @Test fun mismatchAndMissingStandardNeverPromoteHashOrAdmit() = runBlocking {
        assertTrue(checkLiteAlbumStandardDownload(candidate(), capabilities(DownloadAccess.Free, "f".repeat(32))) is LiteAlbumDownloadCheck.Failure)
        assertTrue(checkLiteAlbumStandardDownload(candidate(), DownloadQualityCapabilityRepository { DownloadCapabilityResult.Success(emptyList()) }) is LiteAlbumDownloadCheck.Failure)
        val failed = admitLiteAlbumStandardDownloads(listOf(candidate()), DownloadQualityCapabilityRepository { DownloadCapabilityResult.Failure(RemoteDataError.Network) }) { _, _ -> error("must not admit") }
        assertEquals(1, failed.managed.admissionFailedCount)
    }

    @Test fun stableNativeRequestDoesNotDeduplicateEqualCanonicalNumbersOrHashes() {
        val native = DownloadRequestIdentity(null, AudioQuality.Standard, hash, identity)
        val same = DownloadRequestIdentity(null, AudioQuality.Standard, hash.uppercase(), identity.copy())
        val canonical = DownloadRequestIdentity(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "52"), AudioQuality.Standard, hash)
        assertEquals(native, same)
        assertEquals(native.hashCode(), same.hashCode())
        assertEquals(native.stableId, same.stableId)
        assertNotEquals(native.sourceKey, canonical.sourceKey)
        assertNotEquals(native.stableId, canonical.stableId)
        assertEquals("STANDARD|remote_kugou_song_NTI|Standard|$hash", canonical.stableId)
        assertEquals(native.sourceKey, DownloadRequestIdentity(null, AudioQuality.Standard, "f".repeat(32), identity).sourceKey)
    }

    @Test fun nativeIdentityCannotCarryFakeCanonicalOrUnsupportedQuality() {
        val canonical = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "52")
        assertThrows(IllegalArgumentException::class.java) { DownloadRequestIdentity(canonical, AudioQuality.Standard, hash, identity) }
        assertThrows(IllegalArgumentException::class.java) { DownloadRequestIdentity(null, AudioQuality.HiRes, hash, identity) }
        assertThrows(IllegalArgumentException::class.java) { ProviderNativeAlbumDownloadIdentity(0, 52, 63) }
    }
}
