package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteWriteAction
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.accountFavoriteWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountResolvedPlaybackWriteSongEvidence
import com.wenking.samoyedmusic.feature.account.write.remote.AccountWriteDestinationContext
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRequestFactory
import com.wenking.samoyedmusic.playback.*
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouEffectiveRenditionTest {
    @Test
    fun effectiveSuperVipSourceContinuouslySuppliesCurrentFavoriteV7AddTuple() = runBlocking {
        val privilege = evidence(children = listOf(good("flac", SUPER, VIP3)))
        assertEquals(null, privilege.qualityHashes[AudioQuality.HiRes])
        assertEquals(PlaybackAccess.VipRequired, privilege.effectivePlaybackAccess(AudioQuality.SuperQuality))
        val canonical = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "2147483648")
        val requests = mutableListOf<Pair<AudioQuality?, String>>()
        var anonymousCalls = 0
        val returned = (KugouSourceResponseParser().parse(
            """{"status":1,"hash":"$SUPER","timeLength":210000,"fileSize":9876543,"bitRate":800000,"url":["https://cdn.example/effective.flac"],"extName":"flac"}""",
        ) as RemoteDataResult.Success).value
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(privilege) },
            sourceDataSource = KugouSourceDataSource { _, _ ->
                anonymousCalls++
                RemoteDataResult.Success(returned)
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, hash, quality ->
                requests += quality to hash
                KugouAuthenticatedTrackerDataResult.Success(returned)
            },
        )
        val request = RemotePlaybackSourceRequest(canonical, STANDARD, PlaybackAccess.Unresolved,
            AudioQuality.HiRes, albumAudioId = "audio-2147483648")
        val source = (repository.resolve(request) as RemotePlaybackSourceResult.Success).source
        assertEquals(AudioQuality.HiRes, request.requestedQuality)
        assertEquals(AudioQuality.SuperQuality, source.resolvedQuality)
        assertEquals(listOf(AudioQuality.SuperQuality to SUPER), requests)
        assertEquals(0, anonymousCalls)
        assertEquals(SUPER, returned.hash)
        assertEquals("https://cdn.example/effective.flac", source.uri)
        val tuple = requireNotNull(source.favoriteWriteMetadata)
        assertEquals(SUPER, tuple.providerHash)
        assertEquals(210000L, tuple.timelenMs)
        assertEquals(9876543L, tuple.sizeBytes)
        assertEquals(800000, tuple.providerBitrate)

        val song = Song(canonical.canonicalId(), STANDARD, "Effective fixture", "Artist", null, null,
            180000L, AudioQuality.HiRes, PlaybackAccess.Unresolved)
        val entry = PlaybackQueueEntry(PlaybackQueueEntryId("effective-favorite"), song, PlaybackQueueSource.RemoteCatalog)
        val current = mergePlaybackControllerState(
            PlaybackStructuralSnapshot(listOf(entry), 0, entry.occurrenceId,
                resolvedPlaybackQuality = source.resolvedQuality, favoriteWriteMetadata = tuple,
                playbackMode = PlaybackMode.Sequential, phase = PlaybackPhase.Ready, error = null),
            PlaybackControllerTiming(connected = true, phase = PlaybackPhase.Ready),
            emptyPlaybackControllerState(),
        )
        assertEquals(AudioQuality.SuperQuality, current.currentPlaybackQuality)
        assertEquals(tuple, current.currentFavoriteWriteMetadata)
        val resolved = requireNotNull(accountResolvedPlaybackWriteSongEvidence(current.currentSong, current.currentFavoriteWriteMetadata))
        // Competing older membership/requested-quality evidence must lose to the current resolved source.
        val stale = AccountWriteSong(canonical, STANDARD, song.title, 180000L, 123456L, 128000)
        val action = accountFavoriteWriteAction(true, false, AccountPlaylistMembershipPresentationState.Empty,
            canonical, stale, resolved) as AccountFavoriteWriteAction.Favorite
        assertEquals(resolved, action.song)
        assertEquals(SUPER, action.song.providerHash)
        assertEquals(tuple.timelenMs, action.song.timelenMs)
        assertEquals(tuple.sizeBytes, action.song.sizeBytes)
        assertEquals(tuple.providerBitrate, action.song.providerBitrate)
        val logical = KugouAccountWriteRequestFactory().addSong(AccountWriteDestinationContext("3003", 7, 1), action.song, -1.0)
        val item = JsonParser.parseString(logical.body!!).asJsonObject["data"].asJsonArray.single().asJsonObject
        assertEquals(SUPER.lowercase(), item["hash"].asString)
        assertTrue(item["mixsongid"].asJsonPrimitive.isNumber)
        assertEquals(2147483648L, item["mixsongid"].asLong)
        assertEquals(tuple.timelenMs, item["timelen"].asLong)
        assertEquals(tuple.sizeBytes, item["size"].asLong)
        assertEquals(800, item["bitrate"].asInt)
    }

    @Test
    fun asphyxia_missingHiResUsesSuperVipHashAndAuthenticatedSourceExactlyOnce() {
        checkSource(
            evidence(children = listOf(good("128", STANDARD, UNRESOLVED), good("320", HIGH, VIP3), good("flac", SUPER, VIP3))),
            AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, authenticated = true,
        )
    }

    @Test
    fun actualHiResWithRestrictedExactChildIsPreserved() {
        checkSource(
            evidence(children = listOf(good("flac", SUPER, FREE), good("high", HIRES, VIP3))),
            AudioQuality.HiRes, AudioQuality.HiRes, HIRES, authenticated = true,
        )
    }

    @Test
    fun onlyHighRenditionUsesHighQualityAndMatchingHash() {
        checkSource(evidence("320", HIGH, FREE), AudioQuality.HiRes, AudioQuality.HighQuality, HIGH, false)
    }

    @Test
    fun onlyStandardRenditionUsesStandard() {
        checkSource(evidence("128", STANDARD, FREE), AudioQuality.HiRes, AudioQuality.Standard, STANDARD, false)
    }

    @Test
    fun nearestLowerFreeChildUsesAnonymousSource() {
        checkSource(
            evidence(children = listOf(good("flac", SUPER, FREE), good("320", HIGH, VIP3))),
            AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, false,
        )
    }

    @Test
    fun nearestLowerPayType1UsesAuthenticatedSource() {
        checkSource(evidence(children = listOf(good("flac", SUPER, VIP1))), AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, true)
    }

    @Test
    fun nearestLowerPayType3UsesAuthenticatedSource() {
        checkSource(evidence(children = listOf(good("flac", SUPER, VIP3))), AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, true)
    }

    @Test
    fun noRelatedGoodsResolvesTopRenditionAndPreservesRestrictedTopFallback() {
        checkSource(evidence("320", HIGH, VIP1), AudioQuality.HiRes, AudioQuality.HighQuality, HIGH, true)
    }

    @Test
    fun noHiResChildButIndependentActualHiResHashPreventsDowngrade() {
        val privilege = evidence("high", HIRES, UNRESOLVED, listOf(good("flac", SUPER, VIP3)))
        assertEquals(PlaybackAccess.Unresolved, privilege.effectivePlaybackAccess(AudioQuality.HiRes))
        checkSource(privilege, AudioQuality.HiRes, AudioQuality.HiRes, HIRES, false)
    }

    @Test
    fun noHiResChildButIndependentActualHiResRetainsRestrictedTopAccess() {
        checkSource(
            evidence("high", HIRES, VIP3, listOf(good("flac", SUPER, FREE))),
            AudioQuality.HiRes, AudioQuality.HiRes, HIRES, true,
        )
    }

    @Test
    fun childPresenceWithoutHashDoesNotProveRenditionAvailability() {
        checkSource(
            evidence(children = listOf(good("high", "   ", VIP3), good("flac", SUPER, FREE))),
            AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, false,
        )
    }

    @Test
    fun highRequestedDoesNotUpgradeToAvailableSuper() {
        checkSource(
            evidence(children = listOf(good("flac", SUPER, VIP3))),
            AudioQuality.HighQuality, AudioQuality.Standard, STANDARD, false,
        )
    }

    @Test
    fun superRequestedUsesHighWhenSuperMissing() {
        checkSource(
            evidence(children = listOf(good("320", HIGH, FREE))),
            AudioQuality.SuperQuality, AudioQuality.HighQuality, HIGH, false,
        )
    }

    @Test
    fun duplicateQualityChildrenPairFirstHashWithFirstAccess() {
        val privilege = evidence(children = listOf(good("flac", SUPER, FREE), good("flac", OTHER, VIP3)))
        assertEquals(SUPER, privilege.qualityHashes[AudioQuality.SuperQuality])
        assertEquals(listOf(SUPER, OTHER), privilege.qualityPlaybackAccesses.map { it.hash })
        assertEquals(listOf(PlaybackAccess.Free, PlaybackAccess.VipRequired), privilege.qualityPlaybackAccesses.map { it.playbackAccess })
        assertEquals(PlaybackAccess.Free, privilege.effectivePlaybackAccess(AudioQuality.SuperQuality))
        checkSource(privilege, AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, false)
    }

    @Test
    fun duplicateRestrictedFirstChildCannotBeReplacedByLaterFreeHash() {
        checkSource(
            evidence(children = listOf(good("flac", SUPER, VIP1), good("flac", OTHER, FREE))),
            AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, true,
        )
    }

    @Test
    fun firstExactChildHashWinsOverDifferentTopHashOfSameQuality() {
        checkSource(
            evidence("flac", OTHER, VIP3, listOf(good("flac", SUPER, FREE))),
            AudioQuality.SuperQuality, AudioQuality.SuperQuality, SUPER, false,
        )
    }

    @Test
    fun restrictedRequestAuthoritySurvivesFreeEffectiveChild() {
        checkSource(
            evidence(children = listOf(good("flac", SUPER, FREE))),
            AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, true, PlaybackAccess.VipRequired,
        )
    }

    @Test
    fun globalPrivilege8TupleRemainsUnresolved() {
        assertEquals(PlaybackAccess.Unresolved, mapPlaybackAccess(1, 8, 0, 0))
        checkSource(evidence(), AudioQuality.HiRes, AudioQuality.Standard, STANDARD, false)
    }

    @Test
    fun emptyHashEvidencePreservesExistingUnknownAvailabilityBehavior() {
        checkSource(evidence("128", "  ", FREE), AudioQuality.HiRes, AudioQuality.HiRes, STANDARD, false, expectedResolved = null)
    }

    @Test
    fun nullPreferencePreservesExistingSourceDefault() {
        checkSource(evidence("128", STANDARD, FREE), null, null, STANDARD, false, expectedResolved = AudioQuality.Standard)
    }

    @Test
    fun soundsLikeSomewhereExactHiResKeepsAuthenticatedOneAnonymousZero() {
        checkSource(
            evidence(children = listOf(good("128", STANDARD, UNRESOLVED), good("320", HIGH, VIP3), good("flac", SUPER, VIP3), good("high", HIRES, VIP3))),
            AudioQuality.HiRes, AudioQuality.HiRes, HIRES, true,
        )
    }

    @Test
    fun duplicateReturnedHashStillIdentifiesRenditionTruthfully() {
        val privilege = evidence(children = listOf(good("flac", SUPER, FREE), good("flac", OTHER, VIP3)))
        val source = source(OTHER)
        assertEquals(AudioQuality.SuperQuality, resolveKugouQuality(source, privilege))
    }

    @Test
    fun orderedExactChildHashIsAuthoritativeOverLossyHashProjection() {
        val privilege = evidence(children = listOf(good("flac", SUPER, FREE), good("flac", OTHER, VIP3)))
            .copy(qualityHashes = mapOf(AudioQuality.SuperQuality to OTHER))
        checkSource(privilege, AudioQuality.HiRes, AudioQuality.SuperQuality, SUPER, false)
    }

    @Test
    fun knownHiResHashCannotBeSentWithUnavailableSuperQuality() {
        checkKnownIncompatibleHash(evidence("high", HIRES, FREE))
    }

    @Test
    fun knownTopHiResHashCannotBeLostWhenChildSuppliesDifferentHiResHash() {
        checkKnownIncompatibleHash(evidence("high", HIRES, FREE, listOf(good("high", OTHER, FREE))))
    }

    @Test
    fun returnedTopHashStillIdentifiesQualityWhenExactChildHasDifferentHash() {
        val privilege = evidence("high", HIRES, FREE, listOf(good("high", OTHER, FREE)))
        assertEquals(AudioQuality.HiRes, resolveKugouQuality(source(HIRES), privilege))
    }

    private fun checkKnownIncompatibleHash(privilege: KugouPrivilegeEvidence) = runBlocking {
        val calls = mutableListOf<String>()
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { RemoteDataResult.Success(privilege) },
            sourceDataSource = KugouSourceDataSource { hash, _ ->
                calls += "anonymous"
                RemoteDataResult.Success(source(hash))
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { _, _, hash, _ ->
                calls += "authenticated"
                KugouAuthenticatedTrackerDataResult.Success(source(hash))
            },
        )
        listOf(PlaybackAccess.Unresolved, PlaybackAccess.VipRequired).forEach { requestAccess ->
            val result = repository.resolve(
                RemotePlaybackSourceRequest(
                    catalogRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "12345"),
                    fileHash = HIRES,
                    playbackAccess = requestAccess,
                    requestedQuality = AudioQuality.SuperQuality,
                    albumAudioId = "audio-12345",
                ),
            )
            assertEquals(RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing), result)
            assertTrue(calls.isEmpty())
        }
    }

    private fun checkSource(
        privilege: KugouPrivilegeEvidence,
        requested: AudioQuality?,
        expectedQuality: AudioQuality?,
        expectedHash: String,
        authenticated: Boolean,
        requestAccess: PlaybackAccess = PlaybackAccess.Unresolved,
        expectedResolved: AudioQuality? = expectedQuality,
    ) = runBlocking {
        val anonymousRequests = mutableListOf<Pair<AudioQuality?, String>>()
        val authenticatedRequests = mutableListOf<Pair<AudioQuality?, String>>()
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource { hash ->
                assertEquals(STANDARD, hash)
                RemoteDataResult.Success(privilege)
            },
            sourceDataSource = KugouSourceDataSource { hash, quality ->
                anonymousRequests += quality to hash
                RemoteDataResult.Success(source(hash))
            },
            authenticatedSourceDataSource = KugouAuthenticatedSourceDataSource { audioId, albumId, hash, quality ->
                assertEquals("audio-12345", audioId)
                assertEquals("album-67890", albumId)
                authenticatedRequests += quality to hash
                KugouAuthenticatedTrackerDataResult.Success(source(hash))
            },
        )
        val request = RemotePlaybackSourceRequest(
            catalogRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "12345"),
            fileHash = STANDARD,
            playbackAccess = requestAccess,
            requestedQuality = requested,
            albumAudioId = "audio-12345",
            albumId = "album-67890",
        )
        val result = repository.resolve(request)
        assertTrue(result is RemotePlaybackSourceResult.Success)
        assertEquals(if (authenticated) emptyList() else listOf(expectedQuality to expectedHash), anonymousRequests)
        assertEquals(if (authenticated) listOf(expectedQuality to expectedHash) else emptyList(), authenticatedRequests)
        assertEquals(expectedResolved, (result as RemotePlaybackSourceResult.Success).source.resolvedQuality)
        assertEquals(requested, request.requestedQuality)
    }

    private fun evidence(
        topQuality: String = "128",
        topHash: String = STANDARD,
        topAccess: String = UNRESOLVED,
        children: List<String> = emptyList(),
    ): KugouPrivilegeEvidence {
        val body = """{"status":1,"error_code":0,"data":[{"quality":"$topQuality","hash":"${topHash.uppercase()}",$topAccess,"relate_goods":[${children.joinToString(",")}]}]}"""
        return (KugouPrivilegeResponseParser().parse(body) as RemoteDataResult.Success).value
    }

    private fun good(quality: String, hash: String, access: String): String =
        """{"quality":"$quality","hash":"${hash.uppercase()}",$access}"""

    private fun source(hash: String): KugouSourceEvidence =
        (KugouSourceResponseParser().parse(
            """{"status":1,"hash":"$hash","url":["https://cdn.example/rendition.flac"],"extName":"flac","bitRate":800000}""",
        ) as RemoteDataResult.Success).value

    private companion object {
        const val STANDARD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val HIGH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val SUPER = "cccccccccccccccccccccccccccccccc"
        const val HIRES = "dddddddddddddddddddddddddddddddd"
        const val OTHER = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
        const val FREE = "\"status\":1,\"privilege\":0,\"fail_process\":0,\"pay_type\":0"
        const val UNRESOLVED = "\"status\":1,\"privilege\":8,\"fail_process\":0,\"pay_type\":0"
        const val VIP1 = "\"status\":0,\"privilege\":10,\"fail_process\":12,\"pay_type\":1"
        const val VIP3 = "\"status\":0,\"privilege\":10,\"fail_process\":12,\"pay_type\":3"
    }
}
