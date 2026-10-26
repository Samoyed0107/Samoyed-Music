package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceAuthorityScope
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewerDownloadIdentityTest {
    @Test fun standardWithoutAccountAuthorityDoesNotUseAnonymousPrivilegeOrSource() = runBlocking {
        var anonymousCalls = 0
        val repository = KugouDownloadSourceRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                anonymousCalls++
                RemoteDataResult.Success(privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free)))
            },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                anonymousCalls++
                RemoteDataResult.Success(sourceEvidence())
            },
        )
        assertEquals(
            DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)),
            repository.resolve(request(AudioQuality.Standard)),
        )
        assertEquals(0, anonymousCalls)
    }

    private fun nativeRequest() = DownloadRequestIdentity(null, AudioQuality.Standard, BASE_HASH,
        com.wenking.samoyedmusic.feature.download.ProviderNativeAlbumDownloadIdentity(41, 52, 63))

    @Test fun nativeFreeStandardUsesAnonymousHashAndRetainsNativeRequest() = runBlocking {
        var anonymousCalls = 0
        val request = nativeRequest()
        val repository = fixtureRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource { hash ->
                assertEquals(BASE_HASH, hash)
                RemoteDataResult.Success(privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free)))
            },
            sourceDataSource = KugouDownloadSourceDataSource { hash, quality ->
                anonymousCalls++
                assertEquals(BASE_HASH, hash)
                assertEquals(AudioQuality.Standard, quality)
                RemoteDataResult.Success(sourceEvidence())
            },
            authenticatedSourceDataSource = KugouAuthenticatedDownloadSourceDataSource { _, _, _ -> error("No Standard auth borrowing") },
        )
        val result = repository.resolve(request) as DownloadSourceResult.Success
        assertEquals(1, anonymousCalls)
        assertEquals(request, result.descriptor.requestIdentity)
        assertEquals(BASE_HASH, result.descriptor.providerRenditionHash)
    }

    @Test fun nativeVipAuthUnavailableAndUnresolvedNeverDispatchEitherSource() = runBlocking {
        listOf(DownloadAccess.VipRequired, DownloadAccess.AuthRequired, DownloadAccess.Unavailable(), DownloadAccess.Unresolved).forEach { access ->
            val repository = fixtureRepository(
                privilegeDataSource = KugouDownloadPrivilegeDataSource {
                    RemoteDataResult.Success(privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, access)))
                },
                sourceDataSource = KugouDownloadSourceDataSource { _, _ -> error("Restricted native anonymous source") },
                authenticatedSourceDataSource = KugouAuthenticatedDownloadSourceDataSource { _, _, _ -> error("Native cannot borrow Standard auth") },
            )
            assertEquals(DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(access)), repository.resolve(nativeRequest()))
        }
    }

    @Test fun nativeRequiresExactStandardPrivilegeBeforeSourceAndRejectsChangedResolvedHash() = runBlocking {
        listOf(privilegeEvidence(), privilegeEvidence(capability(AudioQuality.Standard, HIGH_HASH, DownloadAccess.Free))).forEach { privilege ->
            val repository = fixtureRepository(
                privilegeDataSource = KugouDownloadPrivilegeDataSource { RemoteDataResult.Success(privilege) },
                sourceDataSource = KugouDownloadSourceDataSource { _, _ -> error("Unverified hash must not dispatch") },
            )
            assertTrue((repository.resolve(nativeRequest()) as DownloadSourceResult.Failure).failure is DownloadSourceFailure.InvalidSource)
        }
        val changed = repository(
            privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free), capability(AudioQuality.HighQuality, HIGH_HASH, DownloadAccess.Free)),
            sourceEvidence(hash = HIGH_HASH, bitrate = 320_000),
        ).resolve(nativeRequest()) as DownloadSourceResult.Failure
        assertTrue(changed.failure is DownloadSourceFailure.InvalidSource)
    }

    @Test
    fun absentHiResCannotResolveUsingStandardPermission() = runBlocking {
        val result = repository(
            privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free)),
            sourceEvidence(isHashBackup = 1),
        ).resolve(request(AudioQuality.HiRes))
        assertTrue((result as DownloadSourceResult.Failure).failure is DownloadSourceFailure.InvalidSource)
    }

    @Test
    fun standardAnd320Requests_preserveRequestedAndResolvedTruthWhenProviderMatches() = runBlocking {
        listOf(
            Triple(AudioQuality.Standard, BASE_HASH, 128_000),
            Triple(AudioQuality.HighQuality, HIGH_HASH, 320_000),
        ).forEach { (quality, hash, bitrate) ->
            val descriptor = (repository(
                privilege = privilegeEvidence(
                    capability(quality, hash, DownloadAccess.Free),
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
            privilege = privilegeEvidence(
                capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free),
                capability(AudioQuality.SuperQuality, FLAC_HASH, DownloadAccess.Free),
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
        val restrictedRepository = fixtureRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Success(
                    privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.VipRequired)),
                )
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

        val networkRepository = fixtureRepository(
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
    fun restrictedDownload_usesAuthenticatedTrackerWhenAvailable_andFreeDownloadRemainsAnonymous() = runBlocking {
        val restrictedRequest = request(AudioQuality.HighQuality)
        var authenticatedCalls = 0
        val restricted = fixtureRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Success(
                    privilegeEvidence(capability(AudioQuality.HighQuality, HIGH_HASH, DownloadAccess.VipRequired)),
                )
            },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                error("Restricted Download must not use anonymous source.")
            },
            authenticatedSourceDataSource = identityAwareAuthenticatedSource { _, requestedQuality, lookup ->
                assertEquals(requireNotNull(restrictedRequest.songRef).nativeId, lookup.mixSongId)
                assertEquals(AudioQuality.HighQuality, requestedQuality)
                authenticatedCalls += 1
                KugouAuthenticatedTrackerDataResult.Success(
                    sourceEvidence(hash = HIGH_HASH, bitrate = 320_000, q = "320"),
                )
            },
        ).resolve(restrictedRequest)

        assertTrue(restricted is DownloadSourceResult.Success)
        assertEquals(
            DownloadSourceAuthorityScope.CurrentAccountSession,
            (restricted as DownloadSourceResult.Success).descriptor.authorityScope,
        )
        assertEquals(1, authenticatedCalls)

        val free = fixtureRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Success(
                    privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free)),
                )
            },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ -> RemoteDataResult.Success(sourceEvidence()) },
            authenticatedSourceDataSource = KugouAuthenticatedDownloadSourceDataSource { _, _, _ ->
                error("Free Download must preserve the anonymous source path.")
            },
        ).resolve(request(AudioQuality.Standard))

        assertTrue(free is DownloadSourceResult.Success)
        assertEquals(
            DownloadSourceAuthorityScope.CurrentAccountSession,
            (free as DownloadSourceResult.Success).descriptor.authorityScope,
        )
    }

    @Test
    fun restrictedStandardDownload_hydratesMixSongIdBeforeTrackerAlbumAudioUse() = runBlocking {
        val restrictedRequest = request(AudioQuality.HighQuality)
        var observedLookup: KugouAudioIdentityLookup? = null
        val authenticated = object : KugouAuthenticatedDownloadSourceDataSource {
            override suspend fun fetch(
                albumAudioId: String,
                fileHash: String,
                requestedQuality: AudioQuality,
            ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
                error("Identity-aware Standard Download must not dispatch the legacy tracker adapter.")

            override suspend fun fetchWithIdentity(
                fileHash: String,
                requestedQuality: AudioQuality,
                identityLookup: KugouAudioIdentityLookup,
            ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> {
                assertEquals(HIGH_HASH, fileHash)
                assertEquals(AudioQuality.HighQuality, requestedQuality)
                observedLookup = identityLookup
                return KugouAuthenticatedTrackerDataResult.Success(
                    sourceEvidence(hash = HIGH_HASH, bitrate = 320_000, size = 54_321L, q = "320"),
                )
            }
        }
        val result = fixtureRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Success(
                    privilegeEvidence(
                        capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free),
                        capability(AudioQuality.HighQuality, HIGH_HASH, DownloadAccess.VipRequired),
                    ),
                )
            },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                error("Restricted Download must not use anonymous source.")
            },
            authenticatedSourceDataSource = authenticated,
        ).resolve(restrictedRequest) as DownloadSourceResult.Success

        val lookup = requireNotNull(observedLookup)
        assertEquals(requireNotNull(restrictedRequest.songRef).nativeId, lookup.mixSongId)
        assertEquals(BASE_HASH, lookup.expectedStandardHash)
        assertEquals(HIGH_HASH, lookup.expectedQualityHashes[AudioQuality.HighQuality])
        assertEquals(54_321L, result.descriptor.expectedFileSize)
        assertEquals(AudioQuality.HighQuality, result.descriptor.resolvedQuality)
    }

    @Test
    fun authenticatedDownloadUnavailableOrStale_mapsToAuthRequiredNotGenericNetwork() = runBlocking {
        listOf(
            KugouAuthenticatedTrackerFailure.LoggedOut,
            KugouAuthenticatedTrackerFailure.StaleSession,
        ).forEach { authFailure ->
            val repository = fixtureRepository(
                privilegeDataSource = KugouDownloadPrivilegeDataSource {
                    RemoteDataResult.Success(
                        privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.AuthRequired)),
                    )
                },
                sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                    error("Auth-required Download must not use anonymous source.")
                },
                authenticatedSourceDataSource = identityAwareAuthenticatedSource { _, _, _ ->
                    KugouAuthenticatedTrackerDataResult.Failure(authFailure)
                },
            )

            assertEquals(
                DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)),
                repository.resolve(request(AudioQuality.Standard)),
            )
        }
    }

    @Test
    fun requestedRestrictedTier_cannotInheritBaseFreeAccess() = runBlocking {
        var sourceFetched = false
        val repository = fixtureRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Success(
                    privilegeEvidence(
                        capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free),
                        capability(AudioQuality.HighQuality, HIGH_HASH, DownloadAccess.VipRequired),
                    ),
                )
            },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                sourceFetched = true
                RemoteDataResult.Success(sourceEvidence(hash = HIGH_HASH, bitrate = 320_000, q = "320"))
            },
        )

        val result = repository.resolve(request(AudioQuality.HighQuality))

        assertEquals(
            DownloadSourceResult.Failure(DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)),
            result,
        )
        assertFalse(sourceFetched)
    }

    @Test
    fun requestedFreeTier_cannotInheritUnrelatedRestrictedTier() = runBlocking {
        val descriptor = (repository(
            privilege = privilegeEvidence(
                capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.VipRequired),
                capability(AudioQuality.HighQuality, HIGH_HASH, DownloadAccess.Free),
            ),
            source = sourceEvidence(hash = HIGH_HASH, bitrate = 320_000, q = "320"),
        ).resolve(request(AudioQuality.HighQuality)) as DownloadSourceResult.Success).descriptor

        assertEquals(AudioQuality.HighQuality, descriptor.requestedQuality)
        assertEquals(AudioQuality.HighQuality, descriptor.resolvedQuality)
        assertEquals(HIGH_HASH, descriptor.providerRenditionHash)
        assertFalse(descriptor.providerFallback)
    }

    @Test
    fun absentHiResNeverInheritsStandardFreeOrVipPermission() = runBlocking {
        for (access in listOf(DownloadAccess.Free, DownloadAccess.VipRequired)) {
            val result = repository(
                privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, access)),
                sourceEvidence(isHashBackup = 1),
            ).resolve(request(AudioQuality.HiRes))
            assertTrue((result as DownloadSourceResult.Failure).failure is DownloadSourceFailure.InvalidSource)
        }
    }

    @Test
    fun providerRisk20028_mapsToRiskVerificationInsteadOfDeviceSpecificAccessRestriction() = runBlocking {
        val result = repository(
            privilege = privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free)),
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
            privilege = privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free)),
            source = sourceEvidence(status = 2, errcode = 20006, error = "illegal key"),
        ).resolve(request(AudioQuality.Standard))
        val sourceMissing = repository(
            privilege = privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free)),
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
    fun rejectedOrMalformedCandidates_areInvalidSourceNotConfirmedMissing() = runBlocking {
        listOf(
            listOf("ftp://fsandroid.kugou.com/current.mp3"),
            listOf("https://[malformed"),
            listOf(""),
        ).forEach { urls ->
            val result = repository(
                privilege = privilegeEvidence(
                    capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free),
                ),
                source = sourceEvidence(urls = urls, backupUrls = emptyList()),
            ).resolve(request(AudioQuality.Standard)) as DownloadSourceResult.Failure

            assertTrue(result.failure is DownloadSourceFailure.InvalidSource)
            assertFalse(result.failure is DownloadSourceFailure.SourceMissing)
        }
    }

    @Test
    fun omittedCandidates_areInvalidResponseNotConfirmedMissing() = runBlocking {
        val result = repository(
            privilege = privilegeEvidence(
                capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free),
            ),
            source = sourceEvidence(urls = emptyList(), backupUrls = emptyList()),
        ).resolve(request(AudioQuality.Standard)) as DownloadSourceResult.Failure

        assertEquals(DownloadSourceFailure.InvalidResponse, result.failure)
        assertFalse(result.failure is DownloadSourceFailure.SourceMissing)
    }

    @Test
    fun requestIdentity_isStableAndDoesNotContainEphemeralUrl() {
        val first = request(AudioQuality.HighQuality)
        val second = request(AudioQuality.HighQuality)

        assertEquals(first.stableId, second.stableId)
        assertTrue(first.stableId.contains(requireNotNull(first.songRef).canonicalId()))
        assertTrue(first.stableId.contains(BASE_HASH))
        assertFalse(first.stableId.contains("http"))
    }

    @Test
    fun providerHash_isRenditionIdentityNotContentChecksumClaim() = runBlocking {
        val descriptor = (repository(
            privilege = privilegeEvidence(
                capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free),
            ),
            source = sourceEvidence(hash = BASE_HASH),
        ).resolve(request(AudioQuality.Standard)) as DownloadSourceResult.Success).descriptor

        assertEquals(BASE_HASH, descriptor.providerRenditionHash)
        assertFalse(descriptor.providerHashIsVerifiedChecksum)
    }

    @Test
    fun unadvertisedStandardLikeSourceHash_failsClosedInsteadOfInheritingStandardFreeAccess() = runBlocking {
        val result = repository(
            privilege = privilegeEvidence(
                capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free),
            ),
            source = sourceEvidence(
                hash = HIGH_HASH,
                ext = "mp3",
                bitrate = 128_000,
                q = "128",
                isHashBackup = 1,
            ),
        ).resolve(request(AudioQuality.Standard))

        assertEquals(
            DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource(
                    "Resolved provider rendition is not advertised by Download privilege.",
                ),
            ),
            result,
        )
    }

    @Test
    fun unadvertisedAacSourceHash_failsClosedInsteadOfResolvingUnknown() = runBlocking {
        val result = repository(
            privilege = privilegeEvidence(capability(AudioQuality.Standard, BASE_HASH, DownloadAccess.Free)),
            source = sourceEvidence(
                hash = HIGH_HASH,
                ext = "aac",
                bitrate = 256_000,
                q = "high",
                isHashBackup = 1,
            ),
        ).resolve(request(AudioQuality.Standard))

        assertEquals(
            DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource(
                    "Resolved provider rendition is not advertised by Download privilege.",
                ),
            ),
            result,
        )
    }

    @Test
    fun hiResMarkerWithDifferentAdvertisedFlacHash_failsClosed() = runBlocking {
        val result = repository(
            privilege = privilegeEvidence(
                capability(AudioQuality.HiRes, HIGH_HASH, DownloadAccess.Free),
            ),
            source = sourceEvidence(
                hash = FLAC_HASH,
                ext = "flac",
                bitrate = 900_000,
                q = "high",
                isHashBackup = 1,
            ),
        ).resolve(request(AudioQuality.HiRes))

        assertEquals(
            DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource(
                    "Resolved provider rendition is not advertised by Download privilege.",
                ),
            ),
            result,
        )
    }

    @Test
    fun superQualityMarkerWithDifferentAdvertisedFlacHash_failsClosed() = runBlocking {
        val result = repository(
            privilege = privilegeEvidence(
                capability(AudioQuality.SuperQuality, HIGH_HASH, DownloadAccess.Free),
            ),
            source = sourceEvidence(
                hash = FLAC_HASH,
                ext = "flac",
                bitrate = 900_000,
                q = "flac",
                isHashBackup = 1,
            ),
        ).resolve(request(AudioQuality.SuperQuality))

        assertEquals(
            DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource(
                    "Resolved provider rendition is not advertised by Download privilege.",
                ),
            ),
            result,
        )
    }

    @Test
    fun correlatedFlacHash_usesCorrelatedTierRatherThanContainerGuess() = runBlocking {
        val descriptor = (repository(
            privilege = privilegeEvidence(
                capability(AudioQuality.HiRes, FLAC_HASH, DownloadAccess.Free),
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

    private fun identityAwareAuthenticatedSource(
        block: suspend (
            fileHash: String,
            requestedQuality: AudioQuality,
            identityLookup: KugouAudioIdentityLookup,
        ) -> KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence>,
    ): KugouAuthenticatedDownloadSourceDataSource =
        object : KugouAuthenticatedDownloadSourceDataSource {
            override suspend fun fetch(
                albumAudioId: String,
                fileHash: String,
                requestedQuality: AudioQuality,
            ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
                error("Identity-aware Standard Download must not use a caller-supplied AlbumAudioID.")

            override suspend fun fetchWithIdentity(
                fileHash: String,
                requestedQuality: AudioQuality,
                identityLookup: KugouAudioIdentityLookup,
            ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
                block(fileHash, requestedQuality, identityLookup)
        }

    private fun fixtureRepository(
        privilegeDataSource: KugouDownloadPrivilegeDataSource,
        sourceDataSource: KugouDownloadSourceDataSource,
        authenticatedSourceDataSource: KugouAuthenticatedDownloadSourceDataSource? = null,
    ) = KugouDownloadSourceRepository(
        privilegeDataSource = privilegeDataSource,
        sourceDataSource = sourceDataSource,
        authenticatedSourceDataSource = authenticatedSourceDataSource,
        standardPrivilegeAuthority = fixtureStandardAuthority(privilegeDataSource),
    )

    private fun repository(
        privilege: KugouDownloadPrivilegeEvidence,
        source: KugouDownloadSourceEvidence,
    ) = fixtureRepository(
        privilegeDataSource = KugouDownloadPrivilegeDataSource { RemoteDataResult.Success(privilege) },
        sourceDataSource = KugouDownloadSourceDataSource { _, _ -> RemoteDataResult.Success(source) },
    )

    private fun privilegeEvidence(
        vararg renditions: KugouDownloadRenditionEvidence,
    ) = KugouDownloadPrivilegeEvidence(
        renditions = renditions.associateBy { it.capability.quality },
    )

    private fun capability(
        quality: AudioQuality,
        hash: String,
        access: DownloadAccess,
    ) = KugouDownloadRenditionEvidence(
        capability = DownloadQualityCapability(
            quality = quality,
            providerRenditionHash = hash,
            access = access,
        ),
        providerPrivilege = KugouDownloadProviderPrivilege(
            status = null,
            privilege = null,
            failProcess = null,
            payType = null,
        ),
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
        urls: List<String> = listOf("https://fsandroid.kugou.com/current.$ext"),
        backupUrls: List<String> = listOf("https://fsmobile.kugou.com/current.$ext"),
    ) = KugouDownloadSourceEvidence(
        status = status,
        errcode = errcode,
        errorCode = errorCode,
        error = error,
        urls = urls,
        backupUrls = backupUrls,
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

    private suspend fun reviewerResolve(quality:AudioQuality,field:String,observed:String):DownloadSourceResult {
        val hashes=mapOf(AudioQuality.Standard to BASE_HASH,AudioQuality.HighQuality to HIGH_HASH,
            AudioQuality.SuperQuality to FLAC_HASH,AudioQuality.HiRes to "dddddddddddddddddddddddddddddddd")
        val selectedField=mapOf(AudioQuality.HighQuality to "hash_320",AudioQuality.SuperQuality to "hash_flac",AudioQuality.HiRes to "hash_high").getValue(quality)
        val selectedExtra=if(selectedField==field) "" else ",\"$selectedField\":\"${hashes.getValue(quality)}\""
        val body="""{"status":1,"data":[{"base":{"album_audio_id":222},"audio_info":{"hash":"$BASE_HASH","$field":"$observed"$selectedExtra}}]}"""
        val evidence=privilegeEvidence(*hashes.map{(q,h)->capability(q,h,DownloadAccess.VipRequired)}.toTypedArray())
        return fixtureRepository(
            privilegeDataSource=KugouDownloadPrivilegeDataSource{RemoteDataResult.Success(evidence)},
            sourceDataSource=KugouDownloadSourceDataSource{_,_->error("Restricted cannot use anonymous")},
            authenticatedSourceDataSource=identityAwareAuthenticatedSource{_,selected,lookup ->
                val parsed=com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityResponseParser().parseDetailed(body,lookup)
                println("requested=$selected strict=${lookup.strictQualityHashes} expectedTiers=${lookup.expectedQualityHashes.keys} parsed=$parsed")
                when(parsed) {
                    is com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityParseResult.Failure -> KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse)
                    is com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityParseResult.Success -> KugouAuthenticatedTrackerDataResult.Success(sourceEvidence(hash=hashes.getValue(selected),bitrate=320_000,q="320"))
                }
            }
        ).resolve(request(quality))
    }
    @Test fun reviewerExactHqMalformedRejects()=runBlocking {
        assertTrue(reviewerResolve(AudioQuality.HighQuality,"hash_320","broken") is DownloadSourceResult.Failure)
    }
    @Test fun reviewerExactSqMismatchRejects()=runBlocking {
        assertTrue(reviewerResolve(AudioQuality.SuperQuality,"hash_flac",HIGH_HASH) is DownloadSourceResult.Failure)
    }
    @Test fun reviewerExactHiResMalformedRejects()=runBlocking {
        assertTrue(reviewerResolve(AudioQuality.HiRes,"hash_high","broken") is DownloadSourceResult.Failure)
    }
    @Test fun reviewerExactHqMustSurviveUnrelatedHiResMalformed()=runBlocking {
        assertTrue("Unused HiRes malformed must not kill exact HQ Download",reviewerResolve(AudioQuality.HighQuality,"hash_high","broken") is DownloadSourceResult.Success)
    }
    @Test fun reviewerExactHqMustSurviveUnrelatedHiResMismatch()=runBlocking {
        assertTrue("Unused HiRes mismatch must not kill exact HQ Download",reviewerResolve(AudioQuality.HighQuality,"hash_high",FLAC_HASH) is DownloadSourceResult.Success)
    }}
