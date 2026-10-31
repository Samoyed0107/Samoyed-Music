package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouQualityPlaybackAccessEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LiteVipRenditionSelectionTest {
    private fun child(q: AudioQuality, hash: Char?, access: PlaybackAccess) =
        KugouQualityPlaybackAccessEvidence(q, access, hash?.toString()?.repeat(32))

    @Test fun everyOrdinaryTierKeepsItsOwnExactHash() {
        val tiers = listOf(
            AudioQuality.Standard to 'a',
            AudioQuality.HighQuality to 'b',
            AudioQuality.SuperQuality to 'c',
            AudioQuality.HiRes to 'd',
        )
        val source = KugouPrivilegeEvidence(
            PlaybackAccess.Free,
            emptyMap(),
            tiers.map { (quality, hash) -> child(quality, hash, PlaybackAccess.Free) },
        )
        tiers.forEach { (quality, hash) ->
            assertEquals(
                LiteVipRenditionDecision.Selected(
                    LiteVipRendition(quality, hash.toString().repeat(32), PlaybackAccess.Free),
                ),
                source.selectLiteVipRendition(quality, LiteVipQualityIntent.EXACT_MANUAL) { true },
            )
        }
    }

    @Test fun fallbackUsesExactLowerTierHashWithPermission() {
        val source = KugouPrivilegeEvidence(
            PlaybackAccess.Unresolved, emptyMap(), listOf(
                child(AudioQuality.HiRes, 'a', PlaybackAccess.VipRequired),
                child(AudioQuality.SuperQuality, 'b', PlaybackAccess.Free),
            ),
        )
        assertEquals(
            LiteVipRenditionDecision.Selected(LiteVipRendition(AudioQuality.SuperQuality, "b".repeat(32), PlaybackAccess.Free)),
            source.selectLiteVipRendition(AudioQuality.HiRes, LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK) { it.access == PlaybackAccess.Free },
        )
    }

    @Test fun exactManualCannotSilentlyDowngrade() {
        val source = KugouPrivilegeEvidence(PlaybackAccess.Free, emptyMap(), listOf(child(AudioQuality.SuperQuality, 'b', PlaybackAccess.Free)))
        assertEquals(LiteVipRenditionDecision.NoProvenAuthorizedRendition,
            source.selectLiteVipRendition(AudioQuality.HiRes, LiteVipQualityIntent.EXACT_MANUAL) { true })
    }

    @Test fun missingHiResChildStillUsesIndependentTopHiResEvidenceBeforeLowerTier() {
        val source = KugouPrivilegeEvidence(
            playbackAccess = PlaybackAccess.Free,
            qualityHashes = emptyMap(),
            qualityPlaybackAccesses = listOf(
                child(AudioQuality.SuperQuality, 'b', PlaybackAccess.Free),
            ),
            topRenditionEvidence = child(AudioQuality.HiRes, 'd', PlaybackAccess.Free),
        )
        assertEquals(
            LiteVipRenditionDecision.Selected(
                LiteVipRendition(AudioQuality.HiRes, "d".repeat(32), PlaybackAccess.Free),
            ),
            source.selectLiteVipRendition(
                AudioQuality.HiRes,
                LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK,
            ) { true },
        )
    }

    @Test fun unknownAccessAndMissingHashAreNotAuthorized() {
        val source = KugouPrivilegeEvidence(PlaybackAccess.Free, emptyMap(), listOf(
            child(AudioQuality.HiRes, 'a', PlaybackAccess.Unresolved),
            child(AudioQuality.SuperQuality, null, PlaybackAccess.Free),
        ))
        assertEquals(LiteVipRenditionDecision.NoProvenAuthorizedRendition,
            source.selectLiteVipRendition(AudioQuality.HiRes, LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK) { true })
    }

    @Test fun providerAttemptOptInCanCarryUnresolvedExactRowWithoutChangingDefaultSelector() {
        val evidence = LitePrivilegeEvidence(
            providerStatus = 1,
            providerErrorCode = 0,
            providerErrorMessage = null,
            top = LitePrivilegeRenditionEvidence(
                quality = AudioQuality.Standard,
                level = 2,
                hash = "a".repeat(32),
                status = 1,
                privilege = 0,
                failProcess = 0,
                payType = 0,
                albumAudioId = "222",
                grant = null,
            ),
            orderedRelateGoods = listOf(
                LitePrivilegeRenditionEvidence(
                    quality = AudioQuality.SuperQuality,
                    level = 5,
                    hash = "b".repeat(32),
                    status = 0,
                    privilege = 10,
                    failProcess = 4,
                    payType = 2,
                    albumAudioId = "222",
                    grant = null,
                ),
            ),
        )
        assertEquals(
            null,
            evidence.selectLiteVipRenditionEvidence(
                AudioQuality.SuperQuality,
                LiteVipQualityIntent.EXACT_MANUAL,
            ) { true },
        )
        val selected = evidence.selectLiteVipRenditionEvidence(
            AudioQuality.SuperQuality,
            LiteVipQualityIntent.EXACT_MANUAL,
            allowUnresolvedProviderAttempt = true,
        ) { it.access == PlaybackAccess.Unresolved }
        assertNotNull(selected)
        assertEquals(PlaybackAccess.Unresolved, selected!!.rendition.access)
        assertEquals("b".repeat(32), selected.rendition.hash)
    }

    @Test fun neverCrossPairsOrderedDuplicateHashAndAccess() {
        val source = KugouPrivilegeEvidence(PlaybackAccess.Unresolved, mapOf(AudioQuality.SuperQuality to "c".repeat(32)), listOf(
            child(AudioQuality.SuperQuality, 'a', PlaybackAccess.VipRequired),
            child(AudioQuality.SuperQuality, 'b', PlaybackAccess.Free),
        ))
        assertEquals(
            LiteVipRenditionDecision.Selected(LiteVipRendition(AudioQuality.SuperQuality, "b".repeat(32), PlaybackAccess.Free)),
            source.selectLiteVipRendition(AudioQuality.SuperQuality, LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK) { it.access == PlaybackAccess.Free },
        )
    }
}
