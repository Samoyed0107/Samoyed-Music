package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.DownloadQualityDurableState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteSingleDownloadTruthfulTest {
    private val song = FakePlaylistDetailData.allDetails.first().tracks.first()
    private val request = PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(song.id))
    private val hash = "0123456789abcdef0123456789abcdef"

    private fun options(vararg entries: Pair<AudioQuality, DownloadAccess>): List<PlaylistDownloadOption> =
        playlistDownloadOptions(
            listOf(song),
            mapOf(song.id to entries.map { (quality, access) ->
                DownloadQualityCapability(quality, hash, access)
            }),
            PlaylistDownloadQualityPolicy.LiteSingleTruthful,
        )

    @Test fun unresolvedStandardWithExactRenditionIsSelectableForProviderVerification() {
        val result = options(
            AudioQuality.Standard to DownloadAccess.Unresolved,
            AudioQuality.HighQuality to DownloadAccess.VipRequired,
            AudioQuality.SuperQuality to DownloadAccess.VipRequired,
        )
        assertEquals(AudioQuality.providerRequestable, result.map { it.quality })
        assertTrue(result[0].enabled)
        assertTrue(result[0].unavailableReason!!.contains("下载时验证实际权限"))
        assertTrue(result[1].enabled)
        assertTrue(result[1].requiresPrivilege)
        assertTrue(result[2].enabled)
        assertTrue(result[2].requiresPrivilege)
        assertFalse(result[3].enabled)
        assertTrue(result[3].unavailableReason!!.contains("Provider 未提供"))
        val state = PlaylistDownloadQualityState.Content(request, listOf(song), result)
        assertEquals(
            AudioQuality.Standard,
            playlistDownloadConfirmation(request, state, AudioQuality.Standard, listOf(song))?.second,
        )
        assertNull(playlistDownloadConfirmation(request, state, AudioQuality.HiRes, listOf(song)))
        assertEquals(AudioQuality.HighQuality,
            playlistDownloadConfirmation(request, state, AudioQuality.HighQuality, listOf(song))?.second)
    }

    @Test fun verifiedFreeStandardRemainsSelectableAndUnknownAccessNeverBecomesFree() {
        val free = options(AudioQuality.Standard to DownloadAccess.Free)
        assertTrue(free[0].enabled)
        assertFalse(free[0].requiresPrivilege)
        assertEquals(DownloadAccess.Free, free[0].downloadAccess)
        val candidate = options(AudioQuality.Standard to DownloadAccess.ExactSourceCandidate)
        assertTrue(candidate[0].enabled)
        assertFalse(candidate[0].requiresPrivilege)
        assertTrue(candidate[0].unavailableReason!!.contains("下载时验证实际权限"))
        val candidateState = PlaylistDownloadQualityState.Content(request, listOf(song), candidate)
        assertEquals(
            AudioQuality.Standard,
            playlistDownloadConfirmation(request, candidateState, AudioQuality.Standard, listOf(song))?.second,
        )
        val login = options(AudioQuality.Standard to DownloadAccess.AuthRequired)
        assertFalse(login[0].enabled)
        val absent = options()
        assertFalse(absent.any { it.enabled })
    }

    @Test fun providerVerificationDescriptionDoesNotDisableCandidateButDurableStateDoes() {
        val candidate = options(AudioQuality.Standard to DownloadAccess.ExactSourceCandidate)
        val undecorated = candidate.single { it.quality == AudioQuality.Standard }
        assertTrue(undecorated.enabled)
        assertTrue(undecorated.unavailableReason!!.contains("下载时验证实际权限"))

        val idle = liteDurableQualityOptions(candidate, DownloadQualityDurableState())
            .single { it.quality == AudioQuality.Standard }
        assertTrue(idle.enabled)
        assertTrue(idle.unavailableReason!!.contains("下载时验证实际权限"))

        val active = liteDurableQualityOptions(
            candidate,
            DownloadQualityDurableState(activeRequestedQualities = setOf(AudioQuality.Standard)),
        ).single { it.quality == AudioQuality.Standard }
        assertFalse(active.enabled)
        assertTrue(active.unavailableReason!!.contains("进行中的下载任务"))

        val completed = liteDurableQualityOptions(
            candidate,
            DownloadQualityDurableState(completedRequestedQualities = setOf(AudioQuality.Standard)),
        ).single { it.quality == AudioQuality.Standard }
        assertFalse(completed.enabled)
        assertTrue(completed.unavailableReason!!.contains("已下载"))
    }

    @Test fun oldSharedProviderPolicyStillPreservesItsExistingFilteringSemantics() {
        val entries = mapOf(song.id to listOf(
            DownloadQualityCapability(AudioQuality.Standard, hash, DownloadAccess.Unresolved),
            DownloadQualityCapability(AudioQuality.HighQuality, hash, DownloadAccess.VipRequired),
        ))
        assertEquals(
            listOf(AudioQuality.HighQuality),
            playlistDownloadOptions(listOf(song), entries, PlaylistDownloadQualityPolicy.ProviderCapabilities)
                .map { it.quality },
        )
    }
}
