package com.wenking.samoyedmusic.data.remote.kugou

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
