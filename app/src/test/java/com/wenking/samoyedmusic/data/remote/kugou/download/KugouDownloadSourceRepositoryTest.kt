package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouDownloadSourceRepositoryTest {
    @Test
    fun hiResRequest_canTruthfullyResolveToStandardMp3Fallback() = runBlocking {
        val request = request(AudioQuality.HiRes)
        val repository = repository(
            privilege = KugouDownloadPrivilegeEvidence(
                downloadAccess = DownloadAccess.Free,
                qualityHashes = mapOf(AudioQuality.Standard to BASE_HASH),
            ),
            source = sourceEvidence(
                hash = BASE_HASH,
                ext = "mp3",
                bitrate = 128_000,
                size = 8,
                q = "128",
                isHashBackup = 1,
            ),
        )

        val result = repository.resolve(request)
        val descriptor = (result as DownloadSourceResult.Success).descriptor

        assertEquals(AudioQuality.HiRes, descriptor.requestedQuality)
        assertEquals(AudioQuality.Standard, descriptor.resolvedQuality)
        assertEquals(BASE_HASH, descriptor.providerRenditionHash)
        assertEquals("mp3", descriptor.extension)
        assertEquals(DownloadContainerFamily.Mp3, descriptor.containerFamily)
        assertTrue(descriptor.providerFallback)
        assertNotEquals(descriptor.requestedQuality, descriptor.resolvedQuality)
    }

    @Test
    fun standardAnd320Requests_preserveRequestedAndResolvedTruthWhenProviderMatches() = runBlocking {
        listOf(
            Triple(AudioQuality.Standard, BASE_HASH, 128_000),
            Triple(AudioQuality.HighQuality, HIGH_HASH, 320_000),
        ).forEach { (quality, hash, bitrate) ->
            val descriptor = (repository(
                privilege = KugouDownloadPrivilegeEvidence(
                    DownloadAccess.Free,
                    mapOf(quality to hash),
                ),
                source = sourceEvidence(
                    hash = hash,
                    ext = "mp3",
                    bitrate = bitrate,
                    q = if (quality == AudioQuality.Standard) "128" else "320",
                ),
            ).resolve(request(quality)) as DownloadSourceResult.Success).descriptor

            assertEquals(quality, descriptor.requestedQuality)
            assertEquals(quality, descriptor.resolvedQuality)
            assertFalse(descriptor.providerFallback)
        }
    }

    @Test
    fun flacRequest_resolvesActualFlacContainerFromProviderMetadata() = runBlocking {
        val request = request(AudioQuality.SuperQuality)
        val repository = repository(
            privilege = KugouDownloadPrivilegeEvidence(
                downloadAccess = DownloadAccess.Free,
                qualityHashes = mapOf(
                    AudioQuality.Standard to BASE_HASH,
                    AudioQuality.SuperQuality to FLAC_HASH,
                ),
            ),
            source = sourceEvidence(
                hash = FLAC_HASH,
                ext = "flac",
                bitrate = 900_000,
                size = 16,
                q = "flac",
                isHashBackup = 0,
            ),
        )

        val descriptor = (repository.resolve(request) as DownloadSourceResult.Success).descriptor

        assertEquals(AudioQuality.SuperQuality, descriptor.resolvedQuality)
        assertEquals(DownloadContainerFamily.Flac, descriptor.containerFamily)
        assertEquals("flac", descriptor.extension)
        assertFalse(descriptor.providerFallback)
    }

    @Test
    fun accessRestriction_isDistinctFromTransportFailure() = runBlocking {
        var sourceFetched = false
        val restrictedRepository = KugouDownloadSourceRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Success(KugouDownloadPrivilegeEvidence(DownloadAccess.VipRequired, emptyMap()))
            },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                sourceFetched = true
                RemoteDataResult.Success(sourceEvidence())
            },
        )
        val restricted = restrictedRepository.resolve(request(AudioQuality.Standard))

        assertEquals(
            DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)),
            restricted,
        )
        assertFalse(sourceFetched)

        val networkRepository = KugouDownloadSourceRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Failure(RemoteDataError.Network)
            },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ -> error("must not fetch source") },
        )
        assertEquals(
            DownloadSourceResult.Failure(DownloadSourceFailure.Transport(RemoteDataError.Network)),
            networkRepository.resolve(request(AudioQuality.Standard)),
        )
    }

    @Test
    fun providerRisk20028_mapsToRiskVerificationInsteadOfDeviceSpecificAccessRestriction() = runBlocking {
        val result = repository(
            privilege = KugouDownloadPrivilegeEvidence(DownloadAccess.Free, emptyMap()),
            source = sourceEvidence(
                status = 2,
                errcode = 20028,
                error = "本次请求需要验证",
            ),
        ).resolve(request(AudioQuality.Standard)) as DownloadSourceResult.Failure

        assertEquals(DownloadSourceFailure.RiskVerificationRequired, result.failure)
        assertFalse(result.failure is DownloadSourceFailure.AccessRestricted)
    }

    @Test
    fun otherProviderAndSourceErrors_retainTheirExistingMappings() = runBlocking {
        val providerFailure = repository(
            privilege = KugouDownloadPrivilegeEvidence(DownloadAccess.Free, emptyMap()),
            source = sourceEvidence(status = 2, errcode = 20006, error = "illegal key"),
        ).resolve(request(AudioQuality.Standard))
        val sourceMissing = repository(
            privilege = KugouDownloadPrivilegeEvidence(DownloadAccess.Free, emptyMap()),
            source = sourceEvidence(status = 2, errcode = 40002),
        ).resolve(request(AudioQuality.Standard))

        assertEquals(
            DownloadSourceResult.Failure(DownloadSourceFailure.ProviderFailure("illegal key")),
            providerFailure,
        )
        assertEquals(
            DownloadSourceResult.Failure(DownloadSourceFailure.SourceMissing),
            sourceMissing,
        )
    }

    @Test
    fun requestIdentity_isStableAndDoesNotContainEphemeralUrl() {
        val first = request(AudioQuality.HighQuality)
        val second = request(AudioQuality.HighQuality)

        assertEquals(first.stableId, second.stableId)
        assertTrue(first.stableId.contains(first.songRef.canonicalId()))
        assertTrue(first.stableId.contains(BASE_HASH))
        assertFalse(first.stableId.contains("http"))
    }

    @Test
    fun providerHash_isRenditionIdentityNotContentChecksumClaim() = runBlocking {
        val descriptor = (repository(
            privilege = KugouDownloadPrivilegeEvidence(
                DownloadAccess.Free,
                mapOf(AudioQuality.Standard to BASE_HASH),
            ),
            source = sourceEvidence(hash = BASE_HASH),
        ).resolve(request(AudioQuality.Standard)) as DownloadSourceResult.Success).descriptor

        assertEquals(BASE_HASH, descriptor.providerRenditionHash)
        assertFalse(descriptor.providerHashIsVerifiedChecksum)
    }

    @Test
    fun contradictoryQualityMarker_doesNotOverrideActualMp3BitrateEvidence() = runBlocking {
        val descriptor = (repository(
            privilege = KugouDownloadPrivilegeEvidence(
                DownloadAccess.Free,
                emptyMap(),
            ),
            source = sourceEvidence(
                hash = HIGH_HASH,
                ext = "mp3",
                bitrate = 128_000,
                q = "high",
                isHashBackup = 1,
            ),
        ).resolve(request(AudioQuality.HiRes)) as DownloadSourceResult.Success).descriptor

        assertEquals(AudioQuality.HiRes, descriptor.requestedQuality)
        assertEquals(AudioQuality.Standard, descriptor.resolvedQuality)
        assertTrue(descriptor.providerFallback)
    }

    @Test
    fun uncorrelatedMarkerWithoutActualRenditionEvidence_resolvesUnknownNotRequestedTier() = runBlocking {
        val descriptor = (repository(
            privilege = KugouDownloadPrivilegeEvidence(DownloadAccess.Free, emptyMap()),
            source = sourceEvidence(
                hash = HIGH_HASH,
                ext = "aac",
                bitrate = 256_000,
                q = "high",
                isHashBackup = 1,
            ),
        ).resolve(request(AudioQuality.HiRes)) as DownloadSourceResult.Success).descriptor

        assertEquals(AudioQuality.Unknown, descriptor.resolvedQuality)
        assertTrue(descriptor.providerFallback)
    }

    @Test
    fun hiResMarkerAndUncorrelatedFlacContainer_resolveUnknown() = runBlocking {
        val descriptor = (repository(
            privilege = KugouDownloadPrivilegeEvidence(
                DownloadAccess.Free,
                mapOf(AudioQuality.HiRes to HIGH_HASH),
            ),
            source = sourceEvidence(
                hash = FLAC_HASH,
                ext = "flac",
                bitrate = 900_000,
                q = "high",
                isHashBackup = 1,
            ),
        ).resolve(request(AudioQuality.HiRes)) as DownloadSourceResult.Success).descriptor

        assertEquals(AudioQuality.Unknown, descriptor.resolvedQuality)
        assertTrue(descriptor.providerFallback)
    }

    @Test
    fun superQualityMarkerAndUncorrelatedFlacContainer_resolveUnknown() = runBlocking {
        val descriptor = (repository(
            privilege = KugouDownloadPrivilegeEvidence(
                DownloadAccess.Free,
                mapOf(AudioQuality.SuperQuality to HIGH_HASH),
            ),
            source = sourceEvidence(
                hash = FLAC_HASH,
                ext = "flac",
                bitrate = 900_000,
                q = "flac",
                isHashBackup = 1,
            ),
        ).resolve(request(AudioQuality.SuperQuality)) as DownloadSourceResult.Success).descriptor

        assertEquals(AudioQuality.Unknown, descriptor.resolvedQuality)
        assertTrue(descriptor.providerFallback)
    }

    @Test
    fun correlatedFlacHash_usesCorrelatedTierRatherThanContainerGuess() = runBlocking {
        val descriptor = (repository(
            privilege = KugouDownloadPrivilegeEvidence(
                DownloadAccess.Free,
                mapOf(AudioQuality.HiRes to FLAC_HASH),
            ),
            source = sourceEvidence(
                hash = FLAC_HASH,
                ext = "flac",
                bitrate = 900_000,
                q = "flac",
                isHashBackup = 0,
            ),
        ).resolve(request(AudioQuality.HiRes)) as DownloadSourceResult.Success).descriptor

        assertEquals(AudioQuality.HiRes, descriptor.resolvedQuality)
        assertEquals(DownloadContainerFamily.Flac, descriptor.containerFamily)
        assertFalse(descriptor.providerFallback)
    }

    @Test
    fun requestIdentity_normalizesProviderContentKeyForEqualityHashCodeAndResumeReconstruction() {
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")
        val upper = DownloadRequestIdentity(songRef, AudioQuality.Standard, "  ${BASE_HASH.uppercase()}  ")
        val lower = DownloadRequestIdentity(songRef, AudioQuality.Standard, BASE_HASH)

        assertEquals(BASE_HASH, upper.providerContentKey)
        assertEquals(lower, upper)
        assertEquals(lower.hashCode(), upper.hashCode())
        assertEquals(lower.stableId, upper.stableId)

        val oldSource = com.wenking.samoyedmusic.feature.download.DownloadSourceDescriptor(
            requestIdentity = upper,
            requestedQuality = AudioQuality.Standard,
            resolvedQuality = AudioQuality.Standard,
            providerRenditionHash = BASE_HASH,
            containerFamily = DownloadContainerFamily.Mp3,
            extension = "mp3",
            bitrate = 128_000,
            expectedFileSize = 8,
            durationMs = 1_000,
            sourceCandidates = listOf("https://fsandroid.kugou.com/old.mp3"),
            providerFallback = false,
        )
        val reconstructed = oldSource.copy(
            requestIdentity = lower,
            sourceCandidates = listOf("https://fsandroid.kugou.com/new.mp3"),
        )
        val partial = com.wenking.samoyedmusic.feature.download.DownloadPartialDescriptor.from(oldSource, 4)
        assertTrue(partial.isCompatibleWith(reconstructed))
    }

    private fun repository(
        privilege: KugouDownloadPrivilegeEvidence,
        source: KugouDownloadSourceEvidence,
    ) = KugouDownloadSourceRepository(
        privilegeDataSource = KugouDownloadPrivilegeDataSource { RemoteDataResult.Success(privilege) },
        sourceDataSource = KugouDownloadSourceDataSource { _, _ -> RemoteDataResult.Success(source) },
    )

    private fun request(quality: AudioQuality) = DownloadRequestIdentity(
        songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
        requestedQuality = quality,
        providerContentKey = BASE_HASH,
    )

    private fun sourceEvidence(
        status: Int = 1,
        errcode: Int? = null,
        errorCode: Int? = null,
        error: String? = null,
        hash: String = BASE_HASH,
        ext: String = "mp3",
        bitrate: Int = 128_000,
        size: Long = 8,
        q: String = "128",
        isHashBackup: Int = 0,
    ) = KugouDownloadSourceEvidence(
        status = status,
        errcode = errcode,
        errorCode = errorCode,
        error = error,
        urls = listOf("https://fsandroid.kugou.com/current.$ext"),
        backupUrls = listOf("https://fsmobile.kugou.com/current.$ext"),
        extName = ext,
        timeLength = 241_000,
        bitRate = bitrate,
        fileSize = size,
        hash = hash,
        privilegeStatus = 0,
        qualityMarker = q,
        failProcess = emptyList(),
        isHashBackup = isHashBackup,
    )

    private companion object {
        const val BASE_HASH = "e255c7511aed08294d531664b0be6805"
        const val HIGH_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val FLAC_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
}
