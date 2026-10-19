package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.SessionGenerationAuthority
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadSourceAuthorityScope
import com.wenking.samoyedmusic.feature.download.ManagedDownloadBatchResult
import com.wenking.samoyedmusic.feature.download.StandardDownloadAdmissionRepository
import com.wenking.samoyedmusic.feature.download.StandardDownloadAuthorityGeneration
import com.wenking.samoyedmusic.feature.download.StandardDownloadQualityAdmission
import com.wenking.samoyedmusic.feature.download.admitVerifiedStandardDownloads
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StandardDownloadSessionGenerationTest {
    @Test
    fun hqSuccessThenSqInvalidatesGeneration_neverPublishesOldRestrictedAuthorization() = runTest {
        val authority = SessionGenerationAuthority()
        val generationA = token(authority)
        val options = listOf(
            option(AudioQuality.Standard, DownloadAccess.Free),
            option(AudioQuality.HighQuality, DownloadAccess.VipRequired),
            option(AudioQuality.SuperQuality, DownloadAccess.AuthRequired),
        )
        val repository = StandardDownloadAdmissionRepository { _, quality ->
            when (quality) {
                AudioQuality.Standard -> authorized(quality, 8L, DownloadSourceAuthorityScope.PublicSource)
                AudioQuality.HighQuality -> authorized(quality, 32L, DownloadSourceAuthorityScope.CurrentAccountSession)
                AudioQuality.SuperQuality -> {
                    authority.advance()
                    StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired)
                }
                else -> StandardDownloadQualityAdmission.NotAdvertised
            }
        }

        val batch = verifyStandardDownloadAdmissions(
            song(),
            options,
            repository,
            generationA,
            isCurrent(authority),
        )
        val choices = standardUpgradeOptions(
            advertised = options,
            downloadedResolvedQualities = emptySet(),
            admissions = batch.admissions,
        ).associateBy(PlaylistDownloadOption::quality)

        assertTrue(choices.getValue(AudioQuality.Standard).enabled)
        assertEquals(8L, choices.getValue(AudioQuality.Standard).estimatedBytes)
        assertFalse(choices.getValue(AudioQuality.HighQuality).enabled)
        assertNull(choices.getValue(AudioQuality.HighQuality).estimatedBytes)
        assertFalse(choices.getValue(AudioQuality.SuperQuality).enabled)
        assertNull(choices.getValue(AudioQuality.SuperQuality).estimatedBytes)
        assertFalse(batch.admissions.getValue(AudioQuality.HighQuality) is StandardDownloadQualityAdmission.SourceMissing)
    }

    @Test
    fun logoutOnSameRoute_immediatelyMasksRestrictedRowAndClearsOldFilesize() = runTest {
        val authority = SessionGenerationAuthority()
        val generationA = token(authority)
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired))
        val loaded = verifyStandardDownloadAdmissions(
            song(),
            options,
            StandardDownloadAdmissionRepository { _, quality ->
                authorized(quality, 44L, DownloadSourceAuthorityScope.CurrentAccountSession)
            },
            generationA,
            isCurrent(authority),
        )
        authority.advance()
        val generationAfterLogout = token(authority)

        val current = loaded.currentAdmissions(options, generationAfterLogout, isCurrent(authority))
        val choice = standardUpgradeOptions(options, emptySet(), admissions = current)
            .single { it.quality == AudioQuality.HighQuality }

        assertFalse(choice.enabled)
        assertNull(choice.estimatedBytes)
        assertEquals(
            StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired),
            current.getValue(AudioQuality.HighQuality),
        )
    }

    @Test
    fun accountReplacementCannotReusePreviousAccountsAuthorization() = runTest {
        val authority = SessionGenerationAuthority()
        val generationA = token(authority)
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired))
        val accountABatch = StandardDownloadAdmissionBatch(
            generationA,
            mapOf(
                AudioQuality.HighQuality to
                    authorized(AudioQuality.HighQuality, 55L, DownloadSourceAuthorityScope.CurrentAccountSession),
            ),
        )

        authority.advance()
        val generationB = token(authority)
        val underB = accountABatch.currentAdmissions(options, generationB, isCurrent(authority))

        assertEquals(
            StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired),
            underB.getValue(AudioQuality.HighQuality),
        )
    }

    @Test
    fun reauthNewGenerationCanPublishFreshRestrictedSuccess() = runTest {
        val authority = SessionGenerationAuthority()
        authority.advance()
        val generationB = token(authority)
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired))

        val fresh = verifyStandardDownloadAdmissions(
            song(),
            options,
            StandardDownloadAdmissionRepository { _, quality ->
                authorized(quality, 66L, DownloadSourceAuthorityScope.CurrentAccountSession)
            },
            generationB,
            isCurrent(authority),
        )
        val choice = standardUpgradeOptions(options, emptySet(), admissions = fresh.admissions)
            .single { it.quality == AudioQuality.HighQuality }

        assertTrue(choice.enabled)
        assertEquals(66L, choice.estimatedBytes)
    }

    @Test
    fun olderAsyncBatchFinishingAfterNewGenerationCannotOverwriteFreshBatch() = runTest {
        val authority = SessionGenerationAuthority()
        val generationA = token(authority)
        val releaseOld = CompletableDeferred<Unit>()
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired))
        val old = async {
            verifyStandardDownloadAdmissions(
                song(),
                options,
                StandardDownloadAdmissionRepository { _, quality ->
                    releaseOld.await()
                    authorized(quality, 11L, DownloadSourceAuthorityScope.CurrentAccountSession)
                },
                generationA,
                isCurrent(authority),
            )
        }
        runCurrent()

        authority.advance()
        val generationB = token(authority)
        val fresh = verifyStandardDownloadAdmissions(
            song(),
            options,
            StandardDownloadAdmissionRepository { _, quality ->
                authorized(quality, 22L, DownloadSourceAuthorityScope.CurrentAccountSession)
            },
            generationB,
            isCurrent(authority),
        )
        var published = publishStandardDownloadAdmissionBatch(
            null,
            fresh,
            generationB,
            isCurrent(authority),
        )
        releaseOld.complete(Unit)
        val late = old.await()
        published = publishStandardDownloadAdmissionBatch(
            published,
            late,
            generationA,
            isCurrent(authority),
        )

        assertSame(fresh, published)
        assertEquals(
            22L,
            (published!!.admissions.getValue(AudioQuality.HighQuality)
                as StandardDownloadQualityAdmission.Authorized).exactFileSizeBytes,
        )
    }

    @Test
    fun staleConfirmationAndSubmissionScheduleNoTaskOrTransfer() = runTest {
        val authority = SessionGenerationAuthority()
        val generationA = token(authority)
        val selectedSong = song()
        val request = PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(selectedSong.id))
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired, enabled = true))
        val batch = StandardDownloadAdmissionBatch(
            generationA,
            mapOf(
                AudioQuality.HighQuality to
                    authorized(AudioQuality.HighQuality, 77L, DownloadSourceAuthorityScope.CurrentAccountSession),
            ),
        )
        authority.advance()
        val generationB = token(authority)

        val confirmation = standardDownloadConfirmation(
            request = request,
            state = PlaylistDownloadQualityState.Content(request, listOf(selectedSong), options),
            chosenQuality = AudioQuality.HighQuality,
            tracks = listOf(selectedSong),
            admissionBatch = batch,
            currentAuthorityGeneration = generationB,
            isAuthorityCurrent = isCurrent(authority),
        )
        var scheduledTasks = 0
        var transferredMediaBytes = 0L
        val result = admitVerifiedStandardDownloads(
            songs = listOf(selectedSong),
            quality = AudioQuality.HighQuality,
            admissionRepository = StandardDownloadAdmissionRepository { _, quality ->
                authorized(quality, 77L, DownloadSourceAuthorityScope.CurrentAccountSession)
            },
            authorityGeneration = generationA,
            isAuthorityCurrent = isCurrent(authority),
            admit = { songs, _ ->
                scheduledTasks += songs.size
                transferredMediaBytes += 1L
                ManagedDownloadBatchResult(songs.size, songs.size, 0, 0, 0, 0)
            },
        )

        assertNull(confirmation)
        assertEquals(0, scheduledTasks)
        assertEquals(0L, transferredMediaBytes)
        assertEquals(0, result.newlyAdmittedCount)
        assertEquals(1, result.admissionFailedCount)
    }

    @Test
    fun publicFreeAndCurrentRestrictedAdmissionsRemainExactAndUsable() = runTest {
        val authority = SessionGenerationAuthority()
        val generation = token(authority)
        val options = listOf(
            option(AudioQuality.Standard, DownloadAccess.Free),
            option(AudioQuality.HighQuality, DownloadAccess.VipRequired),
        )
        val batch = verifyStandardDownloadAdmissions(
            song(),
            options,
            StandardDownloadAdmissionRepository { _, quality ->
                when (quality) {
                    AudioQuality.Standard ->
                        authorized(quality, 8L, DownloadSourceAuthorityScope.PublicSource)
                    AudioQuality.HighQuality ->
                        authorized(quality, 32L, DownloadSourceAuthorityScope.CurrentAccountSession)
                    else -> StandardDownloadQualityAdmission.NotAdvertised
                }
            },
            generation,
            isCurrent(authority),
        )
        val choices = standardUpgradeOptions(options, emptySet(), admissions = batch.admissions)
            .associateBy(PlaylistDownloadOption::quality)

        assertTrue(choices.getValue(AudioQuality.Standard).enabled)
        assertEquals(8L, choices.getValue(AudioQuality.Standard).estimatedBytes)
        assertTrue(choices.getValue(AudioQuality.HighQuality).enabled)
        assertEquals(32L, choices.getValue(AudioQuality.HighQuality).estimatedBytes)
        assertEquals(
            AudioQuality.HighQuality,
            (batch.admissions.getValue(AudioQuality.HighQuality)
                as StandardDownloadQualityAdmission.Authorized).resolvedQuality,
        )
    }

    @Test
    fun vipPreparationConfirmationExceptionIsLimitedToHigherTiers() {
        val authority = SessionGenerationAuthority()
        val generation = token(authority)
        val selectedSong = song()
        val request = PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(selectedSong.id))

        fun confirmation(quality: AudioQuality): Pair<List<Song>, AudioQuality>? {
            val options = listOf(option(quality, DownloadAccess.VipRequired, enabled = true))
            val batch = StandardDownloadAdmissionBatch(
                generation,
                mapOf(quality to StandardDownloadQualityAdmission.Unresolved),
            )
            return standardDownloadConfirmation(
                request = request,
                state = PlaylistDownloadQualityState.Content(request, listOf(selectedSong), options),
                chosenQuality = quality,
                tracks = listOf(selectedSong),
                admissionBatch = batch,
                currentAuthorityGeneration = generation,
                isAuthorityCurrent = isCurrent(authority),
                vipPreparationSupported = true,
            )
        }

        assertNull(confirmation(AudioQuality.Standard))
        assertEquals(AudioQuality.HighQuality, confirmation(AudioQuality.HighQuality)?.second)
        assertEquals(AudioQuality.SuperQuality, confirmation(AudioQuality.SuperQuality)?.second)
        assertEquals(AudioQuality.HiRes, confirmation(AudioQuality.HiRes)?.second)
    }

    private fun token(authority: SessionGenerationAuthority) = StandardDownloadAuthorityGeneration(
        backend = KugouBackend.STANDARD,
        sessionGeneration = authority.current(),
    )

    private fun isCurrent(
        authority: SessionGenerationAuthority,
    ): (StandardDownloadAuthorityGeneration) -> Boolean = { generation ->
        generation.backend == KugouBackend.STANDARD &&
            authority.isCurrent(generation.sessionGeneration)
    }

    private fun option(
        quality: AudioQuality,
        access: DownloadAccess,
        enabled: Boolean = false,
    ) = PlaylistDownloadOption(
        quality = quality,
        label = quality.name,
        estimatedBytes = null,
        requiresPrivilege = access == DownloadAccess.VipRequired,
        enabled = enabled,
        downloadAccess = access,
    )

    private fun authorized(
        quality: AudioQuality,
        bytes: Long,
        scope: DownloadSourceAuthorityScope,
    ) = StandardDownloadQualityAdmission.Authorized(
        resolvedQuality = quality,
        exactFileSizeBytes = bytes,
        authorityScope = scope,
    )

    private fun song(): Song {
        val ref = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = "855700298",
        )
        return Song(
            id = ref.canonicalId(),
            hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            title = "Song",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 240_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )
    }
}
